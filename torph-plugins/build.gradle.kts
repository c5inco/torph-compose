plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.compose.compiler)
    `maven-publish`
}

group = property("GROUP") as String
version = property("VERSION_NAME") as String

android {
    namespace = "des.c5inco.torph.plugins"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
        // As in :torph-compose: compiled against 37.1, but apps need only 37.
        aarMetadata { minCompileSdk = 37 }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    publishing { singleVariant("release") { withSourcesJar() } }
}

kotlin {
    jvmToolchain(17)
    explicitApi()
}

dependencies {
    api(project(":torph-compose"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.animation)
    implementation(libs.compose.ui)

    testImplementation(libs.kotlin.test)
    testImplementation(libs.junit)
}

afterEvaluate {
    publishing {
        publications {
            create<MavenPublication>("release") {
                from(components["release"])
                artifactId = "torph-plugins"
                pom {
                    name.set("Torph plugins for Jetpack Compose")
                    description.set("Plugins for Torph for Jetpack Compose: typewriter, wave, squash, inflate and more, as in lochie/torph.")
                }
            }
        }
    }
}
