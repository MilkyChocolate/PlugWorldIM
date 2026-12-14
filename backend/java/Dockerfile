FROM maven:3.9.15-eclipse-temurin-21 AS build
WORKDIR /build
RUN useradd --create-home --uid 10001 builder && chown builder:builder /build
ENV HOME=/home/builder MAVEN_CONFIG=/home/builder/.m2
COPY --chown=builder:builder pom.xml ./
COPY --chown=builder:builder src ./src
USER builder
# This context has no repository-level migrations or HTTP contracts.
# Run the full suite from the repository root before publishing an image.
RUN mvn -B -ntp clean verify -DfailIfNoTests=true \
    -Dtest=ConfigTest,AuthCryptoTest,HealthControllerTest,RoleAssemblyTest,AuthPostgresTest,OutboxPostgresTest,DingComponentsTest
COPY --chown=builder:builder health-probe/HealthProbe.java ./health-probe/HealthProbe.java
RUN javac --release 21 -d /build/health-probe /build/health-probe/HealthProbe.java

FROM eclipse-temurin:21-jre AS runtime
WORKDIR /app
COPY --from=build /build/target/plugworldim-server-0.1.0-SNAPSHOT.jar app.jar
COPY --from=build /build/health-probe/HealthProbe.class /app/health-probe/HealthProbe.class
ENV PWIM_CONFIG_FILE=/run/plugworldim/config.json
USER 10001:10001
ENTRYPOINT ["java", "-jar", "app.jar"]
