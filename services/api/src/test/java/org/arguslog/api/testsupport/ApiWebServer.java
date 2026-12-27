package org.arguslog.api.testsupport;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import io.micronaut.context.ApplicationContext;
import io.micronaut.context.RuntimeBeanDefinition;
import io.micronaut.context.env.PropertySource;
import io.micronaut.inject.qualifiers.PrimaryQualifier;
import io.micronaut.runtime.server.EmbeddedServer;
import java.net.URI;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.arguslog.api.application.port.MembershipRepository;
import org.arguslog.api.application.port.ProjectRepository;
import org.arguslog.api.application.port.UserRepository;
import org.arguslog.api.auth.application.PatUseCase;
import org.arguslog.api.auth.domain.PersonalAccessToken;
import org.arguslog.api.characterisation.support.Http;
import org.arguslog.api.characterisation.support.MicronautApiLauncher;
import org.arguslog.api.characterisation.support.Person;
import org.arguslog.api.characterisation.support.TestIssuer;
import org.arguslog.api.security.adapter.in.web.AccessTokenAuthentication;
import org.arguslog.api.security.domain.PatScope;
import org.mockito.Mockito;

/**
 * The api on real HTTP without a database, for web tests. Security, filters, exception handlers and
 * serialisation are the production beans; the types named in {@code start} are Mockito mocks.
 *
 * <pre>{@code
 * private static ApiWebServer api;
 * private static ReleaseUseCase releases;
 *
 * @BeforeAll
 * static void start() {
 *   api = ApiWebServer.start(ReleaseUseCase.class);   // one server per test class
 *   releases = api.mock(ReleaseUseCase.class);
 * }
 *
 * @AfterAll
 * static void stop() { api.close(); }
 *
 * @BeforeEach
 * void reset() { api.resetMocks(); }                  // drops all stubs, memberships and tokens
 *
 * @Test
 * void listsReleases() {
 *   Person owner = ApiWebServer.person("owner");
 *   api.ownProject(7, 1);
 *   api.joinOrganization(owner.id(), 1);
 *   Reply reply = api.as(owner).get("/api/v1/projects/7/releases");
 * }
 * }</pre>
 *
 * <p>Callers: {@link #anonymous()}, {@link #as(Person)} (signed JWT of a local issuer) and {@link
 * #asToken(UUID, PatScope...)} (personal access token). {@link Http} sends the request and {@code
 * Replies} (characterisation support) asserts the error body shapes.
 *
 * <p>The ports the request guards read ({@link UserRepository}, {@link ProjectRepository}, {@link
 * MembershipRepository}, {@link PatUseCase}) are always mocks. Name every other use case or port
 * the requests of the test reach: an unmocked JDBC adapter has no database and fails the request.
 *
 * <p>A mock wins over the production bean because it is the primary candidate for the named type,
 * so name the type that the production code injects.
 */
public final class ApiWebServer implements AutoCloseable {

  private static final List<Class<?>> GUARD_PORTS =
      List.of(
          UserRepository.class,
          ProjectRepository.class,
          MembershipRepository.class,
          PatUseCase.class);

  private static final String UNLIMITED = "1000000";

  private final TestIssuer issuer = new TestIssuer();
  private final Map<Class<?>, Object> mocks = new LinkedHashMap<>();
  private final EmbeddedServer server;

  private ApiWebServer(Map<String, String> environment, Class<?>[] mockedTypes) {
    Stream.concat(GUARD_PORTS.stream(), Stream.of(mockedTypes))
        .forEach(type -> mocks.computeIfAbsent(type, Mockito::mock));
    server =
        ApplicationContext.builder()
            .propertySources(
                MicronautApiLauncher.environmentVariables(settings(environment)), withoutDatabase())
            .beanDefinitions(mockDefinitions())
            .run(EmbeddedServer.class);
  }

  public static ApiWebServer start(Class<?>... mockedTypes) {
    return start(Map.of(), mockedTypes);
  }

  /** Starts with extra environment variables, which override the defaults of this class. */
  public static ApiWebServer start(Map<String, String> environment, Class<?>... mockedTypes) {
    return new ApiWebServer(environment, mockedTypes);
  }

  public static Person person(String name) {
    return new Person(UUID.randomUUID(), name + "@example.test", name);
  }

  public <T> T mock(Class<T> type) {
    Object mock = mocks.get(type);
    if (mock == null) {
      throw new IllegalArgumentException(type.getName() + " was not named when the server started");
    }
    return type.cast(mock);
  }

  public <T> T bean(Class<T> type) {
    return server.getApplicationContext().getBean(type);
  }

  public void resetMocks() {
    mocks.values().forEach(Mockito::reset);
  }

  public TestIssuer issuer() {
    return issuer;
  }

  public Http anonymous() {
    return Http.to(URI.create("http://localhost:" + server.getPort()));
  }

  public Http as(Person person) {
    return anonymous().bearer(issuer.token(person.id(), person.email(), person.name()));
  }

  /** A token of the user with exactly these scopes; no scopes means all of them. */
  public Http asToken(UUID userId, PatScope... scopes) {
    String wireToken = AccessTokenAuthentication.TOKEN_PREFIX + UUID.randomUUID();
    PersonalAccessToken token =
        new PersonalAccessToken(
            1, userId, "test token", "test", null, null, Instant.now(), Set.of(scopes));
    when(mock(PatUseCase.class).verify(eq(wireToken), any())).thenReturn(Optional.of(token));
    return anonymous().bearer(wireToken);
  }

  public void joinOrganization(UUID userId, long orgId) {
    when(mock(MembershipRepository.class).userIsMemberOfOrg(userId, orgId)).thenReturn(true);
  }

  public void ownProject(long projectId, long orgId) {
    when(mock(ProjectRepository.class).findOrgIdForProject(projectId))
        .thenReturn(OptionalLong.of(orgId));
  }

  @Override
  public void close() {
    server.close();
    issuer.close();
  }

  private Map<String, String> settings(Map<String, String> overrides) {
    Map<String, String> settings = new LinkedHashMap<>();
    settings.put("PORT", "0");
    settings.put("KEYCLOAK_ISSUER", issuer.uri());
    settings.put("ARGUSLOG_DSN", "");
    settings.put("RATELIMIT_DEFAULT_TOKENS", UNLIMITED);
    settings.put("RATELIMIT_STRICT_TOKENS", UNLIMITED);
    settings.putAll(overrides);
    return settings;
  }

  /** The pool may not connect at start-up, and there is no schema to migrate. */
  private static PropertySource withoutDatabase() {
    return PropertySource.of(
        "web-test-without-database",
        Map.of(
            "datasources.default.initialization-fail-timeout", -1,
            "datasources.default.connection-timeout", 250,
            "datasources.default.minimum-idle", 0,
            "flyway.datasources.default.enabled", false),
        Integer.MAX_VALUE - 1);
  }

  private RuntimeBeanDefinition<?>[] mockDefinitions() {
    return mocks.entrySet().stream()
        .map(entry -> definition(entry.getKey(), entry.getValue()))
        .toArray(RuntimeBeanDefinition<?>[]::new);
  }

  private static <T> RuntimeBeanDefinition<T> definition(Class<T> type, Object mock) {
    return RuntimeBeanDefinition.builder(type, () -> type.cast(mock))
        .qualifier(PrimaryQualifier.instance())
        .singleton(true)
        .build();
  }
}
