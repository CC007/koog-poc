plugins {
  // Apply the shared build logic from a convention plugin.
  // The shared code is located in `buildSrc/src/main/kotlin/kotlin-jvm.gradle.kts`.
  id("buildsrc.convention.kotlin-jvm")

  // Apply the Application plugin to add support for building an executable JVM application.
  application
}

dependencies {
  // Project "app" depends on project "utils". (Project paths are separated with ":", so ":utils" refers to the top-level "utils" project.)
  implementation(project(":utils"))
  implementation(libs.koogAgents)
  implementation(libs.koogAgentsAdditions)
  implementation(libs.koog.prompt.executor.clients)
  implementation(libs.koog.prompt.llm)
  constraints {
    implementation("ai.koog:prompt-llm:1.0.0")
  }
  implementation("com.iodesystems.koog-claude-code:koog-claude-code:0.1.2-SNAPSHOT")
}

application {
  // Define the Fully Qualified Name for the application main class
  // (Note that Kotlin compiles `App.kt` to a class with FQN `com.example.app.AppKt`.)
  mainClass = "com.github.cc007.tools.app.AppKt"
}
