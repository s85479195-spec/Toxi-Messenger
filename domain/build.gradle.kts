plugins {
    alias(libs.plugins.androidLibrary)
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        apiVersion = org.jetbrains.kotlin.gradle.dsl.KotlinVersion.KOTLIN_2_2
        languageVersion = org.jetbrains.kotlin.gradle.dsl.KotlinVersion.KOTLIN_2_2
    }
}

android {
    namespace = "im.toxi.domain"
    compileSdk {
        version = release(libs.versions.sdk.compile.major.get().toInt()) {
            minorApiLevel = libs.versions.sdk.compile.minor.get().toInt()
        }
    }
    defaultConfig {
        minSdk = libs.versions.sdk.min.get().toInt()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    testOptions {
        unitTests {
            // android.util.Log in the code under test.
            isReturnDefaultValues = true
            all {
                // libtox4j-c for the build machine, from `scripts/native/build-tox4j.sh host`.
                // Tests that need it are skipped when it is missing, unless
                // TOXI_REQUIRE_NATIVE_TESTS=1 is set (as in CI).
                it.systemProperty("java.library.path", rootProject.file("build/native/host/lib").path)
                it.environment("TOXI_REQUIRE_NATIVE_TESTS", System.getenv("TOXI_REQUIRE_NATIVE_TESTS") ?: "")
                // Where IsoMediaScrubberTest keeps its cleaned movies for scripts/fixtures/iso-media/check-with-ffprobe.sh.
                it.environment("TOXI_ISO_MEDIA_OUT", System.getenv("TOXI_ISO_MEDIA_OUT") ?: "")
            }
        }
    }
}

dependencies {
    implementation(project(":core"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.javax.inject)
    api(libs.kotlinx.coroutines.core)
    api(project(":tox4j"))

    testImplementation(kotlin("test-junit"))
    androidTestImplementation(kotlin("test-junit"))
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(libs.test.junit.ext)
    androidTestImplementation(libs.kotlinx.coroutines.test) {
        // Conflicts with a lot of things due to having embedded "byte buddy" instead of depending on it.A
        exclude("org.jetbrains.kotlinx", "kotlinx-coroutines-debug")
    }

    modules {
        module("com.google.guava:listenablefuture") {
            replacedBy("com.google.guava:guava", "listenablefuture is part of guava")
        }
    }
}
