plugins {
    id("asd.spring-boot-module")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    // OllamaModel streams from Ollama's REST API with RestClient (its auto-configuration is its own starter in Boot 4).
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    // Benchmark cases are YAML; Jackson 3's YAML format is in Boot's BOM.
    implementation("tools.jackson.dataformat:jackson-dataformat-yaml")
    // Reviews, findings, verdicts, the code graph and the fake GitHub live in Postgres: JdbcClient and Flyway, no JPA,
    // so the SQL that makes a guarantee hold (a conditional UPDATE on a budget row, the foreign key from a posted
    // finding to its SUPPORTED verdict) stays on screen.
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")
    // Every review is a Temporal workflow. The plain SDK, wired by hand
    // (TemporalConfig): no starter, so every worker and retry option is on screen. Version check: libs.versions.toml.
    implementation(libs.temporal.sdk)
    // The `mixed` profile: Claude Haiku 5.5 reviews, Claude Sonnet 5.6 verifies. Version check: libs.versions.toml.
    implementation(libs.anthropic.java)
    // Reads commits, trees and diffs from a bare repository by SHA, without a checkout. Version check: libs.versions.toml.
    implementation(libs.jgit)

    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    // TestWorkflowEnvironment: in-memory Temporal with time skipping.
    testImplementation(libs.temporal.testing)
    testImplementation("org.awaitility:awaitility")
}

// demo.sh runs the app jar with this launcher when the java on PATH is older than the toolchain's (Java 25).
tasks.register("printJavaLauncher") {
    description = "Prints the path of the Java toolchain's launcher."
    val launcher = javaToolchains.launcherFor(java.toolchain)
    doLast { println(launcher.get().executablePath.asFile.absolutePath) }
}

// ── Hardening tests ───────────────────────────────────────────────────
// src/test is the lesson: a short path of tests a reader learns from. Regression guards (a worker restart on a real
// Temporal server, a GitHub post whose reply is lost, review fixes) live apart in src/hardeningTest, in the same
// packages so they can reach package-private pieces. `check` runs both, so CI does too:
//   ./gradlew :problem-breakdowns:code-review-bot:hardeningTest
val hardeningTest: SourceSet = sourceSets.create("hardeningTest") {
    compileClasspath += sourceSets.main.get().output + sourceSets.test.get().output
    runtimeClasspath += sourceSets.main.get().output + sourceSets.test.get().output
}
configurations[hardeningTest.implementationConfigurationName].extendsFrom(configurations.testImplementation.get())
configurations[hardeningTest.runtimeOnlyConfigurationName].extendsFrom(configurations.testRuntimeOnly.get())

val hardeningTestTask = tasks.register<Test>("hardeningTest") {
    description = "Runs the hardening tests: regression guards kept apart from the lesson's tests."
    group = "verification"
    testClassesDirs = hardeningTest.output.classesDirs
    classpath = hardeningTest.runtimeClasspath
    useJUnitPlatform()
    shouldRunAfter(tasks.test)
}
tasks.check { dependsOn(hardeningTestTask) }
