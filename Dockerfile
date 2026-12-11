# syntax=docker/dockerfile:1
# LLD 3.1, 14.1: distroless Java 21, non-root, read-only root filesystem (set by the Deployment).
FROM eclipse-temurin:21-jdk@sha256:a23dfdaf46f0fed2a5332565fe504fc02cfe0149ca68f6a58722ab96020cf68d AS build
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
COPY config config
RUN ./mvnw -B -ntp -q dependency:go-offline
COPY src src
# Tests and gates run in CI; the image build only packages.
RUN ./mvnw -B -ntp -q -DskipTests -Dcheckstyle.skip -Dspotbugs.skip -Djacoco.skip=true package \
 && java -Djarmode=tools -jar target/platform-pades-augmenter.jar extract --layers --destination /layers

# OpenTelemetry Java agent (LLD 12.5, 14.1): pinned by version and SHA-256. GitHub publishes no checksum file for it, so the
# digest below was computed when the version was chosen; verify it again on every bump (docs/runbooks in README).
FROM eclipse-temurin:21-jdk@sha256:a23dfdaf46f0fed2a5332565fe504fc02cfe0149ca68f6a58722ab96020cf68d AS otel
ARG OTEL_AGENT_VERSION=2.34.0
ARG OTEL_AGENT_SHA256=da44154cea128257779c8a782b9651fd7c0c6aa177cd3810f9a867ac8509555d
RUN curl -fsSL -o /otel.jar "https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/download/v${OTEL_AGENT_VERSION}/opentelemetry-javaagent.jar" \
 && echo "${OTEL_AGENT_SHA256}  /otel.jar" | sha256sum -c -

FROM gcr.io/distroless/java21-debian13:nonroot@sha256:249e69f52732caa6fe4d316fbad209a624ca9652f9c3f61a0dfc91105bdee0e3
WORKDIR /app
COPY --from=build /layers/dependencies/ ./
COPY --from=build /layers/spring-boot-loader/ ./
COPY --from=build /layers/snapshot-dependencies/ ./
COPY --from=build /layers/application/ ./
COPY --from=otel /otel.jar /app/otel/opentelemetry-javaagent.jar
# LICENSE text and notices travel with the image (AUG-OQ-1)
COPY THIRD-PARTY-NOTICES.md /licenses/THIRD-PARTY-NOTICES.md
# Tracing only: Micrometer owns metrics and Logback owns logs. No body or header capture exists in the agent for these
# instrumentations, and none is enabled. Only the instrumentations the service needs are on. The OTLP endpoint and the identity
# resource attributes (service.name, service.namespace, deployment.environment.name) come from the Deployment.
ENV JAVA_TOOL_OPTIONS="-javaagent:/app/otel/opentelemetry-javaagent.jar" \
    OTEL_METRICS_EXPORTER=none \
    OTEL_LOGS_EXPORTER=none \
    OTEL_INSTRUMENTATION_LOGBACK_APPENDER_ENABLED=false \
    OTEL_INSTRUMENTATION_HTTP_SERVER_CAPTURE_REQUEST_HEADERS= \
    OTEL_INSTRUMENTATION_HTTP_SERVER_CAPTURE_RESPONSE_HEADERS= \
    OTEL_INSTRUMENTATION_HTTP_CLIENT_CAPTURE_REQUEST_HEADERS= \
    OTEL_INSTRUMENTATION_HTTP_CLIENT_CAPTURE_RESPONSE_HEADERS= \
    OTEL_JAVAAGENT_DEBUG=false \
    OTEL_INSTRUMENTATION_COMMON_DEFAULT_ENABLED=false \
    OTEL_INSTRUMENTATION_OPENTELEMETRY_API_ENABLED=true \
    OTEL_INSTRUMENTATION_TOMCAT_ENABLED=true \
    OTEL_INSTRUMENTATION_SERVLET_ENABLED=true \
    OTEL_INSTRUMENTATION_JAVA_HTTP_CLIENT_ENABLED=true \
    OTEL_INSTRUMENTATION_LOGBACK_MDC_ENABLED=true
USER nonroot:nonroot
EXPOSE 8080 9090
# LLD 9.1, 14.1. Heap and core dumps off: a dump would contain tender documents (LLD 11).
# -Djava.io.tmpdir points at a size-limited in-memory emptyDir mounted by the Deployment.
ENTRYPOINT ["java", \
  "-Xmx2g", "-XX:+UseG1GC", \
  "-XX:+ExitOnOutOfMemoryError", "-XX:-HeapDumpOnOutOfMemoryError", "-XX:-CreateCoredumpOnCrash", \
  "-XX:+DisableAttachMechanism", "-XX:-UsePerfData", "-XX:ErrorFile=/dev/null", \
  "-Djava.io.tmpdir=/tmp", \
  "-jar", "platform-pades-augmenter.jar"]
