ARG GRADLE_IMAGE=gradle:latest
ARG JAVA_IMAGE=eclipse-temurin:latest

FROM ${GRADLE_IMAGE} AS builder
WORKDIR /app
COPY . .
RUN (gradle bootJar -x test || gradle build -x test) && \
    rm -f build/libs/*-plain.jar

FROM ${JAVA_IMAGE}
WORKDIR /app
ARG PORT=8888
ENV PORT=${PORT}
COPY --from=builder /app/build/libs/*.jar app.jar
EXPOSE ${PORT}
ENTRYPOINT ["sh", "-c", "java -jar app.jar --server.port=${PORT}"]
