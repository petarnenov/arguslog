package org.arguslog.api.characterisation.support;

import java.util.concurrent.atomic.AtomicInteger;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** One PostgreSQL and one Redis per JVM; every fixture gets its own freshly created database. */
final class Containers {

  private static final PostgreSQLContainer POSTGRES =
      new PostgreSQLContainer(
              DockerImageName.parse("timescale/timescaledb:latest-pg16")
                  .asCompatibleSubstituteFor("postgres"))
          .withDatabaseName("arguslog")
          .withUsername("arguslog")
          .withPassword("arguslog");

  private static final GenericContainer<?> REDIS =
      new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

  private static final AtomicInteger DATABASES = new AtomicInteger();

  private Containers() {}

  static synchronized Database newDatabase() {
    POSTGRES.start();
    String name = "characterisation_" + DATABASES.incrementAndGet();
    String adminUrl = POSTGRES.getJdbcUrl();
    Database admin = new Database(adminUrl, POSTGRES.getUsername(), POSTGRES.getPassword());
    admin.execute("CREATE DATABASE " + name);
    return new Database(
        adminUrl.replace("/arguslog?", "/" + name + "?"),
        POSTGRES.getUsername(),
        POSTGRES.getPassword());
  }

  static synchronized String redisUrl() {
    REDIS.start();
    return "redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379);
  }
}
