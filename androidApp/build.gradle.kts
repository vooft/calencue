import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_11
    }
}
dependencies {
    implementation(projects.shared)

    implementation(libs.androidx.activity.compose)

    implementation(libs.compose.uiToolingPreview)
    debugImplementation(libs.compose.uiTooling)
}

android {
    namespace = "io.github.vooft.calencue"
    compileSdk {
        version = release(libs.versions.android.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
        }
    }

    defaultConfig {
        applicationId = "io.github.vooft.calencue"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        // The release workflow passes both; a newer build must have a higher code to install over an older one.
        versionCode = providers.gradleProperty("calencue.versionCode").map(String::toInt).getOrElse(1)
        versionName = providers.gradleProperty("calencue.version").getOrElse("1.0.0")
    }

    // A release build is signed only where a keystore is supplied through the environment, as the release workflow
    // does. Google sign-in works only for an app signed with the key whose fingerprint the OAuth client lists.
    val releaseKeystore = providers.environmentVariable("CALENCUE_ANDROID_KEYSTORE_FILE").orNull?.takeIf { it.isNotBlank() }
    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = providers.environmentVariable("CALENCUE_ANDROID_KEYSTORE_PASSWORD").orNull
                keyAlias = providers.environmentVariable("CALENCUE_ANDROID_KEY_ALIAS").orNull
                keyPassword = providers.environmentVariable("CALENCUE_ANDROID_KEY_PASSWORD").orNull
            }
        }
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            if (releaseKeystore != null) signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}