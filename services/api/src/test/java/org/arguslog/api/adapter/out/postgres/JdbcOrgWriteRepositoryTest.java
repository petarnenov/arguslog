package org.arguslog.api.adapter.out.postgres;

import static org.assertj.core.api.Assertions.assertThat;

import io.micronaut.context.ApplicationContext;
import org.arguslog.api.domain.Org;
import org.arguslog.api.testsupport.PostgresSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class JdbcOrgWriteRepositoryTest {

  @Container static final PostgreSQLContainer POSTGRES = PostgresSupport.container();

  private static ApplicationContext context;
  private static JdbcOrgWriteRepository repository;

  @BeforeAll
  static void boot() throws Exception {
    PostgresSupport.migrate(POSTGRES);
    PostgresSupport.execute(
        POSTGRES, "INSERT INTO organizations (id, slug, name) VALUES (1, 'acme', 'Acme')");
    context = PostgresSupport.context(POSTGRES);
    repository = context.getBean(JdbcOrgWriteRepository.class);
  }

  @AfterAll
  static void stop() {
    if (context != null) {
      context.close();
    }
  }

  @Test
  void renamingAnUnknownOrganizationAnswersEmptyAndChangesNothing() throws Exception {
    assertThat(repository.rename(999L, "Ghost")).isEmpty();
    assertThat(
            PostgresSupport.value(
                POSTGRES, "SELECT COUNT(*) FROM organizations WHERE name = 'Ghost'"))
        .isEqualTo("0");
  }

  @Test
  void renamingAnExistingOrganizationAnswersTheRefreshedRow() {
    assertThat(repository.rename(1L, "Acme Ltd")).map(Org::name).contains("Acme Ltd");
  }
}
