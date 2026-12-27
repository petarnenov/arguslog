# syntax=docker/dockerfile:1.7
# See services/api/Dockerfile for the rationale behind layer ordering + jar selection.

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

RUN ./gradlew :services:worker:installDist -x test --no-daemon

FROM amazoncorretto:25-al2023-headless AS runtime
WORKDIR /app
# Read and execute for everyone, so that the non-root user can start it and nobody can change it.
COPY --chmod=0555 --from=builder /workspace/services/worker/build/install/worker/lib /app/lib

ENV PORT=8080
EXPOSE 8080
# Numeric so that Kubernetes runAsNonRoot can verify it; the headless image has no useradd.
USER 10001
# Exec form, so that SIGTERM reaches the JVM. The JVM reads JAVA_TOOL_OPTIONS itself.
ENTRYPOINT ["java", "-cp", "/app/lib/*", "org.arguslog.worker.WorkerApplication"]
