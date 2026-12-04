# Multi-stage deterministic build with pinned base image tags
FROM maven:3.9.9-eclipse-temurin-21-alpine AS builder

WORKDIR /workspace

COPY pom.xml ./
RUN mvn -B -ntp dependency:go-offline

COPY src ./src
COPY tests ./tests
COPY data ./data

RUN mvn -B -ntp test package

FROM eclipse-temurin:21-jre-alpine AS runtime

WORKDIR /app

RUN addgroup -S appgroup && adduser -S appuser -G appgroup

COPY --from=builder /workspace/target/bond-pricing-engine-1.0.0.jar /app/app.jar
COPY --from=builder /workspace/data /app/data

RUN chown -R appuser:appgroup /app
USER appuser

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
CMD ["--eval=/app/data/sample-evaluation.json"]
