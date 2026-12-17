FROM node:22-alpine AS console
WORKDIR /build/frontend
COPY frontend/package*.json ./
RUN npm ci
COPY frontend/ ./
RUN npm run build

FROM maven:3.9-eclipse-temurin-21 AS java
ARG SERVICE
WORKDIR /build
COPY --from=console /build/frontend/dist frontend/dist
COPY ${SERVICE}/ ${SERVICE}/
RUN mvn -B -ntp -f ${SERVICE}/pom.xml verify && cp ${SERVICE}/target/*.jar /build/application.jar

FROM eclipse-temurin:21-jre
RUN apt-get update && DEBIAN_FRONTEND=noninteractive apt-get upgrade -y \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=java /build/application.jar /app/application.jar
RUN mkdir -p /app/data/outbox && chown 10001:10001 /app/data/outbox
USER 10001:10001
ENV SPRING_PROFILES_ACTIVE=prod
# Limit JIT and GC startup work only on the small portfolio instances.
ENTRYPOINT ["sh","-c","case ,$SPRING_PROFILES_ACTIVE, in *,renderfree,*) set -- -XX:TieredStopAtLevel=1 -XX:+UseSerialGC ;; *) set -- ;; esac; exec java \"$@\" -XX:MaxRAMPercentage=70 -jar /app/application.jar"]
