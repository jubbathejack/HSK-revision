# Multi-stage build for the offline HSK 3.0 Practice Application.
# Note: Build stage downloads Maven dependencies into image layer unless built with
# pre-cached Maven repo; runtime stage has zero external network dependencies.

FROM maven:3-eclipse-temurin-25-noble AS builder
ARG TARGETARCH
WORKDIR /build

COPY pom.xml ./
COPY config ./config
COPY libs ./libs
RUN mvn -B dependency:go-offline dependency:resolve-plugins

RUN case "${TARGETARCH:-amd64}" in \
      amd64) SHERPA_ARCH="linux-x64" ;; \
      arm64) SHERPA_ARCH="linux-aarch64" ;; \
      *) echo "Unsupported TARGETARCH: ${TARGETARCH}" >&2; exit 1 ;; \
    esac \
    && curl -fsSL -o /tmp/sherpa-native.jar \
      "https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-native-lib-${SHERPA_ARCH}-2.0.4.jar" \
    && mkdir -p /tmp/sherpa-extract /build/native \
    && (cd /tmp/sherpa-extract && jar xf /tmp/sherpa-native.jar) \
    && cp /tmp/sherpa-extract/sherpa-onnx/native/${SHERPA_ARCH}/*.so /build/native/ \
    && rm -rf /tmp/sherpa-native.jar /tmp/sherpa-extract

COPY src ./src
RUN mvn -B verify && rm -f /build/target/*.jar.original

FROM eclipse-temurin:25-jre-noble AS runtime
WORKDIR /app

RUN apt-get update \
    && apt-get install -y --no-install-recommends curl libstdc++6 \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd -g 10001 hskapp \
    && useradd -u 10001 -g hskapp -M -s /usr/sbin/nologin hskapp \
    && mkdir -p /data \
    && chown -R hskapp:hskapp /data /app

COPY --from=builder --chown=hskapp:hskapp /build/native /app/native
COPY --chown=hskapp:hskapp data/models/asr /app/models/asr
COPY --chown=hskapp:hskapp data/audio /app/audio
COPY --from=builder --chown=hskapp:hskapp /build/target/hsk-revision-*.jar /app/app.jar

ENV HSK_DB_PATH=/data/hsk.db \
    HSK_AUDIO_DIR=/app/audio \
    HSK_SPEECH_ENABLED=true \
    HSK_SPEECH_MODEL_DIR=/app/models/asr \
    HSK_SPEECH_NATIVE_DIR=/app/native \
    JAVA_OPTS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=50.0"

EXPOSE 8080
VOLUME ["/data"]

USER 10001:10001

HEALTHCHECK --interval=30s --timeout=5s --start-period=20s --retries=3 \
    CMD curl -fsS http://127.0.0.1:8080/api/health >/dev/null || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
