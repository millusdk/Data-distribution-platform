# syntax=docker/dockerfile:1
# Builds any application module of this repository, e.g.
#   docker build --build-arg MODULE=examples/example-loader -t example-loader .

FROM eclipse-temurin:25-jdk AS build
ARG MODULE
WORKDIR /workspace
COPY . .
RUN --mount=type=cache,target=/root/.gradle \
    chmod +x gradlew && \
    ./gradlew --no-daemon ":$(echo "$MODULE" | tr / :):bootJar" && \
    cp "$MODULE"/build/libs/*.jar /workspace/app.jar

FROM eclipse-temurin:25-jre
RUN useradd --system --uid 1001 app
USER app
WORKDIR /app
COPY --from=build /workspace/app.jar app.jar
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
