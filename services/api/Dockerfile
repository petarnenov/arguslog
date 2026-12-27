# syntax=docker/dockerfile:1.7

# Build stage — runs the Gradle build for the api module only. The repo is the build context so
# Gradle has access to settings/build files + every other module via the version catalog. We
# explicitly skip tests because the CI build already gates them; rebuilding test containers in the
# container build would slow deploys without catching new bugs.
FROM amazoncorretto:25-al2023-jdk AS builder
# gradlew needs xargs, which the Corretto image does not ship.
RUN dnf install -y findutils && dnf clean all
WORKDIR /workspace

# Cache Gradle metadata + plugins on a separate layer so source-only changes don't re-download.
# (Single COPY of the whole tree would be simpler, but layer caching benefits from the smaller
# invalidation surface.)
COPY settings.gradle.kts build.gradle.kts gradlew gradlew.bat ./
COPY gradle ./gradle
COPY buildSrc ./buildSrc
RUN ./gradlew --version --no-daemon

# Now bring in the actual sources. lib/ is required because :services:api depends on
# :lib:crypto-aes-gcm (extracted in c4ad17a) — Gradle resolves it at configuration time and
# the project source tree must be present in the build context.
COPY services ./services
COPY java-sdk ./java-sdk
COPY lib ./lib

RUN ./gradlew :services:api:installDist -x test --no-daemon

# Runtime stage — headless Corretto only, application and dependency jars copied in. Same Corretto
# release line as the build stage.
FROM amazoncorretto:25-al2023-headless AS runtime
WORKDIR /app
# 0555 rather than 0444: the mode also applies to the directory, which must stay traversable.
COPY --chmod=0555 --from=builder /workspace/services/api/build/install/api/lib /app/lib

# The service reads ${PORT}; default to 8080 for local docker run.
ENV PORT=8080
EXPOSE 8080

# JVM tuning lives in JAVA_TOOL_OPTIONS so it can be overridden per environment without touching
# the image. The runbook recommends -XX:MaxRAMPercentage=75.
# Numeric so that Kubernetes runAsNonRoot can verify it; the headless image has no useradd.
USER 10001
# The JVM reads JAVA_TOOL_OPTIONS itself and expands the classpath wildcard, so no shell is needed.
ENTRYPOINT ["java", "-cp", "/app/lib/*", "org.arguslog.api.ApiApplication"]
