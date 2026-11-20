FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src src
RUN mvn -B -q -DskipTests package && cp target/pdm-geo-ms-*.jar app.jar

FROM eclipse-temurin:17-jre
RUN groupadd --system pdm && useradd --system --gid pdm --no-create-home pdm
WORKDIR /app
COPY --from=build /build/app.jar app.jar
USER pdm
EXPOSE 8082
ENV JAVA_OPTS=""
# Sem HEALTHCHECK na imagem: o compose verifica GET /actuator/health (porta 8082)
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
