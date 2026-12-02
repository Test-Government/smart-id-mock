# --- build stage: always runs on the native builder arch (no QEMU emulation) ---
# The app is pure JVM, so installDist output is arch-independent — build it once
# on $BUILDPLATFORM and let each per-arch runtime stage copy the same jars.
FROM --platform=$BUILDPLATFORM eclipse-temurin:25.0.3_9-jdk AS build
WORKDIR /src
# Resolve dependencies first, in their own layer, so a source-only change doesn't re-download the world.
COPY gradlew ./
COPY gradle ./gradle
COPY settings.gradle.kts build.gradle.kts ./
RUN chmod +x gradlew && ./gradlew --no-daemon dependencies >/dev/null 2>&1 || true
COPY . .
# COPY brings gradlew back in with whatever mode git recorded, so set the bit again.
RUN chmod +x gradlew && ./gradlew --no-daemon installDist

# --- runtime stage ---
FROM eclipse-temurin:25.0.3_9-jre-alpine AS runtime
WORKDIR /app
COPY --from=build /src/build/install/smart-id-mock/ ./
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=3s --start-period=30s --start-interval=2s \
  CMD wget -qO- http://127.0.0.1:8080/health >/dev/null || exit 1
ENTRYPOINT ["./bin/smart-id-mock"]
