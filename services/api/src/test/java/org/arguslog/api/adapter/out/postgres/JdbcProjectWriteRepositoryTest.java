package org.arguslog.api.adapter.out.postgres;

import static org.assertj.core.api.Assertions.assertThat;

import io.micronaut.context.ApplicationContext;
import org.arguslog.api.application.port.ProjectWriteRepository;
import org.arguslog.api.domain.GitProvider;
import org.arguslog.api.testsupport.PostgresSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class JdbcProjectWriteRepositoryTest {

  private static final long OWN_ORG = 1L;
  private static final long FOREIGN_PROJECT = 201L;

  @Container static final PostgreSQLContainer POSTGRES = PostgresSupport.container();

  private static ApplicationContext context;
  private static ProjectWriteRepository repository;

  @BeforeAll
  static void boot() throws Exception {
    PostgresSupport.migrate(POSTGRES);
    PostgresSupport.execute(
        POSTGRES,
        "INSERT INTO organizations (id, slug, name) VALUES (1, 'acme', 'Acme'), (2, 'other', 'O')",
        "INSERT INTO projects (id, org_id, slug, name, platform) VALUES"
            + " (201, 2, 'api', 'Api', 'java')");
    context = PostgresSupport.context(POSTGRES);
    repository =
        PostgresSupport.inOrganization(
            context,
            ProjectWriteRepository.class,
            context.getBean(JdbcProjectWriteRepository.class),
            () -> OWN_ORG);
  }

  @AfterAll
  static void stop() {
    if (context != null) {
      context.close();
    }
  }

  @Test
  void renameThatMatchesNoRowOfTheOrganizationAnswersEmpty() throws Exception {
    assertThat(repository.rename(OWN_ORG, FOREIGN_PROJECT, "Taken over")).isEmpty();
    assertThat(column("name")).isEqualTo("Api");
  }

  @Test
  void gitLinkThatMatchesNoRowOfTheOrganizationAnswersEmpty() throws Exception {
    assertThat(
            repository.updateGitRepo(OWN_ORG, FOREIGN_PROJECT, GitProvider.GITHUB, "acme/widgets"))
        .isEmpty();
    assertThat(column("git_repo")).isNull();
  }

  private static String column(String name) throws Exception {
    return PostgresSupport.value(
        POSTGRES, "SELECT " + name + " FROM projects WHERE id = " + FOREIGN_PROJECT);
  }
}
