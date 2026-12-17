# --- build stage: always runs on the native builder arch (no QEMU emulation) ---
# The app is pure JVM, so installDist output is arch-independent — build it once
# on $BUILDPLATFORM and let each per-arch runtime stage copy the same jars.
FROM --platform=$BUILDPLATFORM eclipse-temurin:25.0.5.1_2-jdk@sha256:ce2ef9d2d67a68de5e196d4de9d743327c44a10b57fe02ec39f572c652cacfd3 AS build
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
FROM eclipse-temurin:25.0.5.1_2-jre-alpine@sha256:69c2a26e9894016e274c880fa542956d005b3755f84db765145185e87405bd89 AS runtime
# The base image is pinned by digest and is rebuilt less often than Alpine publishes fixes: take
# the fixed packages of its Alpine release at build time.
RUN apk upgrade --no-cache
WORKDIR /app
COPY --from=build /src/build/install/smart-id-mock/ ./
# A numeric user, so that "not root" can be checked without looking into the image (the Helm
# chart's default user is this one). The mock writes no file; the JVM wants a writable /tmp.
USER 65532:65532
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=3s --start-period=30s --start-interval=2s \
  CMD wget -qO- http://127.0.0.1:8080/health >/dev/null || exit 1
ENTRYPOINT ["./bin/smart-id-mock"]
