import groovy.json.JsonSlurper
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.attributes.Category

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.kotlinKsp)
    alias(libs.plugins.composeCompiler)
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        apiVersion = org.jetbrains.kotlin.gradle.dsl.KotlinVersion.KOTLIN_2_2
        languageVersion = org.jetbrains.kotlin.gradle.dsl.KotlinVersion.KOTLIN_2_2
    }
}

android {
    namespace = "im.toxi.app"
    compileSdk {
        version = release(libs.versions.sdk.compile.major.get().toInt()) {
            minorApiLevel = libs.versions.sdk.compile.minor.get().toInt()
        }
    }
    defaultConfig {
        applicationId = "im.toxi.app"
        minSdk = libs.versions.sdk.min.get().toInt()
        targetSdk = libs.versions.sdk.target.get().toInt()
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Where the source of this build is published, shown on the licences screen. Empty until a
        // distributor sets it (-Ptoxi.sourceUrl=https://...): the project has no public address yet.
        val sourceUrl = providers.gradleProperty("toxi.sourceUrl").getOrElse("")
        require(sourceUrl.isEmpty() || sourceUrl.startsWith("https://")) { "toxi.sourceUrl must be an https URL" }
        require('"' !in sourceUrl && '\\' !in sourceUrl) { "toxi.sourceUrl must not contain quotes or backslashes" }
        buildConfigField("String", "SOURCE_URL", "\"$sourceUrl\"")
    }
    buildTypes {
        getByName("debug") {
            applicationIdSuffix = ".debug"
        }
        getByName("release") {
            isMinifyEnabled = true
            proguardFiles("proguard-rules.pro", getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    signingConfigs {
        getByName("debug") {
            keyAlias = "androiddebugkey"
            keyPassword = "android"
            storeFile = file("debug.keystore")
            storePassword = "android"
        }
    }
    buildFeatures {
        // The remote-control interface of OpenVPN for Android (src/main/aidl).
        aidl = true
        buildConfig = true
        compose = true
        viewBinding = true
    }
    packaging {
        // Keep the native libraries compressed. With minSdk >= 23, AGP would otherwise store them
        // uncompressed so they can be mapped straight from the APK; that only pays off with per-ABI
        // APKs. Toxi ships one APK with four ABIs, where it grew the APK from 8.9 to 15.2 MB.
        jniLibs.useLegacyPackaging = true
    }
    lint {
        disable += setOf("GoogleAppIndexingWarning", "MissingTranslation")
    }
    testOptions {
        unitTests {
            // Robolectric tests read the merged manifest and resources.
            isIncludeAndroidResources = true
            all {
                // All Robolectric tests of the app share one JVM with an Android environment per API level they
                // use; Gradle's default of 512 MB ran out (ComponentsTest, BUILD_LOG §32).
                it.maxHeapSize = "1g"
                val screenshots = layout.buildDirectory.dir("outputs/screenshots").get().asFile
                it.systemProperty("toxi.screenshotDir", screenshots.path)
                // libtox4j-c for the build machine (scripts/native/build-tox4j.sh host): screens that start
                // or probe Tox, like the proxy check in the settings, load it.
                it.systemProperty("java.library.path", rootProject.file("build/native/host/lib").path)
                // The exported Room schemas: the migration test builds the old database from them.
                val schemas = rootProject.file("core/schemas")
                it.systemProperty("toxi.roomSchemaDir", schemas.path)
                it.inputs.dir(schemas).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("roomSchemas")
            }
        }
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":domain"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.activity)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.fragment)

    implementation(libs.google.android.material)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.runtime.livedata)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.paging.compose)

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.androidx.navigation.fragment)
    implementation(libs.androidx.navigation.ui)

    implementation(libs.androidx.preference)

    implementation(libs.androidx.lifecycle.livedata.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)

    implementation(libs.google.dagger.core)
    ksp(libs.google.dagger.compiler)

    implementation(libs.nayuki.qrcodegen)

    // Wake-up via UnifiedPush (opt-in). See libs.versions.toml for why Tink is swapped.
    implementation(libs.unifiedpush.connector) {
        exclude(group = "com.google.crypto.tink", module = "tink")
    }
    implementation(libs.tink.android)

    implementation(libs.square.picasso)

    debugImplementation(libs.square.leakcanary)
    // Registers the empty activity that Compose UI tests host their content in.
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    testImplementation(kotlin("test-junit"))
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.test.core)
    testImplementation(libs.test.junit.ext)

    androidTestImplementation(kotlin("test-junit"))
    androidTestImplementation(libs.test.rules)
    androidTestImplementation(libs.test.runner)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.test.core)
    androidTestImplementation(libs.test.junit.ext)
    kspAndroidTest(libs.google.dagger.compiler)

    modules {
        module("com.google.guava:listenablefuture") {
            replacedBy("com.google.guava:guava", "listenablefuture is part of guava")
        }
    }
}

