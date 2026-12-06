# Stage 1: Build
FROM eclipse-temurin:17-jdk AS builder

WORKDIR /build

COPY .mvn/ .mvn/
COPY mvnw pom.xml ./

RUN chmod +x mvnw
RUN ./mvnw -B dependency:go-offline

COPY src/ src/

RUN ./mvnw -B package -DskipTests


# Stage 2: Runtime
FROM eclipse-temurin:17-jre

WORKDIR /app

RUN groupadd --system app \
    && useradd --system --gid app app \
    && chown app:app /app

COPY --from=builder --chown=app:app \
    /build/target/backend-0.0.1-SNAPSHOT.jar \
    /app/app.jar

USER app

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/app.jar"]