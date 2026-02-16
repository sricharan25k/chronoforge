# =============================================================================
# Stage 1: Build
# =============================================================================
FROM eclipse-temurin:21-jdk-alpine AS builder

WORKDIR /workspace

# Copy Maven wrapper + POM first — dependencies layer is cached unless pom.xml changes
COPY mvnw .
COPY .mvn .mvn
COPY pom.xml .
RUN ./mvnw dependency:go-offline -B

# Build application
COPY src src
RUN ./mvnw package -DskipTests -B

# Extract Spring Boot layers for optimal Docker layer caching
# Splits JAR into: dependencies | spring-boot-loader | snapshot-dependencies | application
WORKDIR /workspace/target
RUN java -Djarmode=layertools -jar *.jar extract

# =============================================================================
# Stage 2: Runtime
# =============================================================================
FROM eclipse-temurin:21-jre-alpine AS runtime

# Run as non-root for security
RUN addgroup -S chronoforge && adduser -S chronoforge -G chronoforge

WORKDIR /app

# Copy layers in order of change frequency (least → most frequent).
# Unchanged layers are served from Docker cache on rebuild.
COPY --from=builder /workspace/target/dependencies/          ./
COPY --from=builder /workspace/target/spring-boot-loader/    ./
COPY --from=builder /workspace/target/snapshot-dependencies/ ./
COPY --from=builder /workspace/target/application/           ./

USER chronoforge

EXPOSE 8080

ENV JAVA_OPTS="-XX:+UseContainerSupport \
               -XX:MaxRAMPercentage=75.0 \
               -XX:+ExitOnOutOfMemoryError \
               -Djava.security.egd=file:/dev/./urandom"

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS org.springframework.boot.loader.launch.JarLauncher"]

# Actuator readiness probe — Docker monitors this every 10s
HEALTHCHECK --interval=10s \
            --timeout=5s \
            --start-period=45s \
            --retries=5 \
            CMD wget -qO- http://localhost:8080/actuator/health/readiness \
                | grep -q '"status":"UP"' || exit 1
