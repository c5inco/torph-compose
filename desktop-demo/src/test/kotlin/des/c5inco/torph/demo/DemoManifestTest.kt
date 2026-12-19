package des.c5inco.torph.demo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DemoManifestTest {
    @Test
    fun committedDemoManifestMatchesKotlinCatalogue() {
        val manifestFile = File("../site/src/data/demos.json")
        assertTrue(
            "Expected ${manifestFile.canonicalPath} to exist; run :desktop-demo:exportDemoManifest",
            manifestFile.isFile,
        )
        assertEquals(
            "site/src/data/demos.json is stale; re-run :desktop-demo:exportDemoManifest",
            buildDemoManifestJson().replace("\r\n", "\n"),
            manifestFile.readText().replace("\r\n", "\n"),
        )
    }
}
