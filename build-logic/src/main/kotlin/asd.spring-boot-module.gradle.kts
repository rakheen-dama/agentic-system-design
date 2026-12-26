// Convention plugin applied by every module in this repo.
// Usage in a module:  plugins { id("asd.spring-boot-module") }

import org.springframework.boot.gradle.plugin.SpringBootPlugin

plugins {
    java
    id("org.springframework.boot")
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

dependencies {
    // Spring Boot's BOM manages every Spring/Testcontainers/driver version.
    implementation(platform(SpringBootPlugin.BOM_COORDINATES))
    testImplementation(platform(SpringBootPlugin.BOM_COORDINATES))
    "developmentOnly"(platform(SpringBootPlugin.BOM_COORDINATES))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.addAll(listOf("-parameters", "-Xlint:all,-processing,-serial"))
}

// Default test run (and CI): smoke tests against the scripted model only.
// Tests tagged "live" call a real model (local Ollama by default) and never run in CI.
tasks.named<Test>("test") {
    useJUnitPlatform {
        excludeTags("live")
    }
}

// ./gradlew :core-concepts:agents-and-harnesses:liveTest
// Runs only the tests that talk to a real model. Needs Ollama running locally
// (or AGENT_MODEL_PROVIDER=anthropic plus ANTHROPIC_API_KEY and a budget cap).
val testSourceSet = sourceSets["test"]
tasks.register<Test>("liveTest") {
    description = "Runs tests tagged 'live' - they call a real model."
    group = "verification"
    testClassesDirs = testSourceSet.output.classesDirs
    classpath = testSourceSet.runtimeClasspath
    useJUnitPlatform {
        includeTags("live")
    }
    outputs.upToDateWhen { false }
}

// ANTHROPIC_LOG makes the Claude SDK print the text of a failed request, and that can hold the key. The tests ask for it,
// and check that our adapters keep the SDK quiet all the same. They use made-up keys, never the shell's.
tasks.withType<Test>().matching { it.name != "liveTest" }.configureEach {
    listOf("ANTHROPIC_API_KEY", "ANT_API_KEY", "ANTHROPIC_AUTH_TOKEN", "ANTHROPIC_CUSTOM_HEADERS")
        .forEach { environment.remove(it) }
    environment("ANTHROPIC_LOG", "error")
}

tasks.withType<Test>().configureEach {
    testLogging {
        events("passed", "failed", "skipped")
        showStandardStreams = false
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
