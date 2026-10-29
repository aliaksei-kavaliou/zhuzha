import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.compose.compiler)
}

android {
    namespace = "com.inkfirst.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.zhuzha"
        minSdk = 26
        targetSdk = 36
        // Rises on EVERY upload, including one Play rejects or you
        // replace — a number Play has seen is spent for good. 1 went to the
        // internal track on 2026-10-27; this is the next one.
        versionCode = 2
        versionName = "0.1.0"
        // Whether Application installs Onyx's hidden-API exemption at all.
        // Default true. Build with -Pzhuzha.hiddenApiBypass=false to find out
        // whether the pen SDK still needs it on current Boox firmware: Play
        // flags the hiddenapibypass dependency BY NAME, so if the pen works
        // without the exemption the dependency can be dropped outright.
        buildConfigField(
            "boolean",
            "APPLY_HIDDEN_API_BYPASS",
            (providers.gradleProperty("zhuzha.hiddenApiBypass")
                .orNull?.toBoolean() ?: true).toString(),
        )
        // Onyx pen SDK ships prebuilt native libs only for arm; strip the
        // rest from the release to keep APK small and avoid loader misses.
        ndk {
            abiFilters += listOf("armeabi-v7a", "arm64-v8a")
        }
    }

    // Release signing is OPTIONAL BY DESIGN. This repository is public, so a
    // clone with no keystore must still build — it simply produces an unsigned
    // release, which is fine for anyone who is not publishing to Play. The
    // properties live in ~/.gradle/gradle.properties, never here: a keystore
    // path is harmless, a password in a public repo is not.
    val uploadStore = providers.gradleProperty("ZHUZHA_UPLOAD_STORE_FILE").orNull

    signingConfigs {
        if (uploadStore != null) {
            create("upload") {
                storeFile = file(uploadStore)
                storePassword = providers.gradleProperty("ZHUZHA_UPLOAD_STORE_PASSWORD").get()
                keyAlias = providers.gradleProperty("ZHUZHA_UPLOAD_KEY_ALIAS").get()
                keyPassword = providers.gradleProperty("ZHUZHA_UPLOAD_KEY_PASSWORD").get()
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // findByName rather than getByName: absent on a machine without
            // the keystore, and null here means "leave it unsigned".
            signingConfig = signingConfigs.findByName("upload")
        }
        debug {
            // So a test build can sit BESIDE the Play build on the device
            // instead of forcing an uninstall. Its books live under
            // .../app.zhuzha.debug/, so it cannot see the real library — fine,
            // because the demo book ships inside the APK.
            applicationIdSuffix = ".debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        // For APPLY_HIDDEN_API_BYPASS above; AGP 8 generates no BuildConfig
        // unless asked.
        buildConfig = true
    }

    // Plain JVM unit tests, for the pure logic that has no business needing a
    // device — TapRouting above all, whose whole reason for existing is that
    // the tap rules drifted apart once already.
    testOptions {
        unitTests.all { it.useJUnitPlatform() }
    }

    packaging {
        // Three of Onyx's transitive artifacts each ship their own copy of
        // libc++_shared.so. They're the same runtime; keep the first.
        jniLibs {
            // All ABIs, not just the two we ship — the merge task runs before
            // abiFilters strips the unused ones.
            pickFirsts += "**/libc++_shared.so"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    implementation(project(":core"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.security.crypto)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    debugImplementation(libs.androidx.compose.ui.tooling)

    // Onyx pen SDK — direct-to-EPD raw drawing for Boox stylus.
    // hiddenapibypass is what makes the pen ink LIVE: without the exemption
    // TouchHelper still opens and still reports points, but the driver stops
    // marking the panel and every stroke arrives late. Measured 2026-10-29;
    // see the KDoc on InkFirstApplication before changing either line.
    // The call is BEST-EFFORT and wrapped, and Play's review flags this
    // dependency BY NAME — passable with "proceed anyway".
    implementation("com.onyx.android.sdk:onyxsdk-pen:1.5.4")
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:6.1")
}
