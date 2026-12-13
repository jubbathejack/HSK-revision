# Multi-stage build for the offline HSK 3.0 Practice Application.
# Note: Build stage downloads Maven dependencies into image layer unless built with
# pre-cached Maven repo; runtime stage has zero external network dependencies.

FROM maven:3-eclipse-temurin-25-noble AS builder
WORKDIR /build

COPY pom.xml ./
COPY config ./config
RUN mvn -B dependency:go-offline dependency:resolve-plugins

COPY src ./src
RUN mvn -B verify && rm -f /build/target/*.jar.original

FROM eclipse-temurin:25-jre-noble AS runtime
WORKDIR /app

RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd -g 10001 hskapp \
    && useradd -u 10001 -g hskapp -M -s /usr/sbin/nologin hskapp \
    && mkdir -p /data \
    && chown -R hskapp:hskapp /data /app

COPY --from=builder --chown=hskapp:hskapp /build/target/hsk-revision-*.jar /app/app.jar

ENV HSK_DB_PATH=/data/hsk.db \
    JAVA_OPTS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0"

EXPOSE 8080
VOLUME ["/data"]

USER 10001:10001

HEALTHCHECK --interval=30s --timeout=5s --start-period=20s --retries=3 \
    CMD curl -fsS http://127.0.0.1:8080/api/health >/dev/null || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
