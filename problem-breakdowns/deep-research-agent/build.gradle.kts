plugins {
    id("asd.spring-boot-module")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    // OllamaModel talks to Ollama's REST API with RestClient (its auto-configuration is its own starter in Boot 4).
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    // Plain SQL, no JPA: the keys, checks and triggers that make the ledger's guarantees hold stay on screen.
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    // Not only at run time: the app's password reaches the migration as a hash that the driver makes.
    implementation("org.postgresql:postgresql")
    // Claude, opt in only. Version check: gradle/libs.versions.toml.
    implementation(libs.anthropic.java)

    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    // SettingsTest reads application.yaml as it stands there.
    testImplementation("tools.jackson.dataformat:jackson-dataformat-yaml")
}

// demo.sh runs the app jar with this launcher when the java on PATH is older than the toolchain's (Java 25).
tasks.register("printJavaLauncher") {
    description = "Prints the path of the Java toolchain's launcher."
    val launcher = javaToolchains.launcherFor(java.toolchain)
    doLast { println(launcher.get().executablePath.asFile.absolutePath) }
}

// ── Hardening tests ───────────────────────────────────────────────────
// src/test is the lesson: a short path of tests a reader learns from. Edge cases, attacks and wire formats live apart
// in src/hardeningTest, in the same packages so they can reach package-private pieces. `check` runs both.
val hardeningTest: SourceSet = sourceSets.create("hardeningTest") {
    compileClasspath += sourceSets.main.get().output + sourceSets.test.get().output
    runtimeClasspath += sourceSets.main.get().output + sourceSets.test.get().output
}
configurations[hardeningTest.implementationConfigurationName].extendsFrom(configurations.testImplementation.get())
configurations[hardeningTest.runtimeOnlyConfigurationName].extendsFrom(configurations.testRuntimeOnly.get())

val hardeningTestTask = tasks.register<Test>("hardeningTest") {
    description = "Runs the hardening tests: attacks and edge cases kept apart from the lesson's tests."
    group = "verification"
    testClassesDirs = hardeningTest.output.classesDirs
    classpath = hardeningTest.runtimeClasspath
    useJUnitPlatform {
        excludeTags("live")
    }
    shouldRunAfter(tasks.test)
}
tasks.check { dependsOn(hardeningTestTask) }

// The live tests' tables are their result: let them through.
tasks.named<Test>("liveTest") {
    testLogging.showStandardStreams = true
}

// Of the saved results in exam/; no model is asked. --args=build/exam/exam takes those of your own run.
mapOf("examTable" to ("ExamTable" to "Prints the exam's tables, and what was written down before it for each outcome."),
    "examSheets" to ("Sheets" to "Writes what two people have to read, without the versions' names.")).forEach { (task, what) ->
    tasks.register<JavaExec>(task) {
        description = what.second
        group = "verification"
        classpath = sourceSets.test.get().runtimeClasspath
        mainClass = "com.agenticsystemdesign.deepresearchagent.exam.${what.first}"
        javaLauncher = javaToolchains.launcherFor(java.toolchain)
        args("exam")
    }
}

// Whatever the shell exports, a test reaches no model: the choice and the keys are taken out of its environment.
tasks.withType<Test>().matching { it.name != "liveTest" }.configureEach {
    listOf("AGENT_MODEL_PROVIDER", "ANTHROPIC_API_KEY", "ANT_API_KEY", "AGENT_CLAUDE_MODEL", "OLLAMA_BASE_URL", "OLLAMA_MODEL",
        "AGENT_BUDGET_USD", "EXAM", "EXAM_ASKED", "EXAM_FIRST", "APP_PASSWORD", "POSTGRES_PASSWORD").forEach { environment.remove(it) }
}
