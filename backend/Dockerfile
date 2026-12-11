# Builds the whole app into one image: the React frontend is compiled and served by Spring Boot.
# Build from the repository root:  docker build -f backend/Dockerfile .

# -------- STAGE 1: frontend --------
FROM node:24-alpine AS frontend
WORKDIR /frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci
COPY frontend/ ./
RUN npm run build

# -------- STAGE 2: backend (Maven, dependency layer cached) --------
FROM maven:3.9-eclipse-temurin-25 AS backend
WORKDIR /app
COPY backend/pom.xml ./
RUN mvn -q -B -DskipTests dependency:go-offline
COPY backend/src ./src
COPY --from=frontend /frontend/dist ./src/main/resources/static
RUN mvn -q -B -DskipTests package

# -------- STAGE 3: runtime --------
FROM eclipse-temurin:25-jre-jammy AS runtime
WORKDIR /app

RUN useradd -r -u 10001 -g users appuser \
 && mkdir -p /app/tmp && chown -R appuser:users /app/tmp
ENV TMPDIR=/app/tmp

COPY --from=backend /app/target/*.jar /app/app.jar

EXPOSE 8080

ENV JAVA_OPTS="-XX:+UseG1GC -XX:MaxRAMPercentage=75 -XX:InitialRAMPercentage=50 -XX:+ExitOnOutOfMemoryError"
ENV SPRING_PROFILES_ACTIVE=prod

# The JRE image has no curl or wget: bash's /dev/tcp is enough to ask the health endpoint.
HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
  CMD ["bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/8080 && printf 'GET /actuator/health HTTP/1.0\\r\\nHost: localhost\\r\\n\\r\\n' >&3 && grep -q '\"status\":\"UP\"' <&3"]

USER appuser
ENTRYPOINT ["sh","-c","exec java $JAVA_OPTS -jar /app/app.jar"]
