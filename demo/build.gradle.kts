plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.androidx.baselineprofile)
}

android {
    namespace = "des.c5inco.torph.demo"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        applicationId = "des.c5inco.torph.demo"
        minSdk = 28
        targetSdk = 37
        versionCode = 4
        versionName = providers.gradleProperty("VERSION_NAME").get()
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt")
            )
            signingConfig = signingConfigs.getByName("debug")
        }
        // Release-like, debug-signed, profileable: the target of :benchmark.
        create("benchmark") {
            initWith(getByName("release"))
            matchingFallbacks += listOf("release")
            isDebuggable = false
            // Own package so a benchmark run never replaces or uninstalls the debug install.
            applicationIdSuffix = ".benchmark"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    sourceSets["main"].kotlin.srcDir("src/gallery/kotlin")
    sourceSets["main"].assets.srcDir("licenses")
}

kotlin { jvmToolchain(17) }

androidComponents.onVariants(androidComponents.selector().withBuildType("debug")) { variant ->
    val classpath = variant.compileClasspath + files(androidComponents.sdkComponents.bootClasspath)
    tasks.register("prepareSkillClasspath") {
        val output = layout.buildDirectory.file("skill-classpath.txt")
        inputs.files(classpath)
        outputs.file(output)
        doLast { output.get().asFile.writeText(classpath.asPath) }
    }
}

dependencies {
    implementation(project(":torph-compose"))
    implementation(project(":torph-plugins"))
    implementation(platform(libs.compose.bom))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.compose.foundation)
    implementation("androidx.compose.material:material")
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
}
