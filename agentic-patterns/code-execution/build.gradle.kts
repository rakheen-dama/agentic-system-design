plugins {
    id("asd.spring-boot-module")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    // OllamaModel talks to Ollama's REST API with RestClient (its auto-configuration is its own starter in Boot 4).
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    // Claude, opt in only.
    implementation(libs.anthropic.java)
    // QueryTool makes a small database of its own for each query. Version 2.5.252, from Spring Boot's BOM.
    implementation("com.h2database:h2")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    // The exam's questions are a YAML file; Jackson 3's YAML format is in Boot's Jackson BOM.
    testImplementation("tools.jackson.dataformat:jackson-dataformat-yaml")
}

// The Python side of the sandbox is developed and tested in py/, and travels in the jar.
tasks.processResources {
    from("py") { include("runner.py") }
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

// The exam's tables, from its saved results and the reader's grades; no model is asked.
// -Pexam=tuning-qwen3.5-4b prints the tuning set's, from build/exam.
tasks.register<JavaExec>("examTable") {
    description = "Prints the exam's tables from its saved results."
    group = "verification"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "com.agenticsystemdesign.codeexecution.exam.ExamTable"
    javaLauncher = javaToolchains.launcherFor(java.toolchain)
    val exam = providers.gradleProperty("exam").getOrElse("held-out-qwen3.5-4b")
    val file = if (exam.startsWith("tuning")) "build/exam/$exam" else "exam/$exam"
    args(Regex("tuning|filmed|held-out").find(exam)?.value ?: exam, "$file.jsonl", "$file-grades.json")
}

// Whatever the shell exports, a test reaches no model: the choice and the keys are taken out of its environment.
tasks.withType<Test>().matching { it.name != "liveTest" }.configureEach {
    listOf("AGENT_MODEL_PROVIDER", "ANTHROPIC_API_KEY", "ANT_API_KEY", "OLLAMA_BASE_URL", "OLLAMA_MODEL",
        "AGENT_BUDGET_USD").forEach { environment.remove(it) }
}
