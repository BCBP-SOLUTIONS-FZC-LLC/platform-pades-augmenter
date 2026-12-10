# syntax=docker/dockerfile:1
# LLD 3.1, 14.1: distroless Java 21, non-root, read-only root filesystem (set by the Deployment).
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
COPY config config
RUN ./mvnw -B -ntp -q dependency:go-offline
COPY src src
# Tests and gates run in CI; the image build only packages.
RUN ./mvnw -B -ntp -q -DskipTests -Dcheckstyle.skip -Dspotbugs.skip -Djacoco.skip=true package \
 && java -Djarmode=tools -jar target/platform-pades-augmenter.jar extract --layers --destination /layers

FROM gcr.io/distroless/java21-debian12:nonroot
WORKDIR /app
COPY --from=build /layers/dependencies/ ./
COPY --from=build /layers/spring-boot-loader/ ./
COPY --from=build /layers/snapshot-dependencies/ ./
COPY --from=build /layers/application/ ./
# LICENSE text and notices travel with the image (AUG-OQ-1)
COPY THIRD-PARTY-NOTICES.md /licenses/THIRD-PARTY-NOTICES.md
USER nonroot:nonroot
EXPOSE 8080 9090
# LLD 9.1, 14.1. Heap and core dumps off: a dump would contain tender documents (LLD 11).
# -Djava.io.tmpdir points at a size-limited in-memory emptyDir mounted by the Deployment.
ENTRYPOINT ["java", \
  "-Xmx2g", "-XX:+UseG1GC", \
  "-XX:+ExitOnOutOfMemoryError", "-XX:-HeapDumpOnOutOfMemoryError", \
  "-Djava.io.tmpdir=/tmp", \
  "-jar", "platform-pades-augmenter.jar"]
