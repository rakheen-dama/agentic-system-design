plugins {
    id("asd.spring-boot-module")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    // OllamaModel talks to Ollama's REST API with RestClient (its auto-configuration is its own starter in Boot 4).
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    // Issues and verifier checks are YAML fixtures; Jackson 3's YAML format is in Boot's Jackson BOM.
    implementation("tools.jackson.dataformat:jackson-dataformat-yaml")
    // The run record, edits, snapshots, the local code host, slots and the trace live in Postgres: JdbcClient and
    // Flyway, no JPA, so the SQL that makes a write idempotent stays on screen.
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")
    // The run itself is a Temporal workflow. The plain SDK, wired by hand (TemporalConfig): no starter, so every
    // worker and retry option is on screen. Version check: gradle/libs.versions.toml.
    implementation(libs.temporal.sdk)
    // Opt-in adapter only (agent.model.provider=anthropic). Version check: gradle/libs.versions.toml.
    implementation(libs.anthropic.java)
    // The unified diff a maintainer reviews in a proposal. Version check: gradle/libs.versions.toml.
    implementation(libs.java.diff.utils)

    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    // TestWorkflowEnvironment (in-memory Temporal with time skipping) and WorkflowReplayer.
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
// src/test is the lesson: a short path of tests a reader learns from. Regression guards for hardening fixes
// (races, links, ways to fake a verdict) live apart in src/hardeningTest, in the same packages so they can reach
// package-private pieces. `check` runs both, so CI does too:
//   ./gradlew :core-concepts:agents-and-harnesses:hardeningTest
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
