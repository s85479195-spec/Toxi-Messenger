// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

import com.google.protobuf.gradle.proto

// The Tox bindings (TokTok/jvm-toxcore-c), built from the pinned submodule in
// third_party/jvm-toxcore-c. The native library comes from
// scripts/native/build-tox4j.sh, which builds it from the same submodule.

plugins {
    alias(libs.plugins.androidLibrary)
    alias(libs.plugins.protobuf)
}

val upstream = rootProject.file("third_party/jvm-toxcore-c/lib/src/main")
val nativeLibs = rootProject.layout.projectDirectory.dir("build/native/jniLibs")

kotlin {
    jvmToolchain(21)
}

android {
    namespace = "im.tox.tox4j"
    compileSdk {
        version = release(libs.versions.sdk.compile.major.get().toInt()) {
            minorApiLevel = libs.versions.sdk.compile.minor.get().toInt()
        }
    }
    defaultConfig {
        minSdk = libs.versions.sdk.min.get().toInt()
        consumerProguardFiles("consumer-rules.pro")
    }
    sourceSets {
        getByName("main") {
            // Upstream keeps the Kotlin JNI wrappers next to the Java JNI classes.
            java.directories += upstream.resolve("java").path
            kotlin.directories += listOf(upstream.resolve("java").path, upstream.resolve("kotlin").path)
            proto { srcDir(upstream.resolve("proto")) }
            jniLibs.directories += nativeLibs.asFile.path
        }
    }
}

protobuf {
    protoc {
        artifact = libs.protobuf.protoc.get().toString()
    }
    generateProtoTasks {
        all().configureEach {
            builtins {
                create("java") {
                    option("lite")
                }
            }
        }
    }
}

val checkNativeLibs = tasks.register("checkNativeLibs") {
    description = "Fails early when scripts/native/build-tox4j.sh has not been run."
    val dir = nativeLibs.asFile
    doLast {
        val abis = listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
        val missing = abis.filterNot { dir.resolve("$it/libtox4j-c.so").isFile }
        if (missing.isNotEmpty()) {
            throw GradleException(
                "libtox4j-c.so missing for $missing in $dir. Run scripts/native/build-tox4j.sh first.",
            )
        }
    }
}

tasks.named("preBuild") { dependsOn(checkNativeLibs) }

dependencies {
    api(libs.protobuf.javalite)
}
