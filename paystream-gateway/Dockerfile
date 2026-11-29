# Multi-stage build — builder image is discarded after compilation
FROM eclipse-temurin:21-jdk-alpine AS builder

WORKDIR /build

# Copy Maven wrapper & root POM for dependency management
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./

# Copy gateway module
COPY paystream-gateway/ paystream-gateway/

# Package gateway (clean package using root context)
RUN chmod +x mvnw && ./mvnw clean package -f paystream-gateway/pom.xml -DskipTests

# ---------------------------------------------------------------------------
# Runtime image — minimal JRE, non-root user
# ---------------------------------------------------------------------------
FROM eclipse-temurin:21-jre-alpine

RUN addgroup -S paystream && adduser -S paystream -G paystream

WORKDIR /app

COPY --from=builder /build/paystream-gateway/target/*.jar app.jar

USER paystream

EXPOSE 8080

ENTRYPOINT ["java", \
    "-XX:+UseContainerSupport", \
    "-XX:MaxRAMPercentage=75.0", \
    "-XX:+UseG1GC", \
    "-Djava.security.egd=file:/dev/./urandom", \
    "-jar", "app.jar"]
