# The server image. The jar is built on the dev machine (./deploy push copies it here),
# so the image needs only a JRE: no Maven, no source, and no cross-arch build
# (eclipse-temurin is multi-arch; the jar runs on ARM as is).
FROM eclipse-temurin:25-jre

# curl for the compose healthcheck
RUN apt-get update \
 && apt-get install -y --no-install-recommends curl \
 && rm -rf /var/lib/apt/lists/* \
 && groupadd --system stempy \
 && useradd --system --gid stempy --home-dir /app --no-create-home stempy \
 && mkdir -p /app/logs \
 && chown stempy:stempy /app/logs

WORKDIR /app
COPY stempy-erp-server.jar /app/app.jar

ENV LOG_DIR=/app/logs \
    JAVA_OPTS="-XX:MaxRAMPercentage=50 -XX:+ExitOnOutOfMemoryError"

USER stempy
EXPOSE 8080

# exec: java is PID 1 and gets SIGTERM itself, so shutdown is graceful (scheduler and
# outbox finish their work). Extra arguments go to the jar: CLI commands.
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar \"$@\"", "sh"]
