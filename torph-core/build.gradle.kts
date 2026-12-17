plugins {
    alias(libs.plugins.kotlin.multiplatform)
    `maven-publish`
}

group = property("GROUP") as String
version = property("VERSION_NAME") as String

@OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
kotlin {
    jvmToolchain(17)
    jvm()
    if (findProject(":web-demo") != null) wasmJs { nodejs() }
    explicitApi()

    @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
    abiValidation()

    sourceSets.commonTest.dependencies { implementation(libs.kotlin.test) }
    sourceSets.jvmTest.dependencies { implementation(libs.junit) }
}

tasks.register("test") { dependsOn("jvmTest") }

publishing {
    publications.withType<MavenPublication>().configureEach {
        // Existing Java and POM-only consumers must keep resolving the JVM jar.
        when (name) {
            "kotlinMultiplatform" -> artifactId = "torph-core-kmp"
            "jvm" -> artifactId = "torph-core"
        }
        pom {
            name.set("Torph for Compose: core")
            description.set("Text segmentation, place-value number matching and diffing behind Torph for Compose. An unofficial port of lochie/torph.")
        }
    }
}
