plugins {
    id("asd.spring-boot-module")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    // OllamaModel talks to Ollama's REST API with RestClient (its auto-configuration is its own starter in Boot 4).
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    // Issues are YAML fixtures; Jackson 3's YAML format is in Boot's Jackson BOM.
    implementation("tools.jackson.dataformat:jackson-dataformat-yaml")
    // Tasks, the run log, leases, approvals and the trace live in Postgres: JdbcClient and Flyway, no JPA, so the
    // SQL that claims a task or fences a dead worker stays on screen.
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")
    // Opt-in adapter only (agent.model.provider=anthropic). Version check: gradle/libs.versions.toml.
    implementation(libs.anthropic.java)

    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
}

// ── Hardening tests ───────────────────────────────────────────────────
// src/test is the lesson: a short path of tests a reader learns from. Regression guards for hardening fixes
// (races, fencing, links, ways to fake a verdict) live apart in src/hardeningTest, in the same packages so they can
// reach package-private pieces. `check` runs both, so CI does too:
//   ./gradlew :core-concepts:agents-and-harnesses:hardeningTest
val hardeningTest: SourceSet by sourceSets.creating {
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
