# syntax=docker/dockerfile:1

# Compiles every module once. The three runtime targets below all copy from this stage,
# so building all images runs Maven a single time.
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY . .
# Tests need Docker (Testcontainers), which is not available during an image build; CI runs them.
# The cache mount keeps downloaded dependencies between builds without baking them into a layer.
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp package -DskipTests

# Shared runtime: JRE only, unprivileged user, curl for container healthchecks.
FROM eclipse-temurin:21-jre AS runtime
RUN apt-get update \
 && apt-get install -y --no-install-recommends curl \
 && rm -rf /var/lib/apt/lists/* \
 && useradd --system --uid 10001 --no-create-home paymesh
WORKDIR /app
USER paymesh
# The heap is capped explicitly: left alone, each JVM would size itself from the whole Docker VM.
ENV JAVA_OPTS="-Xmx256m"
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]

FROM runtime AS psp-simulator
COPY --from=build /workspace/psp-simulator/target/pspsimulator-*.jar /app/app.jar
RUN test -s /app/app.jar
EXPOSE 8082

FROM runtime AS ledger-service
COPY --from=build /workspace/ledger-service/target/ledger-service-*.jar /app/app.jar
EXPOSE 8081

FROM runtime AS payment-service
COPY --from=build /workspace/payment-service/target/payment-service-*.jar /app/app.jar
EXPOSE 8080

FROM runtime AS merchant-simulator
COPY --from=build /workspace/merchant-simulator/target/merchant-simulator-*.jar /app/app.jar
EXPOSE 8084

FROM runtime AS verifier-worker
# The checkpoint lives on a volume. Creating the directory here, owned by the unprivileged user,
# is what lets a fresh named volume be written to.
USER root
RUN mkdir /data && chown paymesh /data
USER paymesh
COPY --from=build /workspace/verifier-worker/target/verifier-worker-*.jar /app/app.jar
EXPOSE 8083