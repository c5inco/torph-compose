plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.compose.compiler)
    id("org.jetbrains.compose") version libs.versions.composeMultiplatform.get()
}

@OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
kotlin {
    wasmJs {
        browser {
            commonWebpackConfig { outputFileName = "gallery.js" }
            testTask { useKarma { useChromeHeadless() } }
        }
        binaries.executable()
    }
    sourceSets.wasmJsTest.dependencies { implementation(libs.kotlin.test) }
    sourceSets.commonMain {
        kotlin.srcDir("../demo/src/gallery/kotlin")
        kotlin.include("**/DemoType.kt", "**/PluginDemo.kt", "**/PreviewStyle.kt", "**/ComposerSettings.kt")
        dependencies {
            implementation(project(":torph-plugins"))
            implementation(libs.jetbrains.compose.foundation)
        }
    }
    sourceSets.wasmJsMain {
        resources.srcDir("../demo/src/main/res/font")
        resources.srcDir("../demo/licenses")
        dependencies {
            implementation(libs.kotlinx.coroutines.core)
            implementation("org.jetbrains.kotlinx:kotlinx-browser:0.5.0")
        }
    }
}

// Work around Safari / WebKit 27.2 (CMP-10986, SKIKO-1230, WebKit #79391):
// JavaScriptCore corrupts float arguments in bare JS-to-Wasm tail-call forwarders once JIT-compiled.
// Matches JetBrains/skiko#1371 by wrapping Skiko's generated forwarders in try/finally before webpack.
// Remove once Skiko ships the fix and iOS/macOS 27.2 traffic no longer needs the workaround.
tasks.withType<Copy>().matching { it.name == "processSkikoRuntimeForKWasm" }.configureEach {
    inputs.property("safari27TailCallWorkaround", "try-finally-v1")
    doLast {
        val skikoFile = destinationDir.resolve("skiko.mjs")
        if (!skikoFile.isFile) {
            throw GradleException("Expected Skiko runtime glue at ${skikoFile.absolutePath}")
        }
        val forwarder = Regex(
            """^export let ([A-Za-z0-9_${'$'}]+) = \(\.\.\.a\) => \(\1 = loadedWasm\._\["\1"\]\)\(\.\.\.a\)${'$'}"""
        )
        var patchedCount = 0
        var alreadyPatchedCount = 0
        val patchedLines = skikoFile.readLines().map { line ->
            val match = forwarder.matchEntire(line)
            if (match != null) {
                patchedCount++
                val name = match.groupValues[1]
                """export let $name = (...a) => { try { return loadedWasm._["$name"](...a) } finally {} }"""
            } else {
                if (line.contains("try { return loadedWasm._[")) alreadyPatchedCount++
                line
            }
        }
        if (patchedCount == 0 && alreadyPatchedCount == 0) {
            throw GradleException(
                "No Skiko tail-call forwarders matched in ${skikoFile.name}. " +
                    "Verify whether Skiko was upgraded past CMP-10986 / SKIKO-1230 and remove or update this workaround."
            )
        }
        val unpatched = patchedLines.filter {
            it.contains("loadedWasm._[") && !it.contains("try { return loadedWasm._[")
        }
        if (unpatched.isNotEmpty()) {
            throw GradleException(
                "Found ${unpatched.size} unpatched loadedWasm forwarder(s) in ${skikoFile.name}, " +
                    "e.g.: ${unpatched.first()}"
            )
        }
        if (patchedCount > 0) {
            skikoFile.writeText(patchedLines.joinToString("\n", postfix = "\n"))
        }
    }
}

tasks.matching {
    it.name == "wasmJsProductionExecutableCompileSync" ||
        it.name == "wasmJsDevelopmentExecutableCompileSync"
}.configureEach {
    inputs.property("directSkikoWasmImports", "v1")
    doLast {
        val entryFiles = outputs.files.files
            .map { it.resolve("torph-compose-web-demo.mjs") }
            .filter { it.isFile }
        if (entryFiles.isEmpty()) {
            throw GradleException("Expected torph-compose-web-demo.mjs in outputs of $name")
        }
        val needle =
            "wasmInstance = (await WebAssembly.instantiateStreaming(fetch(new URL('./torph-compose-web-demo.wasm',import.meta.url).href), importObject, wasmOptions)).instance;"
        val replacement =
            "const [__wasmModule, __skikoModule] = await Promise.all([WebAssembly.compileStreaming(fetch(new URL('./torph-compose-web-demo.wasm',import.meta.url).href), wasmOptions), importObject['./skiko.mjs'].awaitSkiko]);\n" +
                "    wasmInstance = await WebAssembly.instantiate(__wasmModule, { ...importObject, './skiko.mjs': __skikoModule.wasmExports });"
        for (file in entryFiles) {
            val original = file.readText()
            if (original.contains(replacement)) continue
            if (!original.contains(needle)) {
                throw GradleException(
                    "Expected WebAssembly.instantiateStreaming call not found in ${file.absolutePath}. " +
                        "Verify whether Kotlin/Wasm entry glue changed and update directSkikoWasmImports."
                )
            }
            file.writeText(original.replace(needle, replacement))
        }
    }
}

tasks.matching { it.name == "wasmJsBrowserProductionWebpack" }.configureEach {
    val productionBundle = layout.buildDirectory.file("kotlin-webpack/wasmJs/productionExecutable/gallery.js")
    doLast {
        val bundle = productionBundle.get().asFile
        if (!bundle.isFile) {
            throw GradleException("Expected production bundle at ${bundle.absolutePath}")
        }
        val js = bundle.readText()
        if (!js.contains("compileStreaming") || !js.contains(".wasmExports")) {
            throw GradleException(
                "Expected direct Skiko Wasm-to-Wasm instantiation in ${bundle.name}. " +
                    "Verify wasmJsProductionExecutableCompileSync patch ran."
            )
        }
        val guarded = Regex("""try\{return [A-Za-z0-9_${'$'}]+\._\.[A-Za-z0-9_${'$'}]+\(\.\.\.[A-Za-z0-9_${'$'}]+\)\}finally\{\}""")
            .findAll(js)
            .count()
        if (guarded < 500) {
            throw GradleException(
                "Expected Safari 27.2 try/finally Skiko wrappers in ${bundle.name} (found $guarded). " +
                    "Verify processSkikoRuntimeForKWasm ran and webpack/Terser preserved empty finally blocks."
            )
        }
    }
}

tasks.register<Sync>("workerAssets") {
    dependsOn("wasmJsBrowserDistribution")
    from(layout.buildDirectory.dir("dist/wasmJs/productionExecutable")) {
        include("index.html", "samples.css", "samples.js", "gallery.js", "*.wasm",
            "geist.ttf", "geist_mono.ttf", "bitcount_single.ttf", "OFL-*.txt")
    }
    from(rootProject.files("LICENSE", "NOTICE"))
    into(layout.buildDirectory.dir("worker"))
}
