FROM eclipse-temurin:25-jdk-alpine AS build
WORKDIR /src
COPY . .
# A Windows checkout with core.autocrlf=true has CRLF in mvnw, which /bin/sh cannot run.
RUN tr -d '\r' < mvnw > mvnw.lf && mv mvnw.lf mvnw && chmod +x mvnw
RUN ./mvnw --batch-mode -pl apps/compact -am -DskipTests package

FROM eclipse-temurin:25-jre-alpine
# Take Alpine security fixes published after the base image was built.
RUN apk upgrade --no-cache
WORKDIR /app
COPY --from=build /src/apps/compact/target/compact-*.jar app.jar
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
