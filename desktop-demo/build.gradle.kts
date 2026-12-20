plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.compiler)
    application
}

kotlin {
    jvmToolchain(17)
    sourceSets.main { kotlin.srcDir("../demo/src/gallery/kotlin") }
}

sourceSets.main {
    resources.srcDir("../demo/src/main/res/font")
    resources.srcDir("../demo/licenses")
}
application { mainClass.set("des.c5inco.torph.demo.MainKt") }

val desktopCurrentOsArtifact: String by rootProject.extra
dependencies {
    implementation(project(":torph-plugins"))
    implementation(desktopCurrentOsArtifact)
    testImplementation(libs.jetbrains.compose.ui.test.junit4)
    testImplementation(libs.junit)
}

tasks.test { systemProperty("java.awt.headless", "true") }

// Give the eval grader the same Desktop API and compiler without adding generated
// answers to any source set or putting the compiler on the demo's classpath.
tasks.register<Sync>("prepareSkillCompiler") {
    val version = libs.versions.kotlin.get()
    fun compilerArtifact(name: String) = configurations.detachedConfiguration(
        dependencies.create("org.jetbrains.kotlin:$name:$version"),
    )
    into(layout.buildDirectory.dir("skill-compiler"))
    from(compilerArtifact("kotlin-compiler-embeddable")) { into("compiler") }
    from(compilerArtifact("kotlin-compose-compiler-plugin-embeddable").apply { isTransitive = false }) {
        into("plugin")
    }
    from(configurations.compileClasspath) { into("library") }
}
