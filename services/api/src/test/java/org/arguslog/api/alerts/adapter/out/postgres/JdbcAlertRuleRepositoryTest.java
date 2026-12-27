package org.arguslog.api.alerts.adapter.out.postgres;

import static org.assertj.core.api.Assertions.assertThat;

import io.micronaut.context.ApplicationContext;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.List;
import java.util.Optional;
import org.arguslog.api.alerts.application.port.AlertRuleRepository;
import org.arguslog.api.alerts.application.port.AlertRuleWriteRepository;
import org.arguslog.api.alerts.domain.AlertRule;
import org.arguslog.api.testsupport.PostgresSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Testcontainers
class JdbcAlertRuleRepositoryTest {

  @Container static final PostgreSQLContainer POSTGRES = PostgresSupport.container();

  private static ApplicationContext context;
  private static long organizationId;
  private static AlertRuleRepository repository;
  private static AlertRuleWriteRepository writes;
  private static ObjectMapper mapper;

  @BeforeAll
  static void boot() throws Exception {
    PostgresSupport.migrate(POSTGRES);
    seed();
    context = PostgresSupport.context(POSTGRES);
    repository =
        PostgresSupport.inOrganization(
            context,
            AlertRuleRepository.class,
            context.getBean(JdbcAlertRuleRepository.class),
            () -> organizationId);
    writes =
        PostgresSupport.inOrganization(
            context,
            AlertRuleWriteRepository.class,
            context.getBean(JdbcAlertRuleRepository.class),
            () -> organizationId);
    mapper = context.getBean(ObjectMapper.class);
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
      exec(conn, "TRUNCATE alert_rules RESTART IDENTITY CASCADE");
    }
  }

  @Test
  void roundTripsConditionsAndActionsAsJsonb() throws Exception {
    JsonNode conditions = mapper.readTree("{\"level\":{\"in\":[\"fatal\",\"error\"]}}");
    JsonNode actions = mapper.readTree("{\"destinationIds\":[1,2]}");

    AlertRule created = writes.create(101L, "fatals", conditions, actions, 600, true);
    AlertRule loaded = repository.find(101L, created.id()).orElseThrow();

    assertThat(loaded.name()).isEqualTo("fatals");
    assertThat(loaded.throttleSeconds()).isEqualTo(600);
    assertThat(loaded.enabled()).isTrue();
    assertThat(loaded.conditions().path("level").path("in").get(0).asString()).isEqualTo("fatal");
    assertThat(loaded.actions().path("destinationIds").get(0).asInt()).isEqualTo(1);
  }

  @Test
  void listOrdersByCreatedDescId() throws Exception {
    JsonNode actions = mapper.readTree("{\"destinationIds\":[1]}");
    AlertRule first = writes.create(101L, "a", mapper.createObjectNode(), actions, 300, true);
    Thread.sleep(5);
    AlertRule second = writes.create(101L, "b", mapper.createObjectNode(), actions, 300, true);

    List<AlertRule> page = repository.listForProject(101L);
    assertThat(page).extracting(AlertRule::id).containsExactly(second.id(), first.id());
  }

  @Test
  void updateReplacesAllFieldsExceptIdAndProject() throws Exception {
    JsonNode actions = mapper.readTree("{\"destinationIds\":[1]}");
    AlertRule created = writes.create(101L, "old", mapper.createObjectNode(), actions, 300, true);

    Optional<AlertRule> updated =
        writes.update(
            101L,
            created.id(),
            "new",
            mapper.readTree("{\"occurrenceThreshold\":50}"),
            mapper.readTree("{\"destinationIds\":[2,3]}"),
            900,
            false);

    assertThat(updated).isPresent();
    AlertRule u = updated.orElseThrow();
    assertThat(u.name()).isEqualTo("new");
    assertThat(u.throttleSeconds()).isEqualTo(900);
    assertThat(u.enabled()).isFalse();
    assertThat(u.conditions().path("occurrenceThreshold").asInt()).isEqualTo(50);
    assertThat(u.actions().path("destinationIds")).hasSize(2);
  }

  @Test
  void deleteIsAccountedFor() throws Exception {
    AlertRule created =
        writes.create(
            101L,
            "x",
            mapper.createObjectNode(),
            mapper.readTree("{\"destinationIds\":[1]}"),
            300,
            true);
    assertThat(writes.delete(101L, created.id())).isTrue();
    assertThat(writes.delete(101L, created.id())).isFalse();
    assertThat(repository.find(101L, created.id())).isEmpty();
  }

  @Test
  void wrongProjectCannotSeeOrMutate() throws Exception {
    AlertRule created =
        writes.create(
            101L,
            "x",
            mapper.createObjectNode(),
            mapper.readTree("{\"destinationIds\":[1]}"),
            300,
            true);

    assertThat(repository.find(102L, created.id())).isEmpty();
    assertThat(writes.delete(102L, created.id())).isFalse();
  }

  private static void seed() throws Exception {
    try (Connection conn = PostgresSupport.connect(POSTGRES)) {
      exec(conn, "INSERT INTO organizations (id, slug, name) VALUES (1, 'acme', 'Acme')");
      exec(conn, "INSERT INTO organizations (id, slug, name) VALUES (2, 'other', 'Other')");
      exec(
          conn,
          "INSERT INTO projects (id, org_id, slug, name, platform) VALUES (101, 1, 'web', 'Web', 'javascript')");
      exec(
          conn,
          "INSERT INTO projects (id, org_id, slug, name, platform) VALUES (102, 2, 'web', 'Web', 'javascript')");
    }
  }

  private static void exec(Connection conn, String sql) throws Exception {
    try (PreparedStatement stmt = conn.prepareStatement(sql)) {
      stmt.execute();
    }
  }
}
