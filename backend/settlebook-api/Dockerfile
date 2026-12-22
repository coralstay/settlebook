FROM eclipse-temurin:25-jre-alpine AS builder
WORKDIR /app

# Expects pre-built bootJar from: ./gradlew :settlebook-api:bootJar
ARG JAR_FILE=build/libs/settlebook-api-0.0.1-SNAPSHOT.jar
COPY ${JAR_FILE} /tmp/app.jar

# 1) Extract Spring Boot 4.2 executable layout (/app/app.jar + /app/lib/*) to remove nested fat-JAR overhead
# 2) Train Java 25 Project Leyden AOT Cache (JEP 483/514/515) in the exact /app classpath & GC (+UseG1GC +UseCompactObjectHeaders)
RUN java -Djarmode=tools -jar /tmp/app.jar extract --destination /app \
  && rm -f /tmp/app.jar \
  && java \
    -XX:+UseCompactObjectHeaders \
    -XX:+UseG1GC \
    -Xmx768m \
    -XX:AOTCacheOutput=/app/app.aot \
    -Dspring.context.exit=onRefresh \
    -jar /app/app.jar \
    --spring.profiles.active=serverless,test \
    --spring.cloud.gcp.core.enabled=false \
    --spring.flyway.enabled=false \
    --spring.jpa.hibernate.ddl-auto=none \
    --spring.jpa.properties.hibernate.boot.allow_jdbc_metadata_access=false \
    --spring.jpa.database-platform=org.hibernate.dialect.PostgreSQLDialect \
    --spring.datasource.hikari.initialization-fail-timeout=-1 \
    --management.otlp.metrics.export.enabled=false \
    --management.tracing.export.enabled=false \
  && test -s /app/app.aot

FROM eclipse-temurin:25-jre-alpine AS runtime

RUN apk upgrade --no-cache && addgroup -S appgroup && adduser -S appuser -G appgroup
WORKDIR /app

COPY --from=builder --chown=appuser:appgroup /app /app

USER appuser
EXPOSE 8080

# Pin G1GC + CompactObjectHeaders identically to AOT training so Cloud Run 1Gi containers load /app/app.aot cleanly
ENV JAVA_OPTS="-XX:+UseCompactObjectHeaders -XX:+UseG1GC -XX:MaxRAMPercentage=75.0 -XX:+ExitOnOutOfMemoryError -XX:AOTCache=/app/app.aot"

HEALTHCHECK --interval=30s --timeout=3s --start-period=30s --retries=3 \
  CMD wget -qO- http://127.0.0.1:8080/actuator/health/readiness || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
