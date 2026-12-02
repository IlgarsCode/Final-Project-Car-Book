# ---- build stage: compile and package the Spring Boot jar with Maven ----
FROM maven:3.9.11-eclipse-temurin-17 AS build
WORKDIR /build
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src ./src
RUN mvn -B -q -DskipTests package

# ---- runtime stage: small JRE image, non-root user ----
FROM eclipse-temurin:17-jre
WORKDIR /app
RUN useradd --system --create-home carbook && mkdir -p /app/uploads && chown carbook /app/uploads
COPY --from=build /build/target/carbook-0.0.1-SNAPSHOT.jar /app/app.jar
# Uploaded images are stored here; mount a volume to keep them between container restarts.
ENV APP_UPLOAD_DIR=/app/uploads
USER carbook
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
