// Only resolves the jars for the probes: run.sh reads build/classpath.txt.
plugins { java }

dependencies {
    implementation(platform("org.springframework.boot:spring-boot-dependencies:4.2.0"))
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    implementation("tools.jackson.dataformat:jackson-dataformat-yaml")
    implementation("dev.langchain4j:langchain4j-agentic:1.25.1-beta35")
    implementation("dev.langchain4j:langchain4j-agentic-patterns:1.25.1-beta35")
    implementation("dev.langchain4j:langchain4j-test:1.25.1-beta35")
    implementation("dev.langchain4j:langchain4j-ollama:1.25.1")
    implementation("dev.langchain4j:langchain4j-anthropic:1.25.1")
}

tasks.register("classpath") {
    val jars = sourceSets["main"].runtimeClasspath
    val file = layout.buildDirectory.file("classpath.txt")
    doLast { file.get().asFile.apply { parentFile.mkdirs() }.writeText(jars.asPath) }
}
