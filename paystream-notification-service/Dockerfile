# Multi-stage build — builder image is discarded after compilation
FROM eclipse-temurin:21-jdk-alpine AS builder

WORKDIR /build

# Copy Maven wrapper & root POM for dependency management
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./

# Copy shared library and notification-service module
COPY paystream-common/ paystream-common/
COPY paystream-notification-service/ paystream-notification-service/

# Install common dependency, then package notification-service
RUN chmod +x mvnw \
    && ./mvnw clean install -f paystream-common/pom.xml -DskipTests \
    && ./mvnw clean package -f paystream-notification-service/pom.xml -DskipTests

# ---------------------------------------------------------------------------
# Runtime image — minimal JRE, non-root user
# ---------------------------------------------------------------------------
FROM eclipse-temurin:21-jre-alpine

RUN addgroup -S paystream && adduser -S paystream -G paystream

WORKDIR /app

COPY --from=builder /build/paystream-notification-service/target/*.jar app.jar

USER paystream

EXPOSE 8085

ENTRYPOINT ["java", \
    "-XX:+UseContainerSupport", \
    "-XX:MaxRAMPercentage=75.0", \
    "-XX:+UseG1GC", \
    "-Djava.security.egd=file:/dev/./urandom", \
    "-jar", "app.jar"]
