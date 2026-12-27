# syntax=docker/dockerfile:1.7
# See services/api/Dockerfile for the rationale behind layer ordering.

FROM amazoncorretto:25-al2023-jdk AS builder
# gradlew needs xargs, which the Corretto image does not ship.
RUN dnf install -y findutils && dnf clean all
WORKDIR /workspace

COPY settings.gradle.kts build.gradle.kts gradlew gradlew.bat ./
COPY gradle ./gradle
COPY buildSrc ./buildSrc
RUN ./gradlew --version --no-daemon

COPY services ./services
COPY java-sdk ./java-sdk
COPY lib ./lib

RUN ./gradlew :services:ingest:installDist -x test --no-daemon

FROM amazoncorretto:25-al2023-headless AS runtime
WORKDIR /app
# 0555 rather than 0444: the mode also applies to the directory, which must stay traversable.
COPY --chmod=0555 --from=builder /workspace/services/ingest/build/install/ingest/lib /app/lib

ENV PORT=8080
EXPOSE 8080
# Numeric so that Kubernetes runAsNonRoot can verify it; the headless image has no useradd.
USER 10001
# The JVM reads JAVA_TOOL_OPTIONS itself and expands the classpath wildcard, so no shell is needed.
ENTRYPOINT ["java", "-cp", "/app/lib/*", "org.arguslog.ingest.IngestApplication"]
