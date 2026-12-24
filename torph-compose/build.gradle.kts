plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.androidx.baselineprofile)
    `maven-publish`
}

group = property("GROUP") as String
version = property("VERSION_NAME") as String

val desktopCurrentOsArtifact: String by rootProject.extra

val apiVersions = androidComponents.sdkComponents.bootClasspath.map { files ->
    files.first { it.asFile.name == "android.jar" }.asFile.parentFile.resolve("data/api-versions.xml")
}
tasks.withType<Test>().configureEach {
    inputs.file(apiVersions)
    systemProperty("apiVersions", apiVersions.get().absolutePath)
}

kotlin {
    jvmToolchain(17)
    explicitApi()

    @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
    abiValidation()

    compilerOptions { optIn.add("des.c5inco.torph.compose.InternalTorphApi") }

    android {
        namespace = "des.c5inco.torph.compose"
        compileSdk { version = release(37) { minorApiLevel = 1 } }
        minSdk = libs.versions.minSdk.get().toInt()
        // Compiled against 37.1 like the apps that use it, but no 37.1 API is used, so apps need only 37
        // (the floor Compose 1.12 sets). Left alone, AGP would require the minor version too.
        aarMetadata.minCompileSdk = 37
        optimization {
            consumerKeepRules.publish = true
            consumerKeepRules.files.add(project.file("consumer-rules.pro"))
        }

        withHostTestBuilder {}
        withDeviceTestBuilder {
            sourceSetTreeName = "test"
        }.configure {
            instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        }
    }

    jvm("desktop")

    sourceSets {
        commonMain.dependencies {
            api(project(":torph-core"))
            api(libs.jetbrains.compose.animation)
            api(libs.jetbrains.compose.ui)
            api(libs.jetbrains.compose.ui.text)
            implementation(libs.jetbrains.compose.foundation)
            implementation(libs.kotlinx.coroutines.core)
        }
        named("desktopMain") {
            dependencies {
                implementation(libs.icu4j)
            }
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.junit)
            // The catalogue's timing tests drive this module's pipeline, so they live here too.
            implementation(project(":torph-plugins"))
        }
        named("desktopTest") {
            dependencies {
                implementation(desktopCurrentOsArtifact)
                implementation(libs.jetbrains.compose.ui.test.junit4)
            }
        }
        named("androidDeviceTest") {
            dependencies {
                // The catalogue's engine tests read this module's internals, so they live here.
                implementation(project(":torph-plugins"))
                implementation(project.dependencies.platform(libs.compose.bom))
                implementation(libs.androidx.junit)
                // Pin androidx.test above what ui-test-junit4 pulls in (espresso 3.5.0 / runner 1.5.0),
                // which crashes on Android 17 (InputManager.getInstance was removed).
                implementation(libs.androidx.espresso.core)
                implementation(libs.androidx.test.runner)
                implementation(libs.androidx.test.core)
                implementation(libs.androidx.test.monitor)
                implementation(libs.compose.ui.test.junit4)
                implementation(libs.compose.ui.test.manifest)
            }
        }
    }
}

baselineProfile {
    filter {
        include("des.c5inco.torph.compose.**")
        include("des.c5inco.torph.core.**")
        include("des.c5inco.torph.plugins.BuiltInKt")
        include("des.c5inco.torph.plugins.OdometerTrend")
    }
}

dependencies {
    baselineProfile(project(":benchmark"))
}

// Keep `:torph-compose:assembleRelease` and `:torph-compose:connectedDebugAndroidTest` working for
// Android callers, README examples, and CI scripts.
tasks.register("assembleRelease") {
    group = "build"
    description = "Assembles the Android library artifact."
    dependsOn("assembleAndroidMain")
}

tasks.register("connectedDebugAndroidTest") {
    group = "verification"
    description = "Runs Android instrumentation tests on connected devices."
    dependsOn("connectedAndroidDeviceTest")
}

tasks.named<Test>("desktopTest") {
    systemProperty("java.awt.headless", "true")
}

publishing {
    publications.withType<MavenPublication>().configureEach {
        pom {
            name.set("Torph for Compose")
            description.set("Morphing text for Jetpack Compose and Compose Multiplatform. An unofficial port of lochie/torph.")
        }
    }
}
