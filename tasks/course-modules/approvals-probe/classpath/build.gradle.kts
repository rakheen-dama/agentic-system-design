// Only resolves the jars for the probes: run.sh reads build/<name>.txt. -Plc=1.26.0 -Plcb=1.26.0-beta36 tries another version.
plugins { java }

val lc = providers.gradleProperty("lc").getOrElse("1.25.1")
val lcb = providers.gradleProperty("lcb").getOrElse("1.25.1-beta35")

fun jars(name: String, vararg notations: String) {
    val conf = configurations.create(name)
    dependencies { conf(platform("org.springframework.boot:spring-boot-dependencies:4.2.0")); notations.forEach { conf(it) } }
    tasks.register("$name-classpath") {
        val file = layout.buildDirectory.file("$name.txt")
        val paths = conf.incoming.files
        doLast { file.get().asFile.apply { parentFile.mkdirs() }.writeText(paths.asPath) }
    }
}

jars("langchain4j", "org.springframework.boot:spring-boot-starter-jdbc", "com.h2database:h2",
    "dev.langchain4j:langchain4j:$lc", "dev.langchain4j:langchain4j-ollama:$lc", "dev.langchain4j:langchain4j-agentic:$lcb",
    "dev.langchain4j:langchain4j-test:$lcb")
jars("springai", "org.springframework.boot:spring-boot-starter", "org.springframework.ai:spring-ai-client-chat:2.1.1",
    "org.springframework.ai:spring-ai-ollama:2.1.1")