// --- Open-source licences ---------------------------------------------------------------------------------
//
// src/main/assets/licenses/components.json is the one list of third-party components in the APK. From it:
// - the licences screen reads names, versions, licences and copyright lines;
// - <variant>LicenseTexts copies the licence texts it names (LICENSES/, third_party/) into the APK's
//   assets, so the app shows the same files the repository holds;
// - generateNotice writes NOTICE.md, checkNotice (part of check) fails when that file is out of date;
// - checkLicenseInventory (part of check) fails when the release runtime classpath and the list differ.

val licenseInventory = layout.projectDirectory.file("src/main/assets/licenses/components.json")
val repoRoot = rootProject.layout.projectDirectory

@Suppress("UNCHECKED_CAST")
fun readComponents(file: File): List<Map<String, Any?>> =
    (JsonSlurper().parse(file) as Map<String, Any?>)["components"] as List<Map<String, Any?>>

@Suppress("UNCHECKED_CAST")
fun Map<String, Any?>.strings(key: String): List<String> = (this[key] as List<String>?).orEmpty()

/** Copies the licence texts named in the inventory to `licenses/<path in the repository>` of the assets. */
abstract class LicenseTextsTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val texts: ConfigurableFileCollection

    @get:Internal
    abstract val root: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copy() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        val base = root.get().asFile
        for (text in texts.files) {
            val target = out.resolve("licenses").resolve(text.relativeTo(base).path)
            target.parentFile.mkdirs()
            text.copyTo(target)
        }
    }
}

val licenseTextFiles = providers.provider {
    readComponents(licenseInventory.asFile).flatMap { it.strings("texts") }.distinct().map { repoRoot.file(it).asFile }
}

androidComponents {
    onVariants { variant ->
        val copy = tasks.register<LicenseTextsTask>("${variant.name}LicenseTexts") {
            texts.from(licenseTextFiles)
            root.set(repoRoot)
        }
        variant.sources.assets?.addGeneratedSourceDirectory(copy, LicenseTextsTask::outputDir)
    }
}

/** What the release APK is built from, as "group:name:version". Platforms (BOMs) carry no code. */
fun runtimeModules(root: ResolvedComponentResult): Set<String> {
    val seen = mutableSetOf<ResolvedComponentResult>()
    val queue = ArrayDeque(listOf(root))
    val modules = sortedSetOf<String>()
    while (queue.isNotEmpty()) {
        val component = queue.removeFirst()
        if (!seen.add(component)) continue
        val id = component.id
        val isPlatform = component.variants.isNotEmpty() && component.variants.all { variant ->
            variant.attributes.keySet().any { key ->
                key.name == Category.CATEGORY_ATTRIBUTE.name &&
                    variant.attributes.getAttribute(key).toString().endsWith("platform")
            }
        }
        if (id is ModuleComponentIdentifier && !isPlatform) modules += "${id.group}:${id.module}:${id.version}"
        component.dependencies
            .filterIsInstance<org.gradle.api.artifacts.result.ResolvedDependencyResult>()
            .filterNot { it.isConstraint }
            .forEach { queue += it.selected }
    }
    return modules
}

