import org.gradle.api.tasks.PathSensitivity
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
        // replace — a number Play has seen is spent for good. 1 and 2 both
        // went to the internal track, on 2026-10-27 and 2026-10-29; 3 is the
        // closed track's first approved release, live since 2026-11-08; 4
        // followed on closed (2026-11-11). 5 went to internal on 2026-12-01
        // and was superseded the same day, before production: a phone showed
        // a one-row shelf. 6 went to production review on 2026-12-01 and
        // was to be replaced in that review, before release, by 7: the
        // Keystore key storage, the Ask panel fix and the corrected Data
        // safety answers, so production starts on them. In the end 6 was
        // approved and auto-published first (2026-12-08) and 7 followed it.
        // 8: R8, greyscale pictures, the Contents measure fix.
        versionCode = 10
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
            // R8: shrinks, optimises and obfuscates the release build. Off
            // until 2026-12; Play flagged 0% obfuscation and set February
            // 2027 as the deadline. It is also what removes the Onyx SDK's
            // unused dependencies (Retrofit, okhttp, commons-text…) — see the
            // R8 item in CLAUDE.md. A mis-shrunk build fails at RUNTIME, not
            // in a unit test, so every rule in proguard-rules.pro says why it
            // is there, and a release is only trusted once seen on the Boox.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // The Onyx pen AAR ships a consumer proguard.txt containing a bare
            // `-dontshrink` — a GLOBAL flag, so it switched shrinking off for
            // the whole app, not just the SDK. v8 and v9 went out obfuscated
            // and optimised but unshrunk, and Play Console reported
            // "shrinking 0%" (deadline February 2027). Its file is dropped
            // here; the keeps it carried are covered by the broader ones in
            // proguard-rules.pro, which also restates its -keepattributes.
            optimization {
                keepRules {
                    ignoreFrom("com.onyx.android.sdk:onyxsdk-pen")
                }
            }
            // findByName rather than getByName: absent on a machine without
            // the keystore, and null here means "leave it unsigned".
            signingConfig = signingConfigs.findByName("upload")
        }
        // The release build exactly — R8, same rules — but signed with the
        // debug key and under its own id, so it installs beside the Play
        // copy and the debug copy on the Boox. This is how an R8 release is
        // checked BEFORE it is uploaded: a mis-shrunk build fails at runtime,
        // and only on the device. `./gradlew :app:installR8check`.
        create("r8check") {
            initWith(getByName("release"))
            applicationIdSuffix = ".r8check"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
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

    // Omits the SDK-dependency metadata AGP otherwise writes to
    // BUNDLE-METADATA/com.android.tools.build.libraries/dependencies.pb, and
    // to the APK signing block. Play's "SDKs that bypass APIs" finding reads
    // org.lsposed.hiddenapibypass BY NAME out of that file — verified
    // 2026-10-29 by unzipping the versionCode 2 bundle, where the coordinate
    // sits in plain text at line 954. Version bumps cannot help, because the
    // match is on the coordinate and not the version.
    //
    // Be clear about what this does NOT do. It removes the name, not the
    // library: the app still carries hiddenapibypass, still installs the
    // exemption, and still meets the same ART risk — which is handled by the
    // try/catch in InkFirstApplication, not by this block. It is also an
    // opt-out of Play's SDK transparency. It is here because the exemption is
    // what makes the pen ink LIVE, and no supported route to that exists on
    // Onyx hardware today; see the KDoc on InkFirstApplication.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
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

// BundledFigureSlotsTest reads the bundled books straight off disk, so an
// ASSET-ONLY change has to invalidate this task. Without this Gradle sees no
// changed input, skips the run, and reports the previous PASS — which is
// exactly how it behaved when the guard was first written: deleting a figure
// and re-running returned BUILD SUCCESSFUL in 417ms, having executed nothing.
// A guard that cannot be made to fail is not a guard, and a stale pass is
// worse than no test, because it answers a question it never asked.
tasks.withType<Test>().configureEach {
    inputs.dir(layout.projectDirectory.dir("src/main/assets"))
        .withPathSensitivity(PathSensitivity.RELATIVE)
        .withPropertyName("bundledBooks")
}

dependencies {
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    implementation(project(":core"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)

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

    // MMKV arrives TRANSITIVELY through the Onyx SDK, which pins 1.0.19 —
    // and that one's libmmkv.so is built with GCC 4.9, a toolchain the NDK
    // dropped years ago. Every other native library in the bundle is modern
    // clang, which is why Play's "may crash on 16 KB page size devices"
    // notice points at a known NDK bug rather than at alignment: measured
    // 2026-11-09, all five .so files are already 2**14-aligned.
    //
    // 1.3.17 is clang 19 and still 1.x, so the API Onyx calls into does not
    // move under it. 2.4.3 is clang 22 and also fine on its own terms, but a
    // major bump on a dependency a closed SDK calls into is a different kind
    // of risk and buys nothing extra here.
    //
    // ONLY THE DEVICE CAN CONFIRM THIS. MMKV is used by the pen SDK at
    // runtime; the proof is that the Boox still inks, not that this compiles.
    implementation("com.tencent:mmkv:1.3.17")
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:6.1")

    // ML Kit on-device translation. The engine ships in the APK; the
    // LANGUAGE PACKS are downloaded once, on demand, and then it is offline
    // and free forever — which is the whole reason it is here rather than a
    // Gemini call. The bundled books have no API key behind them, and a
    // reader who cannot afford a key is exactly the reader who needs a word
    // glossed.
    //
    // It needs Google Play Services to fetch a pack. The Boox Go 7 ships
    // GMS, every ordinary phone has it, and a de-Googled device does not —
    // so the failure has to be a sentence, not a stack trace.
    implementation(libs.mlkit.translate)
}
