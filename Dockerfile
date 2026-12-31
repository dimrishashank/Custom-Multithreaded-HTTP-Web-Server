# syntax=docker/dockerfile:1

FROM eclipse-temurin:21-jdk AS builder
WORKDIR /build
COPY src ./src
RUN mkdir -p out && find src -name "*.java" > sources.txt && javac --release 17 -d out @sources.txt

FROM eclipse-temurin:21-jre AS runtime
WORKDIR /app
COPY --from=builder /build/out ./out
COPY public ./public

RUN useradd --system --create-home --shell /usr/sbin/nologin appuser \
    && chown -R appuser:appuser /app
USER appuser

EXPOSE 8080

ENTRYPOINT ["java", "-cp", "out", "com.shashank.httpserver.Main"]
CMD ["--mode=threadpool", "--host=0.0.0.0", "--port=8080", "--static-dir=public", "--cache=true"]