val checkLicenseInventory = tasks.register("checkLicenseInventory") {
    group = "verification"
    description = "Fails when the release runtime classpath and assets/licenses/components.json differ."
    val inventory = licenseInventory.asFile
    val root = repoRoot.asFile
    val resolved = providers.provider {
        configurations.getByName("releaseRuntimeClasspath").incoming.resolutionResult.rootComponent
    }.flatMap { it }
    inputs.file(inventory)
    inputs.file(root.resolve("scripts/native/versions.env"))
    inputs.property("modules", resolved.map { runtimeModules(it).joinToString("\n") })
    val marker = layout.buildDirectory.file("licenses/inventory.checked")
    outputs.file(marker)
    doLast {
        val components = readComponents(inventory)
        val problems = mutableListOf<String>()

        val listed = components.flatMap { it.strings("artifacts") }
        listed.groupingBy { it }.eachCount().filterValues { it > 1 }.keys.forEach { problems += "listed twice: $it" }
        val onClasspath = runtimeModules(resolved.get())
        (onClasspath - listed.toSet()).forEach { problems += "on the release classpath but not in the inventory: $it" }
        (listed.toSet() - onClasspath).forEach { problems += "in the inventory but not on the release classpath: $it" }

        val ids = mutableSetOf<String>()
        for (component in components) {
            val id = component["id"] as String
            if (!ids.add(id)) problems += "id used twice: $id"
            for (key in listOf("name", "version", "license", "url", "part")) {
                if ((component[key] as String?).isNullOrBlank()) problems += "$id: no $key"
            }
            if (component.strings("copyright").isEmpty()) problems += "$id: no copyright line"
            if (component.strings("texts").isEmpty()) problems += "$id: no licence text"
            component.strings("texts").filterNot {
                root.resolve(it).isFile
            }.forEach { problems += "$id: $it is missing" }
            // An artifact's version is the component's version.
            val version = component["version"] as String
            component.strings("artifacts").filterNot { it.endsWith(":$version") }.forEach {
                problems += "$id: $it is not version $version"
            }
            // A pinned native source: the pin has to name the version.
            @Suppress("UNCHECKED_CAST")
            val pin = component["pin"] as Map<String, String>?
            if (pin != null) {
                val key = pin.getValue("key")
                val value = root.resolve(pin.getValue("file")).readLines()
                    .firstOrNull { it.startsWith("$key=") }?.substringAfter('=')
                if (value == null || !value.contains(version.substringAfterLast(' '))) {
                    problems += "$id: version $version, but ${pin["file"]} has $key=$value"
                }
            }
        }
        if (problems.isNotEmpty()) {
            throw GradleException(
                "Update ${inventory.relativeTo(root)} (and run :app:generateNotice):\n" + problems.joinToString("\n"),
            )
        }
        marker.get().asFile.apply { parentFile.mkdirs() }.writeText("ok\n")
    }
}

