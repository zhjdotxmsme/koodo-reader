package com.koodoreader.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins [AssetPaths] — the pure part of [LocalAssetServer].
 *
 * Regression context (P3): the native PDF reader never had a working engine URL.
 * `assets/pdfengine/index.html` was requested from a server rooted at
 * `assets/webapp`, so every request 404'd; nothing in the build could see it
 * because both paths look plausible in isolation.
 */
class AssetPathsTest {

    @Test
    fun `root request maps to the index file`() {
        assertEquals("index.html", AssetPaths.normalize("/"))
        assertEquals("index.html", AssetPaths.normalize(""))
        assertEquals("index.html", AssetPaths.normalize("///"))
    }

    @Test
    fun `query string and traversal segments are dropped`() {
        assertEquals("index.html", AssetPaths.normalize("/index.html?v=2"))
        assertEquals("assets/main.js", AssetPaths.normalize("/assets/main.js"))
        assertEquals("secret", AssetPaths.normalize("/../../secret"))
        assertEquals("a/b.js", AssetPaths.normalize("a\\b.js"))
    }

    @Test
    fun `default roots cover the react island and the pdf engine`() {
        assertEquals(listOf("webapp", "pdfengine", "foliate"), AssetPaths.DEFAULT_ROOTS)
    }

    @Test
    fun `candidates are tried in order across every root`() {
        val roots = listOf("webapp", "pdfengine")
        assertEquals(
            listOf("webapp/index.html", "pdfengine/index.html"),
            AssetPaths.candidates("index.html", roots),
        )
        // A request that already names a root (`/pdfengine/index.html`) must
        // resolve to that root's file, not `$root/$path` which double-prefixes
        // to the non-existent `assets/pdfengine/pdfengine/index.html`.
        assertEquals(
            listOf("webapp/pdfengine/index.html", "pdfengine/index.html"),
            AssetPaths.candidates("pdfengine/index.html", roots),
        )
    }

    @Test
    fun `a blank root serves the request path unchanged`() {
        assertEquals(
            listOf("index.html", "pdfengine/index.html"),
            AssetPaths.candidates("index.html", listOf("", "pdfengine")),
        )
    }

    @Test
    fun `the pdf engine request resolves inside the pdfengine root`() {
        // The exact request PdfJsHostBridge makes for its bootstrap page.
        // APK layout: assets/pdfengine/index.html — NOT assets/pdfengine/pdfengine/.
        val path = AssetPaths.normalize("/pdfengine/index.html")
        assertEquals("pdfengine/index.html", path)
        val candidates = AssetPaths.candidates(path, AssetPaths.DEFAULT_ROOTS)
        assertTrue(
            "bootstrap must hit assets/pdfengine/index.html",
            candidates.contains("pdfengine/index.html"),
        )
        assertTrue(
            "must not double-prefix the engine root",
            !candidates.contains("pdfengine/pdfengine/index.html"),
        )
        // Relative imports from that page (`./engine.mjs`, `./pdf.mjs`, cmaps)
        // become `/pdfengine/<file>` and must map the same way.
        for (asset in listOf("engine.mjs", "pdf.mjs", "pdf.worker.mjs", "cmaps/UniGB-UCS2-H.bcmap")) {
            val hits = AssetPaths.candidates(AssetPaths.normalize("pdfengine/$asset"))
            assertTrue(
                "$asset must be reachable at assets/pdfengine/$asset",
                hits.contains("pdfengine/$asset"),
            )
            assertTrue(
                "$asset must not resolve under a doubled root",
                !hits.contains("pdfengine/pdfengine/$asset"),
            )
        }
    }

    @Test
    fun `only extension-less requests are eligible for the SPA fallback`() {
        assertTrue(AssetPaths.isClientRoute("library"))
        assertTrue(AssetPaths.isClientRoute("reader/abc"))
        assertFalse(AssetPaths.isClientRoute("pdfengine/index.html"))
        assertFalse(AssetPaths.isClientRoute("pdfengine/pdf.mjs"))
        assertFalse(AssetPaths.isClientRoute("assets/icon.png"))
        assertFalse(AssetPaths.isClientRoute("foliate/index.html"))
        assertFalse(AssetPaths.isClientRoute("foliate/engine.mjs"))
        assertFalse(AssetPaths.isClientRoute("foliate/missing-route"))
        assertFalse(AssetPaths.isClientRoute("pdfengine/unknown"))
        assertFalse(AssetPaths.isClientRoute("webapp/library"))
    }

    @Test
    fun `the foliate engine request resolves inside the foliate root`() {
        val path = AssetPaths.normalize("/foliate/index.html")
        assertEquals("foliate/index.html", path)
        val candidates = AssetPaths.candidates(path, AssetPaths.DEFAULT_ROOTS)
        assertTrue(
            "bootstrap must hit assets/foliate/index.html",
            candidates.contains("foliate/index.html"),
        )
        assertTrue(
            "must not double-prefix the foliate root",
            !candidates.contains("foliate/foliate/index.html"),
        )
        for (asset in listOf("engine.mjs", "view.js", "epub.js", "mobi.js")) {
            val hits = AssetPaths.candidates(AssetPaths.normalize("foliate/$asset"))
            assertTrue(
                "$asset must be reachable at assets/foliate/$asset",
                hits.contains("foliate/$asset"),
            )
            assertTrue(
                "$asset must not resolve under a doubled root",
                !hits.contains("foliate/foliate/$asset"),
            )
        }
    }
}
