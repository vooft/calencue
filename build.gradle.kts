plugins {
    // this is necessary to avoid the plugins to be loaded multiple times
    // in each subproject's classloader
    alias(libs.plugins.androidApplication) apply false
    alias(libs.plugins.androidMultiplatformLibrary) apply false
    alias(libs.plugins.composeMultiplatform) apply false
    alias(libs.plugins.composeCompiler) apply false
    alias(libs.plugins.kotlinJvm) apply false
    alias(libs.plugins.kotlinMultiplatform) apply false
    alias(libs.plugins.kotlinSerialization) apply false
    alias(libs.plugins.kotest) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.detekt) apply false
    alias(libs.plugins.kotlinter) apply false
}

subprojects {
    // A compiler warning fails the build, on every target.
    tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask<*>>().configureEach {
        compilerOptions.allWarningsAsErrors = true
    }

    // Static analysis only: the formatting rule set of detekt is left out.
    apply(plugin = "dev.detekt")
    extensions.configure<dev.detekt.gradle.extensions.DetektExtension> {
        buildUponDefaultConfig = true
        config.setFrom(rootProject.layout.projectDirectory.file("config/detekt/detekt.yml"))
    }
    tasks.withType<dev.detekt.gradle.Detekt>().configureEach {
        // Generated sources, such as BuildConfig, are not ours to fix.
        exclude { it.file.invariantSeparatorsPath.contains("/build/") }
    }
    // Formatting is checked by lintKotlin and applied by formatKotlin; the rules are in .editorconfig.
    apply(plugin = "org.jmailen.kotlinter")
    tasks.withType<org.jmailen.gradle.kotlinter.tasks.ConfigurableKtLintTask>().configureEach {
        exclude { it.file.invariantSeparatorsPath.contains("/build/") }
    }

    // In a multiplatform module the plain detekt task has no sources of its own: each source set has a task.
    plugins.withId("org.jetbrains.kotlin.multiplatform") {
        tasks.named("detekt") {
            dependsOn(tasks.withType<dev.detekt.gradle.Detekt>().matching { it.name.endsWith("SourceSet") })
        }
    }
}