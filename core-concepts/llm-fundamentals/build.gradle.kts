plugins {
    id("asd.spring-boot-module")
}

dependencies {
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    // OllamaModel talks to Ollama's REST API with RestClient (its auto-configuration is its own starter in Boot 4).
    implementation("org.springframework.boot:spring-boot-starter-restclient")
    // StructuredCall checks the model's JSON with Bean Validation after parsing it into a record.
    implementation("org.springframework.boot:spring-boot-starter-validation")
    // Policies and orders are YAML fixtures; Jackson 3's YAML format is in Boot's Jackson BOM.
    implementation("tools.jackson.dataformat:jackson-dataformat-yaml")
    // Opt-in adapter only (agent.model.provider=anthropic). Version check: gradle/libs.versions.toml.
    implementation(libs.anthropic.java)

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
}
