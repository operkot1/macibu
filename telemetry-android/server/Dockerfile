# Build from the telemetry-android/ directory:  docker build -f server/Dockerfile -t dst-server .
FROM gradle:8.14-jdk17 AS build
WORKDIR /src
COPY . .
ENV SKIP_ANDROID=1
RUN gradle :server:installDist --no-daemon -q

FROM eclipse-temurin:17-jre
RUN useradd --system --uid 10001 dst
COPY --from=build /src/server/build/install/server /opt/dst
USER dst
EXPOSE 8080
ENTRYPOINT ["/opt/dst/bin/server"]
