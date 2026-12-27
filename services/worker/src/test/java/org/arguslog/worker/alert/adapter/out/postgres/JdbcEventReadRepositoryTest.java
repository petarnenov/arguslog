package org.arguslog.worker.alert.adapter.out.postgres;

import static org.assertj.core.api.Assertions.assertThat;

import io.micronaut.context.ApplicationContext;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.UUID;
import org.arguslog.worker.alert.application.port.EventReadRepository;
import org.arguslog.worker.support.PostgresSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class JdbcEventReadRepositoryTest {

  private static final long PROJECT = 101L;
  private static final long ISSUE = 7L;

  @Container static final PostgreSQLContainer POSTGRES = PostgresSupport.container();

  private static ApplicationContext context;
  private static EventReadRepository repository;

  @BeforeAll
  static void boot() {
    PostgresSupport.migrate(POSTGRES);
    context = PostgresSupport.context(POSTGRES);
    repository = context.getBean(JdbcEventReadRepository.class);
  }

  @AfterAll
  static void stop() {
    if (context != null) context.close();
  }

  @BeforeEach
  void clean() throws SQLException {
    execute("TRUNCATE events");
  }

  @Test
  void returnsThePayloadOfTheMostRecentEventOfTheIssue() throws SQLException {
    event(PROJECT, ISSUE, "2026-05-05T12:00:00Z", "{\"n\":2}");
    event(PROJECT, ISSUE, "2026-05-05T10:00:00Z", "{\"n\":1}");
    event(PROJECT, ISSUE + 1, "2026-05-05T13:00:00Z", "{\"n\":3}");

    assertThat(repository.findLatestPayloadForIssue(PROJECT, ISSUE))
        .hasValueSatisfying(payload -> assertThat(payload.path("n").asInt()).isEqualTo(2));
  }

  @Test
  void anotherProjectsEventIsNotReturned() throws SQLException {
    event(PROJECT + 1, ISSUE, "2026-05-05T12:00:00Z", "{\"n\":1}");

    assertThat(repository.findLatestPayloadForIssue(PROJECT, ISSUE)).isEmpty();
  }

  @Test
  void aStoredDocumentTheParserRefusesCountsAsNoPayload() throws SQLException {
    // Valid jsonb, but the number is longer than the parser accepts.
    event(PROJECT, ISSUE, "2026-05-05T12:00:00Z", "{\"n\":" + "9".repeat(2000) + "}");

    assertThat(repository.findLatestPayloadForIssue(PROJECT, ISSUE)).isEmpty();
  }

  private static void event(long projectId, long issueId, String receivedAt, String payload)
      throws SQLException {
    execute(
        "INSERT INTO events (id, issue_id, project_id, received_at, payload)"
            + " VALUES (?, ?, ?, ?::timestamptz, ?::jsonb)",
        UUID.randomUUID(),
        issueId,
        projectId,
        receivedAt,
        payload);
  }

  private static void execute(String sql, Object... arguments) throws SQLException {
    try (Connection connection =
            DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        PreparedStatement statement = connection.prepareStatement(sql)) {
      for (int i = 0; i < arguments.length; i++) {
        statement.setObject(i + 1, arguments[i]);
      }
      statement.execute();
    }
  }
}
