# syntax=docker/dockerfile:1.7

FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
RUN --mount=type=cache,target=/root/.m2 mvn -B -q dependency:go-offline
COPY src ./src
RUN --mount=type=cache,target=/root/.m2 mvn -B -q package -DskipTests

FROM eclipse-temurin:21-jre-jammy AS runtime
RUN apt-get update \
 && apt-get install -y --no-install-recommends curl \
 && rm -rf /var/lib/apt/lists/* \
 && groupadd -r chatify \
 && useradd -r -g chatify -d /app -s /usr/sbin/nologin chatify \
 && mkdir -p /app /data/files \
 && chown -R chatify:chatify /app /data/files
WORKDIR /app
COPY --from=build --chown=chatify:chatify /build/target/chatify-backend.jar app.jar
USER chatify
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
