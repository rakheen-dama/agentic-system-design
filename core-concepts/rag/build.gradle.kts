import java.net.URI
import java.security.MessageDigest

plugins {
    id("asd.spring-boot-module")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    // OllamaModel talks to Ollama's REST API with RestClient (its auto-configuration is its own starter in Boot 4).
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    // Corpus front matter and the fixtures are YAML; Jackson 3's YAML format is in Boot's Jackson BOM.
    implementation("tools.jackson.dataformat:jackson-dataformat-yaml")
    // The source wiki, the index (BM25 + vectors), the directory and the traces live in one Postgres: JdbcClient
    // and Flyway, no JPA, so the SQL that decides what may reach a prompt stays on screen.
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")
    // In-process models (version check: gradle/libs.versions.toml). bge-small-en-v1.5 ships inside its jar.
    implementation(libs.langchain4j.embeddings.bge.small)
    // The cross-encoder reranker's runtime; the model file itself comes from `downloadReranker` (below).
    implementation(libs.langchain4j.onnx.scoring)
    // Opt-in adapter only (agent.model.provider=anthropic). Version check: gradle/libs.versions.toml.
    implementation(libs.anthropic.java)

    developmentOnly("org.springframework.boot:spring-boot-docker-compose")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.awaitility:awaitility")
}

// ── The reranker's model file ─────────────────────────────────────────
// cross-encoder/ms-marco-MiniLM-L6-v2 (Apache-2.0), exported to ONNX by its authors, pinned to one commit of its
// Hugging Face repository and checked against SHA-256 sums recorded on 2026-12-13. It is 91 MB, so it is not in
// the repo: `./gradlew :core-concepts:rag:downloadReranker` fetches it once into ~/.cache. Only live runs and the
// demo use it; `test` and CI use a scripted reranker and never download anything.
val rerankerCommit = "233902d25c440f23af6f7d6e94d2946bac0bee0a"
val rerankerDir = File(System.getProperty("user.home"),
    ".cache/agentic-system-design/models/ms-marco-MiniLM-L6-v2/$rerankerCommit")
val rerankerFiles = mapOf(
    "onnx/model.onnx" to "5d3e70fd0c9ff14b9b5169a51e957b7a9c74897afd0a35ce4bd318150c1d4d4a",
    "tokenizer.json" to "d241a60d5e8f04cc1b2b3e9ef7a4921b27bf526d9f6050ab90f9267a1f9e5c66",
)

tasks.register("downloadReranker") {
    description = "Downloads the pinned cross-encoder reranker (91 MB) into ~/.cache and checks its SHA-256."
    group = "rag"
    // Locals, not the script's vals: the configuration cache can't serialize references to the script object.
    val commit = rerankerCommit
    val dir = rerankerDir
    val files = rerankerFiles
    doLast {
        fun sha256Of(file: File): String = file.inputStream().use { input ->
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }
        files.forEach { (path, sha256) ->
            val target = File(dir, path.substringAfterLast('/'))
            if (target.exists() && sha256Of(target) == sha256) {
                println("ok       ${target.absolutePath}")
                return@forEach
            }
            target.parentFile.mkdirs()
            val url = "https://huggingface.co/cross-encoder/ms-marco-MiniLM-L6-v2/resolve/$commit/$path"
            val partial = File(target.path + ".part")
            URI(url).toURL().openStream().use { input -> partial.outputStream().use { input.copyTo(it) } }
            val actual = sha256Of(partial)
            if (actual != sha256) {
                partial.delete()
                throw GradleException("$path: SHA-256 $actual, expected $sha256; refusing to use it")
            }
            partial.renameTo(target)
            println("fetched  ${target.absolutePath}")
        }
    }
}


// Live tests use the cross-encoder when it has been downloaded.
tasks.named<Test>("liveTest") {
    systemProperty("rag.reranker.model-dir", rerankerDir.absolutePath)
}

tasks.named<org.springframework.boot.gradle.tasks.run.BootRun>("bootRun") {
    systemProperty("rag.reranker.model-dir", rerankerDir.absolutePath)
}

// demo.sh runs the app jar with this launcher when the java on PATH is older than the toolchain's (Java 25).
tasks.register("printJavaLauncher") {
    description = "Prints the path of the Java toolchain's launcher."
    val launcher = javaToolchains.launcherFor(java.toolchain)
    doLast { println(launcher.get().executablePath.asFile.absolutePath) }
}

// ── Hardening tests ───────────────────────────────────────────────────
// src/test is the lesson: a short path of tests a reader learns from. Regression guards for review fixes, races
// and edge cases live apart in src/hardeningTest, in the same packages so they can reach package-private pieces.
// `check` runs both, so CI does too:   ./gradlew :core-concepts:rag:hardeningTest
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
    useJUnitPlatform {
        excludeTags("live")
    }
    shouldRunAfter(tasks.test)
}
tasks.check { dependsOn(hardeningTestTask) }
