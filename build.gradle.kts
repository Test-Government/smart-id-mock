plugins {
    application
    groovy // Spock (Groovy) tests under src/test/groovy
}

group = "ee.testgov"
version = "0.1.0-SNAPSHOT"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation("io.javalin:javalin:7.2.2")
    // Pin the whole Jackson family via the BOM: the javalin-openapi plugin drags in jackson-bom 2.21.0
    // transitively, so declaring 2.21.4 here (higher wins) keeps every jackson module aligned and off the
    // vulnerable 2.19.0–2.21.3 range.
    implementation(platform("com.fasterxml.jackson:jackson-bom:2.21.4"))
    implementation("com.fasterxml.jackson.core:jackson-databind")
    implementation("com.fasterxml.jackson.datatype:jackson-datatype-jsr310")
    implementation("com.github.ben-manes.caffeine:caffeine:3.1.8")
    implementation("org.bouncycastle:bcpkix-jdk18on:1.84")
    implementation("org.slf4j:slf4j-simple:2.0.16")
    // GET /metrics: Micrometer's meters in the Prometheus text format (metrics/MockMetrics).
    implementation("io.micrometer:micrometer-registry-prometheus:1.18.0")

    // OpenAPI: spec generated at compile time from @OpenApi annotations, served + Swagger UI.
    implementation("io.javalin.community.openapi:javalin-openapi-plugin:7.2.2")
    implementation("io.javalin.community.openapi:javalin-swagger-plugin:7.2.2")
    annotationProcessor("io.javalin.community.openapi:openapi-annotation-processor:7.2.2")

    // Test framework: Spock (Groovy 5) + rest-assured, running on the JUnit Platform.
    testImplementation("org.apache.groovy:groovy:5.0.7")
    testImplementation("org.spockframework:spock-core:2.4-groovy-5.0")
    testImplementation("io.rest-assured:rest-assured:6.0.1")
    // rest-assured pulls commons-codec 1.11 (flagged WS-2019-0379); force a patched version (test scope only).
    testImplementation("commons-codec:commons-codec:1.17.1")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    // SK's official v3 client — acceptance harness verifying the mock against real RP code.
    // See docs/acceptance.md.
    testImplementation("ee.sk.smartid:smart-id-java-client:3.2")
}

application {
    mainClass = "ee.testgov.smartidmock.Application"
}

tasks.withType<JavaCompile> {
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Xlint:-processing"))
}

tasks.test {
    useJUnitPlatform()
}
