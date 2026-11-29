# syntax=docker/dockerfile:1
# EXCHANGE PRO backend image: build with the Maven wrapper, run on a small JRE as a non-root user.
#   docker build -t exchangepro-backend ./backend

# ---------- build ----------
FROM eclipse-temurin:21-jdk-alpine AS build
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
# Dependencies change less often than code: cache them in their own layer (and across builds).
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q dependency:go-offline
COPY src src
# Tests run in CI (they need Docker for Kafka/Redis); the image build only packages.
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q package -DskipTests \
 && java -Djarmode=tools -jar target/exchange-pro-backend-*.jar extract --layers --launcher --destination target/app

# ---------- run ----------
FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S app && adduser -S -G app app
WORKDIR /app
# Spring Boot layers: rarely-changing dependencies first, so image updates only ship the changed layer.
COPY --from=build /src/target/app/dependencies/ ./
COPY --from=build /src/target/app/spring-boot-loader/ ./
COPY --from=build /src/target/app/snapshot-dependencies/ ./
COPY --from=build /src/target/app/application/ ./
USER app
EXPOSE 8080
# Use at most 75 % of the container's memory limit for the heap.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
HEALTHCHECK --interval=15s --timeout=5s --start-period=180s --retries=5 \
  CMD wget -qO- http://localhost:8080/actuator/health/liveness >/dev/null || exit 1
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
