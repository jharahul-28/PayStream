# Multi-stage build — builder image is discarded after compilation
FROM eclipse-temurin:21-jdk-alpine AS builder

WORKDIR /build

# Copy Maven wrapper & root POM for dependency management
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./

# Copy shared library and webhook-service module
COPY paystream-common/ paystream-common/
COPY paystream-webhook-service/ paystream-webhook-service/

# Install common dependency, then package webhook-service
RUN chmod +x mvnw \
    && ./mvnw clean install -f paystream-common/pom.xml -DskipTests \
    && ./mvnw clean package -f paystream-webhook-service/pom.xml -DskipTests

# ---------------------------------------------------------------------------
# Runtime image — minimal JRE, non-root user
# ---------------------------------------------------------------------------
FROM eclipse-temurin:21-jre-alpine

RUN addgroup -S paystream && adduser -S paystream -G paystream

WORKDIR /app

COPY --from=builder /build/paystream-webhook-service/target/*.jar app.jar

USER paystream

EXPOSE 8087

ENTRYPOINT ["java", \
    "-XX:+UseContainerSupport", \
    "-XX:MaxRAMPercentage=75.0", \
    "-XX:+UseG1GC", \
    "-Djava.security.egd=file:/dev/./urandom", \
    "-jar", "app.jar"]
