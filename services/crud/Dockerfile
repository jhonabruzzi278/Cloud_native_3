FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
# La imagen solo se construye si pasan las pruebas unitarias. Las de integracion (*IT, Testcontainers) necesitan
# Docker y se corren aparte con -Pit: ver README.
RUN mvn -B -ntp verify

FROM eclipse-temurin:21-jre
RUN groupadd --system --gid 10001 app && useradd --system --uid 10001 --gid app --no-create-home app
WORKDIR /app
COPY --from=build /src/target/app.jar /app/app.jar
USER app
EXPOSE 8080
# curl viene en la imagen base. Liveness: el proceso responde; readiness (con PostgreSQL) la usa el orquestador.
HEALTHCHECK --interval=10s --timeout=3s --start-period=40s --retries=3 \
  CMD curl -fsS http://localhost:8080/actuator/health/liveness >/dev/null || exit 1
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
