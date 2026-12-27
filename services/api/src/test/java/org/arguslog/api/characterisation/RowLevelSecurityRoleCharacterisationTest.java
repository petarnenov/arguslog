package org.arguslog.api.characterisation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.arguslog.api.characterisation.support.ApiService;
import org.arguslog.api.characterisation.support.Database;
import org.arguslog.api.characterisation.support.Http;
import org.arguslog.api.characterisation.support.Replies;
import org.arguslog.api.characterisation.support.Reply;
import org.arguslog.api.characterisation.support.Tenant;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/** The service connected as a role that row-level security applies to. */
class RowLevelSecurityRoleCharacterisationTest {

  private static ApiService owner;
  private static ApiService restricted;
  private static Tenant alpha;
  private static Tenant beta;
  private static Http asAlpha;

  @BeforeAll
  static void start() {
    owner = ApiService.start();
    alpha = Tenant.create(owner, "alpha");
    beta = Tenant.create(owner, "beta");
    Database database = owner.database();
    String role = "characterisation_app";
    String password = UUID.randomUUID().toString();
    database.execute(
        "CREATE ROLE " + role + " LOGIN NOSUPERUSER NOBYPASSRLS PASSWORD '" + password + "'");
    database.execute("GRANT USAGE ON SCHEMA public TO " + role);
    database.execute(
        "GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO " + role);
    database.execute("GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO " + role);
    restricted =
        ApiService.start(
            Map.of(
                "DATABASE_URL",
                database.url(),
                "DATABASE_USER",
                role,
                "DATABASE_PASSWORD",
                password,
                "KEYCLOAK_ISSUER",
                owner.issuer().uri()));
    asAlpha =
        restricted
            .anonymous()
            .bearer(
                owner
                    .issuer()
                    .token(alpha.owner().id(), alpha.owner().email(), alpha.owner().name()));
  }

  @AfterAll
  static void stop() {
    restricted.close();
    owner.close();
  }

  @Test
  void memberReadsTheOrganisationsProjects() {
    Reply reply = asAlpha.get(alpha.org() + "/projects");

    assertThat(reply.status()).as(reply.body()).isEqualTo(200);
    assertThat(reply.objects()).extracting(row -> row.get("name")).containsExactly("alpha project");
  }

  @Test
  void anotherTenantsOrganisationStaysInvisible() {
    String path = beta.org() + "/projects";

    Replies.assertNotFound(asAlpha.get(path), beta.orgId(), path);
  }

  @TestFactory
  Stream<DynamicTest> projectRoutesFailForTheMemberUnderRowLevelSecurity() {
    return Stream.of("/issues", "/releases")
        .map(
            value ->
                dynamicTest(
                    value, () -> projectRoutesFailForTheMemberUnderRowLevelSecurity(value)));
  }

  private void projectRoutesFailForTheMemberUnderRowLevelSecurity(String suffix) {
    String path = alpha.project() + suffix;

    Replies.assertDefaultError(asAlpha.get(path), 500, "Internal Server Error", path);
  }
}
