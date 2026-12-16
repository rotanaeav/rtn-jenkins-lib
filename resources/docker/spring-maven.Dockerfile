ARG MAVEN_IMAGE=maven:latest
ARG JAVA_IMAGE=eclipse-temurin:latest

FROM ${MAVEN_IMAGE} AS builder
WORKDIR /app
COPY pom.xml ./
COPY src ./src
RUN mvn clean package -DskipTests

FROM ${JAVA_IMAGE}
WORKDIR /app
ARG PORT=8888
ENV PORT=${PORT}
COPY --from=builder /app/target/*.jar app.jar
EXPOSE ${PORT}
ENTRYPOINT ["sh", "-c", "java -jar app.jar --server.port=${PORT}"]
