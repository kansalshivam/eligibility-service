# Build: ./mvnw -DskipTests package   then   docker build -t eligibility-service:0.2.0 .
FROM eclipse-temurin:25-jre-alpine
# Take the base image's latest security fixes (scans found high OpenSSL findings on 1 and 3 Dec, each fixed by the next Alpine release).
RUN apk upgrade --no-cache && addgroup -S app && adduser -S app -G app
WORKDIR /app
COPY target/eligibility-service-*.jar app.jar
USER app
EXPOSE 8080
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
