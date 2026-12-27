# One file for all programs: docker build --build-arg PROGRAM=server|carrier|receiver
FROM eclipse-temurin:25-jdk-alpine AS build
ARG PROGRAM
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts gradle.properties *.lockfile ./
COPY gradle gradle
COPY domain domain
COPY carrier carrier
COPY receiver receiver
COPY server server
RUN --mount=type=cache,target=/root/.gradle,sharing=locked ./gradlew --no-daemon --console=plain :$PROGRAM:bootJar \
    && java -Djarmode=tools -jar $PROGRAM/build/libs/$PROGRAM-*.jar extract --layers --launcher --destination /layers

FROM eclipse-temurin:25-jre-alpine
RUN adduser -S -u 10001 secondpost
WORKDIR /app
COPY --from=build /layers/dependencies/ ./
COPY --from=build /layers/spring-boot-loader/ ./
COPY --from=build /layers/snapshot-dependencies/ ./
COPY --from=build /layers/application/ ./
USER 10001
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=70", "org.springframework.boot.loader.launch.JarLauncher"]
