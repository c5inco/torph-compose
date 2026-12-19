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

tasks.register<JavaExec>("exportDemoManifest") {
    group = "documentation"
    description = "Exports the shared Kotlin demo catalogue to site/src/data/demos.json."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("des.c5inco.torph.demo.ExportDemoManifestKt")
    args(rootProject.file("site/src/data/demos.json").absolutePath)
    systemProperty("java.awt.headless", "true")
}

