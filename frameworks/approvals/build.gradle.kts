plugins {
    id("asd.spring-boot-module")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    // Orders, conversations and cards in one file, so that a card outlives the process without a container.
    runtimeOnly("com.h2database:h2")
    // AI Services and tool approval; the client talks to Ollama.
    implementation(libs.langchain4j)
    implementation(libs.langchain4j.ollama)

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation(libs.langchain4j.test) // MockChatModel
    testImplementation("com.h2database:h2") // its server, for two processes on one database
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

// The live test's tables are its result: let them through.
tasks.named<Test>("liveTest") {
    testLogging.showStandardStreams = true
}

// Tables and the reader's sheet, from the live test's saved answers; no model is asked.
// Without --args it reads saved/, where the published run goes; --args=build/live makes those of your own run.
tasks.register<JavaExec>("liveTables") {
    description = "Prints the live test's tables from its saved answers."
    group = "verification"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "com.agenticsystemdesign.approvals.live.Tables"
    javaLauncher = javaToolchains.launcherFor(java.toolchain)
    args("saved")
}

// Whatever the shell exports, a test reaches no model.
tasks.withType<Test>().matching { it.name != "liveTest" }.configureEach {
    listOf("OLLAMA_BASE_URL", "OLLAMA_MODEL", "AGENT_BUDGET_USD").forEach { environment.remove(it) }
}
