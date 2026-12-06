plugins {
    alias(libs.plugins.androidLibrary) apply false
    alias(libs.plugins.androidApplication) apply false
}

// build/native holds the libraries from scripts/native/build-tox4j.sh. Gradle does not
// produce them and they take a long time to rebuild, so `clean` keeps them.
tasks.register<Delete>("clean") {
    delete(provider { file("build").listFiles { f -> f.name != "native" }.orEmpty().toList() })
}
