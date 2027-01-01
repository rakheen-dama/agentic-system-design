plugins {
    id("asd.spring-boot-module")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    // OllamaModel talks to Ollama's REST API with RestClient (its auto-configuration is its own starter in Boot 4).
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    // Claude, opt in only.
    implementation(libs.anthropic.java)
    // The mill's catalogues are a YAML fixture; Jackson 3's YAML format is in Boot's Jackson BOM.
    implementation("tools.jackson.dataformat:jackson-dataformat-yaml")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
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

// The exam's table is its result: let it through.
tasks.named<Test>("liveTest") {
    testLogging.showStandardStreams = true
}

// Every table that the saved results in exam/ give; no model is asked. --args=build/exam makes those of your own run.
tasks.register<JavaExec>("examTable") {
    description = "Prints the exam's tables from its saved results."
    group = "verification"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "com.agenticsystemdesign.multiagentcoordination.exam.ExamTable"
    javaLauncher = javaToolchains.launcherFor(java.toolchain)
    args("exam")
}

// Whatever the shell exports, a test reaches no model: the choice and the keys are taken out of its environment.
tasks.withType<Test>().matching { it.name != "liveTest" }.configureEach {
    listOf("AGENT_MODEL_PROVIDER", "ANTHROPIC_API_KEY", "ANT_API_KEY", "OLLAMA_BASE_URL", "OLLAMA_MODEL",
        "AGENT_BUDGET_USD", "EXAM").forEach { environment.remove(it) }
}
