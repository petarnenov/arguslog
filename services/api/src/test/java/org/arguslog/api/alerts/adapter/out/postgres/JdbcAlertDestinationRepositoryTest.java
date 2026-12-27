package org.arguslog.api.alerts.adapter.out.postgres;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.micronaut.context.ApplicationContext;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.List;
import java.util.Optional;
import org.arguslog.api.alerts.application.AlertDestinationUseCase.DuplicateDestinationException;
import org.arguslog.api.alerts.application.port.AlertDestinationRepository;
import org.arguslog.api.alerts.application.port.AlertDestinationWriteRepository;
import org.arguslog.api.alerts.domain.AlertDestination;
import org.arguslog.api.alerts.domain.DestinationKind;
import org.arguslog.api.testsupport.PostgresSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class JdbcAlertDestinationRepositoryTest {

  @Container static final PostgreSQLContainer POSTGRES = PostgresSupport.container();

  private static ApplicationContext context;
  private static long organizationId;
  private static AlertDestinationRepository repository;
  private static AlertDestinationWriteRepository writes;

  @BeforeAll
  static void boot() throws Exception {
    PostgresSupport.migrate(POSTGRES);
    seed();
    context = PostgresSupport.context(POSTGRES);
    repository =
        PostgresSupport.inOrganization(
            context,
            AlertDestinationRepository.class,
            context.getBean(JdbcAlertDestinationRepository.class),
            () -> organizationId);
    writes =
        PostgresSupport.inOrganization(
            context,
            AlertDestinationWriteRepository.class,
            context.getBean(JdbcAlertDestinationRepository.class),
            () -> organizationId);
  }

  @AfterAll
  static void stop() {
    if (context != null) {
      context.close();
    }
  }

  @BeforeEach
  void prime() throws Exception {
    organizationId = 1L;
    try (Connection conn = PostgresSupport.connect(POSTGRES)) {
      exec(conn, "TRUNCATE alert_destinations RESTART IDENTITY CASCADE");
    }
  }

  @Test
  void roundTripsConfigThroughEncryption() {
    AlertDestination created =
        writes.create(1L, DestinationKind.TELEGRAM, "ops", "{\"chatId\":\"-100\"}");
    AlertDestination loaded = repository.find(1L, created.id()).orElseThrow();
    assertThat(loaded.configJson()).isEqualTo("{\"chatId\":\"-100\"}");
    assertThat(loaded.kind()).isEqualTo(DestinationKind.TELEGRAM);
    assertThat(loaded.name()).isEqualTo("ops");
  }

  @Test
  void persistsCiphertextNotPlaintextInTheDb() throws Exception {
    writes.create(1L, DestinationKind.WEBHOOK, "ci", "{\"url\":\"https://example.com/hook\"}");
    try (Connection conn = PostgresSupport.connect(POSTGRES);
        PreparedStatement stmt =
            conn.prepareStatement("SELECT config_encrypted FROM alert_destinations LIMIT 1");
        var rs = stmt.executeQuery()) {
      rs.next();
      byte[] raw = rs.getBytes(1);
      String asText = new String(raw, java.nio.charset.StandardCharsets.ISO_8859_1);
      // The plaintext URL must not appear in the stored bytes — the cipher actually
      // wraps it.
      assertThat(asText).doesNotContain("example.com");
      assertThat(raw[0]).isEqualTo((byte) 1); // version byte
    }
  }

  @Test
  void listOrdersByCreatedDescId() throws InterruptedException {
    AlertDestination first =
        writes.create(1L, DestinationKind.WEBHOOK, "a", "{\"url\":\"https://1\"}");
    Thread.sleep(5);
    AlertDestination second =
        writes.create(1L, DestinationKind.WEBHOOK, "b", "{\"url\":\"https://2\"}");

    List<AlertDestination> page = repository.listForOrg(1L);
    assertThat(page).extracting(AlertDestination::id).containsExactly(second.id(), first.id());
  }

  @Test
  void updateOnlyTouchesTheRequestedRow() {
    AlertDestination kept =
        writes.create(1L, DestinationKind.WEBHOOK, "kept", "{\"url\":\"https://k\"}");
    AlertDestination edited =
        writes.create(1L, DestinationKind.WEBHOOK, "edited", "{\"url\":\"https://e\"}");

    Optional<AlertDestination> updated =
        writes.update(1L, edited.id(), "renamed", "{\"url\":\"https://e2\"}");

    assertThat(updated).isPresent();
    assertThat(updated.orElseThrow().name()).isEqualTo("renamed");
    assertThat(updated.orElseThrow().configJson()).isEqualTo("{\"url\":\"https://e2\"}");
    assertThat(repository.find(1L, kept.id()).orElseThrow().name()).isEqualTo("kept");
  }

  @Test
  void deleteIsAccountedFor() {
    AlertDestination created =
        writes.create(1L, DestinationKind.WEBHOOK, "k", "{\"url\":\"https://k\"}");
    assertThat(writes.delete(1L, created.id())).isTrue();
    assertThat(writes.delete(1L, created.id())).isFalse();
    assertThat(repository.find(1L, created.id())).isEmpty();
  }

  @Test
  void wrongOrgCannotSeeOrMutate() {
    AlertDestination created =
        writes.create(1L, DestinationKind.WEBHOOK, "k", "{\"url\":\"https://k\"}");
    assertThat(repository.find(2L, created.id())).isEmpty();
    assertThat(writes.update(2L, created.id(), "x", "{\"url\":\"https://x\"}")).isEmpty();
    assertThat(writes.delete(2L, created.id())).isFalse();
  }

  @Test
  void secondDestinationWithTheSameNameIsADuplicate() {
    writes.create(1L, DestinationKind.WEBHOOK, "ops", "{\"url\":\"https://1\"}");

    assertThatThrownBy(
            () -> writes.create(1L, DestinationKind.WEBHOOK, "ops", "{\"url\":\"https://2\"}"))
        .isInstanceOf(DuplicateDestinationException.class);
    assertThat(repository.listForOrg(1L))
        .extracting(AlertDestination::configJson)
        .containsExactly("{\"url\":\"https://1\"}");
  }

  @Test
  void renamingOntoAnExistingNameFailsAndLeavesTheRowUnchanged() {
    writes.create(1L, DestinationKind.WEBHOOK, "taken", "{\"url\":\"https://t\"}");
    AlertDestination other =
        writes.create(1L, DestinationKind.WEBHOOK, "other", "{\"url\":\"https://o\"}");

    assertThatThrownBy(() -> writes.update(1L, other.id(), "taken", "{}"))
        .satisfies(e -> assertThat(PostgresSupport.sqlState(e)).isEqualTo("23505"));
    assertThat(repository.find(1L, other.id())).contains(other);
  }

  @Test
  void setEnabledTogglesOnlyWithinTheOwningOrg() {
    AlertDestination created =
        writes.create(1L, DestinationKind.WEBHOOK, "k", "{\"url\":\"https://k\"}");

    assertThat(writes.setEnabled(2L, created.id(), false)).isEmpty();
    assertThat(repository.find(1L, created.id()).orElseThrow().enabled()).isTrue();
    assertThat(writes.setEnabled(1L, created.id(), false))
        .hasValueSatisfying(updated -> assertThat(updated.enabled()).isFalse());
  }

  private static void seed() throws Exception {
    try (Connection conn = PostgresSupport.connect(POSTGRES)) {
      exec(conn, "INSERT INTO organizations (id, slug, name) VALUES (1, 'acme', 'Acme')");
      exec(conn, "INSERT INTO organizations (id, slug, name) VALUES (2, 'other', 'Other')");
    }
  }

  private static void exec(Connection conn, String sql) throws Exception {
    try (PreparedStatement stmt = conn.prepareStatement(sql)) {
      stmt.execute();
    }
  }
}
