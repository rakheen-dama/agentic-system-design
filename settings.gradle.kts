pluginManagement {
    includeBuild("build-logic")
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

plugins {
    // Lets Gradle download a JDK 25 toolchain automatically if one isn't installed.
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        mavenCentral()
    }
}

rootProject.name = "agentic-system-design"

// ── Core concepts ────────────────────────────────────────────────────
include(":core-concepts:llm-fundamentals")
include(":core-concepts:context-engineering")
include(":core-concepts:agents-and-harnesses")
include(":core-concepts:rag")
include(":core-concepts:evals")
include(":core-concepts:memory")

// ── Problem breakdowns ───────────────────────────────────────────────
include(":problem-breakdowns:support-agent")
include(":problem-breakdowns:personal-assistant")
include(":problem-breakdowns:incident-investigation-agent")
include(":problem-breakdowns:code-review-bot")
include(":problem-breakdowns:data-analyst-agent")
include(":problem-breakdowns:deep-research-agent")

// ── Agentic patterns ─────────────────────────────────────────────────
include(":agentic-patterns:routing")
include(":agentic-patterns:parallelization")
include(":agentic-patterns:reflection")
include(":agentic-patterns:planning")
include(":agentic-patterns:mcp")
include(":agentic-patterns:goal-monitoring")
include(":agentic-patterns:guardrails")
include(":agentic-patterns:exception-handling-recovery")
include(":agentic-patterns:resource-aware-optimization")
include(":agentic-patterns:a2a")
include(":agentic-patterns:human-in-the-loop")
include(":agentic-patterns:gui-agent")
include(":agentic-patterns:prompt-chaining")
include(":agentic-patterns:quarantined-reader")
include(":agentic-patterns:code-execution")
include(":agentic-patterns:multi-agent-coordination")

// ── The same patterns with a framework ───────────────────────────────
include(":frameworks:workflows")
include(":frameworks:approvals")