/** NOTICE.md as it follows from the inventory. */
fun renderNotice(inventory: File): String {
    @Suppress("UNCHECKED_CAST")
    val document = JsonSlurper().parse(inventory) as Map<String, Any?>
    val components = readComponents(inventory)

    @Suppress("UNCHECKED_CAST")
    val reserved = document["reserved"] as List<Map<String, String>>?

    fun cell(text: String) = text.replace("|", "\\|")
    fun table(part: String, withArtifacts: Boolean) = buildString {
        append("| Component | Version | Licence | Copyright | Source | Licence text |\n")
        append("|---|---|---|---|---|---|\n")
        for (component in components.filter { it["part"] == part }) {
            val texts = component.strings("texts").joinToString("<br>") { "[${it.substringAfterLast('/')}]($it)" }
            val copyright = component.strings("copyright").joinToString("<br>") { "Copyright ${cell(it)}" }
            val note = (component["note"] as String?)?.let { "<br>${cell(it)}" }.orEmpty()
            val artifacts = if (withArtifacts) {
                "<br>" + component.strings("artifacts").joinToString("<br>") { "`${it.substringBeforeLast(':')}`" }
            } else {
                ""
            }
            append("| ${cell(component["name"] as String)}$artifacts$note | ${cell(component["version"] as String)} ")
            append("| ${component["license"]} | $copyright | ${component["url"]} | $texts |\n")
        }
    }
    return buildString {
        append(
            """
            <!--
            SPDX-FileCopyrightText: 2026 Toxi contributors
            SPDX-License-Identifier: GPL-3.0-only
            -->

            # Third-party notices

            <!-- Generated from app/src/main/assets/licenses/components.json by `./gradlew :app:generateNotice`.
                 Do not edit by hand: `./gradlew check` fails when this file and the list differ. -->

            Toxi is licensed under the GNU General Public License, version 3 only ([LICENSE](LICENSE)). It is a
            modified version of [aTox](https://github.com/evilcorpltd/aTox); see [README.md](README.md).

            The components below are distributed as part of the Toxi APK. The same list, with the same licence
            texts, is shown in the app under Settings, About, Open-source licences. Versions are the ones the
            build resolves (`gradle/libs.versions.toml`, `scripts/native/versions.env`); tools that only run at
            build or test time are not listed.

            ## Native code (linked into `libtox4j-c.so`)

            """.trimIndent(),
        )
        append('\n').append(table("native", withArtifacts = false))
        append("\n## Fonts and icons\n\n").append(table("asset", withArtifacts = false))
        append("\n## Java and Kotlin libraries\n\n")
        append("The names in `code` are the Maven artifacts of the release runtime classpath.\n\n")
        append(table("library", withArtifacts = true))
        if (!reserved.isNullOrEmpty()) {
            append("\n## Not merged yet\n\n")
            for (entry in reserved) {
                append("<!-- RESERVED ${entry["id"]}: merge the entry for ${entry["artifact"]} here -->\n")
                append("- `${entry["artifact"]}`: ${entry["note"]}\n")
            }
        }
        append(
            """

            ## Not third-party, but not settled either

            The brand and mascot art (launcher icons, logos, mascot pictures) was supplied by the product owner
            as generated concept art without a stated author or licence
            ([branding/asset-pack/PROVENANCE.md](branding/asset-pack/PROVENANCE.md)). It is marked
            `LicenseRef-Toxi-brand-art-unclarified` in [REUSE.toml](REUSE.toml) until that is settled.
            """.trimIndent(),
        )
        append('\n')
    }
}

val noticeFile = repoRoot.file("NOTICE.md").asFile

val generateNotice = tasks.register("generateNotice") {
    group = "documentation"
    description = "Writes NOTICE.md from assets/licenses/components.json."
    val inventory = licenseInventory.asFile
    val notice = noticeFile
    inputs.file(inventory)
    outputs.file(notice)
    doLast { notice.writeText(renderNotice(inventory)) }
}

val checkNotice = tasks.register("checkNotice") {
    group = "verification"
    description = "Fails when NOTICE.md is not what generateNotice would write."
    val inventory = licenseInventory.asFile
    val notice = noticeFile
    mustRunAfter(generateNotice)
    inputs.file(inventory)
    inputs.file(notice)
    val marker = layout.buildDirectory.file("licenses/notice.checked")
    outputs.file(marker)
    doLast {
        if (notice.readText() != renderNotice(inventory)) {
            throw GradleException("NOTICE.md is out of date: run ./gradlew :app:generateNotice")
        }
        marker.get().asFile.apply { parentFile.mkdirs() }.writeText("ok\n")
    }
}

tasks.named("check") { dependsOn(checkLicenseInventory, checkNotice) }
