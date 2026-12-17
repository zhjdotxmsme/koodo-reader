package com.koodoreader.core.designsystem

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ThemePackageTest {

    private fun sample(id: String = "theme-1") = ThemePackage(
        id = id,
        name = "Autumn",
        resources = ThemeResources(
            appTheme = ThemeSpec.NIGHT_PRESET,
            readingTheme = ThemeSpec.PAPER_PRESET,
            coverAtlas = "covers-autumn",
            bottomBarIcons = "icons-rounded",
        ),
        decor = ThemeDecor(
            cardElevationDp = 8f, cardCornerRadiusDp = 16f, cardBlurDp = 4f,
            tabBackground = "tab-autumn", bookshelfColor = "#8B5A2B",
        ),
        effect = ThemeDynamicEffect.RAIN,
        splash = ThemeSplash(ThemeSplash.Kind.LOTTIE, "splash-autumn"),
        shareTemplate = ShareTemplate("autumn", "<div>{{title}}</div>"),
        referencedBackgrounds = setOf("bg-autumn", "bg-shared"),
    )

    @Test
    fun `codec round-trips every field`() {
        val pkg = sample()
        val json = ThemePackageCodec.encode(pkg)
        val decoded = ThemePackageCodec.decode(json)
        assertNotNull(decoded)
        assertEquals(pkg, decoded)
    }

    @Test
    fun `codec returns null for malformed json`() {
        assertNull(ThemePackageCodec.decode("not json"))
        assertNull(ThemePackageCodec.decode("{}"))
    }

    @Test
    fun `all asset ids include backgrounds splash cover and reading image`() {
        val pkg = sample().copy(
            resources = sample().resources.copy(
                readingTheme = ThemeSpec(kind = ThemeKind.CUSTOM, backgroundImage = "bg-reading"),
            ),
        )
        val ids = pkg.allAssetIds()
        assertTrue(ids.containsAll(listOf("bg-autumn", "bg-shared", "splash-autumn", "covers-autumn", "bg-reading")))
    }

    @Test
    fun `effect and splash kind round-trip through wire values`() {
        for (e in ThemeDynamicEffect.entries) assertEquals(e, ThemeDynamicEffect.fromWire(e.wireValue))
        for (k in ThemeSplash.Kind.entries) assertEquals(k, ThemeSplash.Kind.fromWire(k.wireValue))
        assertEquals(ThemeDynamicEffect.NONE, ThemeDynamicEffect.fromWire("unknown"))
    }

    @Test
    fun `apply switches all four resources at once`() {
        val applied = ThemePackageApplicator.apply(sample())
        assertEquals(ThemeSpec.NIGHT_PRESET, applied.resources.appTheme)
        assertEquals(ThemeSpec.PAPER_PRESET, applied.resources.readingTheme)
        assertEquals("covers-autumn", applied.resources.coverAtlas)
        assertEquals("icons-rounded", applied.resources.bottomBarIcons)
        assertEquals(8f, applied.decor.cardElevationDp)
        assertEquals(ThemeDynamicEffect.RAIN, applied.effect)
    }

    @Test
    fun `export bundles json and asset ids`() {
        val bundle = ThemePackageApplicator.export(sample())
        assertTrue(bundle.json.contains("\"id\":\"theme-1\""))
        assertTrue(bundle.assetIds.contains("bg-autumn"))
        assertTrue(bundle.assetIds.contains("splash-autumn"))
    }

    @Test
    fun `reference counting keeps shared assets alive`() {
        val a = sample("a")
        val b = sample("b").copy(
            resources = sample().resources.copy(coverAtlas = "covers-autumn"),
            referencedBackgrounds = setOf("bg-shared"),
            splash = ThemeSplash(ThemeSplash.Kind.IMAGE, "splash-b"),
        )
        val counter = ThemeAssetReferenceCounter(listOf(a, b))
        assertEquals(2, counter.count("covers-autumn"))
        assertEquals(2, counter.count("bg-shared"))
        assertEquals(1, counter.count("bg-autumn"))

        val released = counter.remove(a)
        assertTrue(released.contains("bg-autumn"))
        assertFalse(released.contains("bg-shared"))
        assertEquals(1, counter.count("bg-shared"))
    }

    @Test
    fun `unreferenced by others lists only deletable assets`() {
        val a = sample("a")
        val b = sample("b").copy(referencedBackgrounds = setOf("bg-shared"))
        val counter = ThemeAssetReferenceCounter(listOf(a, b))
        val deletable = counter.unreferencedByOthers(a)
        assertTrue(deletable.contains("bg-autumn"))
        assertFalse(deletable.contains("bg-shared"))
    }

    @Test
    fun `share template escapes values`() {
        val html = ShareImageRenderer.render(
            ShareTemplate("t", "<h1>{{title}}</h1><p>{{note}}</p>"),
            mapOf("title" to "A & B", "note" to "<script>"),
        )
        assertTrue(html.contains("A &amp; B"))
        assertTrue(html.contains("&lt;script&gt;"))
    }
}
