# Build stage: Maven and Java 25. Nothing needs to be installed on your computer except Docker.
FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /build
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
RUN mvn -q -B -DskipTests package

# Runtime stage: Java only, not run as root.
FROM eclipse-temurin:25-jre-alpine
# The newest security fixes of the base image.
RUN apk upgrade --no-cache && addgroup -S app && adduser -S app -G app
WORKDIR /app
# Used only when ELIGIBILITY_PUBLISH_DIR points here (docker-compose.yml does).
RUN mkdir published && chown app:app published
COPY --from=build /build/target/eligibility-service-*.jar app.jar
USER app
EXPOSE 8080
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
