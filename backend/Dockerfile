# Stage 1: Build with Maven and Eclipse Temurin JDK 25
FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /app

# Cache dependencies before copying source
COPY pom.xml .
RUN mvn dependency:go-offline -B

COPY src ./src
RUN mvn package -DskipTests -B

# Stage 2: Minimal Java 25 runtime running as non-root
FROM eclipse-temurin:25-jre
WORKDIR /app

# Install curl for container healthcheck before dropping to non-root user
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*

RUN groupadd --system tomato && useradd --system --gid tomato --home-dir /app tomato

COPY --from=build /app/target/*.jar /app/app.jar
RUN chown -R tomato:tomato /app

USER tomato

EXPOSE 8080

ENV JAVA_OPTS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0 -Djava.security.egd=file:/dev/./urandom"

HEALTHCHECK --interval=15s --timeout=5s --start-period=60s --retries=5 \
    CMD curl -sf http://127.0.0.1:8080/actuator/health || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
