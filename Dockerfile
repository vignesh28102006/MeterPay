FROM node:22-bookworm-slim AS web
WORKDIR /build/ui
COPY ui/ .
RUN npm ci && npm run build
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
COPY src src
COPY --from=web /build/src/main/resources/static/app.js src/main/resources/static/app.js
RUN mvn -B -DskipTests package
FROM eclipse-temurin:21-jre
COPY --from=build /build/target/meterpay-*.jar /app.jar
USER 10001
ENTRYPOINT ["java","-jar","/app.jar"]
