plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    `maven-publish`
}

group = property("GROUP") as String
version = property("VERSION_NAME") as String

@OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
kotlin {
    jvmToolchain(17)
    explicitApi()

    @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
    abiValidation()

    android {
        namespace = "des.c5inco.torph.plugins"
        compileSdk { version = release(37) { minorApiLevel = 1 } }
        minSdk = libs.versions.minSdk.get().toInt()
        // As in :torph-compose: compiled against 37.1, but apps need only 37.
        aarMetadata.minCompileSdk = 37

        withHostTestBuilder {}
    }

    jvm("desktop")
    val web = findProject(":web-demo") != null
    if (web) wasmJs { browser() }
    applyDefaultHierarchyTemplate()

    sourceSets {
        val jvmSharedMain = create("jvmSharedMain") { dependsOn(commonMain.get()) }
        val skiaMain = create("skiaMain") { dependsOn(commonMain.get()) }
        named("androidMain") { dependsOn(jvmSharedMain) }
        named("desktopMain") {
            dependsOn(jvmSharedMain)
            dependsOn(skiaMain)
        }
        if (web) wasmJsMain.get().dependsOn(skiaMain)
        commonMain.dependencies {
            // Every Compose type in this module's API (TextUnit, TransformOrigin, Easing) comes through it.
            api(project(":torph-compose"))
        }
        val jvmSharedTest = create("jvmSharedTest") { dependsOn(commonTest.get()) }
        named("desktopTest") { dependsOn(jvmSharedTest) }
        named("androidHostTest") { dependsOn(jvmSharedTest) }
        jvmSharedTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.junit)
        }
    }
}

// Keep `:torph-plugins:assembleRelease` working for CI scripts, as :torph-compose does.
tasks.register("assembleRelease") {
    group = "build"
    description = "Assembles the Android library artifact."
    dependsOn("assembleAndroidMain")
}

publishing {
    publications.withType<MavenPublication>().configureEach {
        pom {
            name.set("Torph plugins for Compose")
            description.set("Plugins for Torph for Compose: typewriter, wave, squash, inflate and more, as in lochie/torph.")
        }
    }
}
