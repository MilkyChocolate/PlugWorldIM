FROM maven:3.9.15-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml ./
COPY src ./src
RUN mvn -B clean verify

FROM eclipse-temurin:21-jre AS runtime
WORKDIR /app
COPY --from=build /build/target/plugworldim-server-0.1.0-SNAPSHOT.jar app.jar
ENV PWIM_CONFIG_FILE=/run/plugworldim/config.json
USER 10001:10001
ENTRYPOINT ["java", "-jar", "app.jar"]
