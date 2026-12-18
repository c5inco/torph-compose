plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.kotlin.multiplatform.library) apply false
    alias(libs.plugins.android.test) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.androidx.baselineprofile) apply false
}

val hostOs = System.getProperty("os.name").lowercase()
val hostArch = System.getProperty("os.arch").lowercase()
val desktopCurrentOsArtifact by extra(buildString {
    append("org.jetbrains.compose.desktop:desktop-jvm-")
    append(
        when {
            hostOs.contains("mac") || hostOs.contains("darwin") -> "macos"
            hostOs.contains("win") -> "windows"
            else -> "linux"
        },
    )
    append("-")
    append(if (hostArch == "aarch64" || hostArch == "arm64") "arm64" else "x64")
    append(":${libs.versions.composeMultiplatform.get()}")
})

// Only the libraries are published.
val libraryProjects = listOf(":torph-core", ":torph-compose", ":torph-plugins")

val torphGroup = property("GROUP") as String
val torphVersion = property("VERSION_NAME") as String
val mavenRepoUrl = providers.gradleProperty("torphMavenDir").orNull
    ?.let { file(it).toURI() }
    ?: layout.buildDirectory.dir("maven-repo").get().asFile.toURI()

// POM metadata and static Maven staging repository shared by the libraries.
libraryProjects.forEach { path ->
    project(path) {
        plugins.withId("maven-publish") {
            if (rootProject.findProject(":web-demo") != null) {
                tasks.withType<org.gradle.api.publish.maven.tasks.AbstractPublishToMaven>().configureEach {
                    doFirst { error("Disable experimentalWasm before publishing Torph.") }
                }
            }
            configure<PublishingExtension> {
                repositories {
                    maven {
                        name = "pagesMaven"
                        url = mavenRepoUrl
                    }
                }
                publications.withType<MavenPublication>().configureEach {
                    pom {
                        url.set("https://github.com/c5inco/torph-compose")
                        licenses {
                            license {
                                name.set("MIT License")
                                url.set("https://opensource.org/licenses/MIT")
                            }
                        }
                        developers {
                            developer {
                                id.set("c5inco")
                                name.set("Chris Sinco")
                            }
                        }
                        scm {
                            url.set("https://github.com/c5inco/torph-compose")
                            connection.set("scm:git:https://github.com/c5inco/torph-compose.git")
                            developerConnection.set("scm:git:ssh://git@github.com/c5inco/torph-compose.git")
                        }
                    }
                }
            }
        }
    }
}

tasks.register("publishLocal") {
    group = "torph"
    description = "Builds the libraries and installs them into ~/.m2/repository (mavenLocal)."
    dependsOn(libraryProjects.map { "$it:publishToMavenLocal" })
}

tasks.register("publishMavenRepo") {
    group = "torph"
    description = "Publishes the libraries into a Maven directory (default: build/maven-repo, or -PtorphMavenDir=...)."
    dependsOn(libraryProjects.map { "$it:publishAllPublicationsToPagesMavenRepository" })
}

tasks.register("torphCoordinates") {
    group = "torph"
    description = "Prints the Maven coordinates this checkout publishes."
    val summary = """

        Torph for Compose (Android + Desktop) $torphVersion

          implementation("$torphGroup:torph-compose:$torphVersion")   // Compose UI + core; Gradle picks -android or -desktop
          implementation("$torphGroup:torph-plugins:$torphVersion")   // plugin catalogue
          implementation("$torphGroup:torph-core:$torphVersion")      // core only, pure Kotlin/JVM

        ./gradlew publishLocal installs them all into ~/.m2/repository. Add mavenLocal() to
        the repositories in your settings.gradle.kts to resolve them from there.

    """.trimIndent()
    doLast { println(summary) }
}
