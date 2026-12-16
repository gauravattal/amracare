# DEV-016: the backend image. Build the jar first (CI: ./gradlew :bootJar), then:
#   docker build -t amracare-backend backend
# Layers: dependencies change rarely, so pulls on the server stay small.
FROM eclipse-temurin:25.0.5.1_2-jre-noble AS layers
WORKDIR /work
COPY build/libs/amracare-backend.jar app.jar
RUN java -Djarmode=tools -jar app.jar extract --layers --launcher --destination extracted

FROM eclipse-temurin:25.0.5.1_2-jre-noble
LABEL org.opencontainers.image.source="https://github.com/gauravattal/amracare" \
      org.opencontainers.image.description="AmraCare backend (Spring Boot)"
RUN groupadd --system --gid 10001 amracare && useradd --system --uid 10001 --gid amracare --no-create-home amracare
WORKDIR /app
COPY --from=layers /work/extracted/dependencies/ ./
COPY --from=layers /work/extracted/spring-boot-loader/ ./
COPY --from=layers /work/extracted/snapshot-dependencies/ ./
COPY --from=layers /work/extracted/application/ ./
USER 10001:10001
ENV SPRING_PROFILES_ACTIVE=prod \
    TZ=Asia/Kolkata \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=70 -XX:+ExitOnOutOfMemoryError -Djava.security.egd=file:/dev/urandom"
EXPOSE 8080 8081
HEALTHCHECK --interval=15s --timeout=5s --start-period=90s --retries=5 \
  CMD ["bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/8081 && printf 'GET /actuator/health/readiness HTTP/1.0\\r\\n\\r\\n' >&3 && grep -q '\"UP\"' <&3"]
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
