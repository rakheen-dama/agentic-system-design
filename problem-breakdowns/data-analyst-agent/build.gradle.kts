plugins {
    id("asd.spring-boot-module")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    // OllamaModel talks to Ollama's REST API with RestClient (its auto-configuration is its own starter in Boot 4).
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    // The catalogue of figures and the word lists are YAML; Jackson 3's YAML format is in Boot's Jackson BOM.
    implementation("tools.jackson.dataformat:jackson-dataformat-yaml")
    // Plain SQL, no JPA: the logins, policies and keys that make the guarantees hold stay on screen.
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")
    // AnthropicModel only, the opt-in model for one-off queries. Version check: gradle/libs.versions.toml.
    implementation(libs.anthropic.java)

    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.testcontainers:testcontainers-postgresql")
}

// demo.sh runs the app jar with this launcher when the java on PATH is older than the toolchain's (Java 25).
tasks.register("printJavaLauncher") {
    description = "Prints the path of the Java toolchain's launcher."
    val launcher = javaToolchains.launcherFor(java.toolchain)
    doLast { println(launcher.get().executablePath.asFile.absolutePath) }
}

// ── Hardening tests ───────────────────────────────────────────────────
// src/test is the lesson: a short path of tests a reader learns from. Races, edge cases and wire formats live apart
// in src/hardeningTest, in the same packages so they can reach package-private pieces. `check` runs both.
val hardeningTest: SourceSet = sourceSets.create("hardeningTest") {
    compileClasspath += sourceSets.main.get().output + sourceSets.test.get().output
    runtimeClasspath += sourceSets.main.get().output + sourceSets.test.get().output
}
configurations[hardeningTest.implementationConfigurationName].extendsFrom(configurations.testImplementation.get())
configurations[hardeningTest.runtimeOnlyConfigurationName].extendsFrom(configurations.testRuntimeOnly.get())

val hardeningTestTask = tasks.register<Test>("hardeningTest") {
    description = "Runs the hardening tests: races and edge cases kept apart from the lesson's tests."
    group = "verification"
    testClassesDirs = hardeningTest.output.classesDirs
    classpath = hardeningTest.runtimeClasspath
    useJUnitPlatform {
        excludeTags("live")
    }
    shouldRunAfter(tasks.test)
}
tasks.check { dependsOn(hardeningTestTask) }
