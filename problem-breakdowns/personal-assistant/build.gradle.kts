plugins {
    id("asd.spring-boot-module")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    // OllamaModel streams from Ollama's REST API with RestClient (its auto-configuration is its own starter in Boot 4).
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    // Each user (and the reviewer) authenticates with a bearer JWT; the app checks its signature (a resource server).
    implementation("org.springframework.boot:spring-boot-starter-oauth2-resource-server")
    // The fake world and the benchmark cases are YAML; Jackson 3's YAML format is in Boot's BOM.
    implementation("tools.jackson.dataformat:jackson-dataformat-yaml")
    // The control database (directory, broker, vault, budgets, the fake world) and one database per user live in
    // Postgres: JdbcClient and Flyway, no JPA, so the SQL that makes a guarantee hold (a role that can't connect, a
    // conditional UPDATE, a unique key) stays on screen.
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.postgresql:postgresql") // CellProvisioner sets a password through the driver, which sends its hash
    // A conversation, each task and each user's memory are Temporal workflows. The plain SDK, wired by hand (TemporalConfig): no starter, so every worker
    // and retry option is on screen. Version check: gradle/libs.versions.toml.
    implementation(libs.temporal.sdk)
    // Memory notes are embedded in-process (bge-small-en-v1.5 ships inside its jar), so Ollama keeps one model
    // loaded. Version check: gradle/libs.versions.toml.
    implementation(libs.langchain4j.embeddings.bge.small)
    // The browser reads pages into numbered elements (no JavaScript). Version check: gradle/libs.versions.toml.
    implementation(libs.jsoup)
    // Opt-in adapter only (agent.model.provider=anthropic). Version check: gradle/libs.versions.toml.
    implementation(libs.anthropic.java)

    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.springframework.security:spring-security-test")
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
// Temporal server, review fixes) live apart in src/hardeningTest, in the same packages so they can reach
// package-private pieces. `check` runs both, so CI does too:
//   ./gradlew :problem-breakdowns:personal-assistant:hardeningTest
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
