package io.github.adkimsm.cirno.ui.core.style

import io.github.adkimsm.cirno.ui.core.navigation.MainTab
import org.junit.Assert.assertEquals
import org.junit.Test

class UiStyleTest {

    @Test
    fun resolvesKnownStyleIdsAndFallsBackToMiuix() {
        assertEquals(UiStyle.MIUIX, UiStyle.fromId(0))
        assertEquals(UiStyle.MATERIAL, UiStyle.fromId(1))
        assertEquals(UiStyle.MIUIX, UiStyle.fromId(-1))
        assertEquals(UiStyle.MIUIX, UiStyle.fromId(999))
    }

    @Test
    fun keepsColorSpecAndPaletteStyleIndicesCompatibleWithPersistedPrefs() {
        assertEquals(AppColorSpec.Spec2021, AppColorSpec.fromIndex(0))
        assertEquals(AppColorSpec.Spec2025, AppColorSpec.fromIndex(1))
        assertEquals(AppColorSpec.Spec2021, AppColorSpec.fromIndex(99))

        assertEquals(AppPaletteStyle.TonalSpot, AppPaletteStyle.fromIndex(0))
        assertEquals(AppPaletteStyle.Neutral, AppPaletteStyle.fromIndex(1))
        assertEquals(AppPaletteStyle.Vibrant, AppPaletteStyle.fromIndex(2))
        assertEquals(AppPaletteStyle.Expressive, AppPaletteStyle.fromIndex(3))
        assertEquals(AppPaletteStyle.Rainbow, AppPaletteStyle.fromIndex(4))
        assertEquals(AppPaletteStyle.FruitSalad, AppPaletteStyle.fromIndex(5))
        assertEquals(AppPaletteStyle.Monochrome, AppPaletteStyle.fromIndex(6))
        assertEquals(AppPaletteStyle.Fidelity, AppPaletteStyle.fromIndex(7))
        assertEquals(AppPaletteStyle.Content, AppPaletteStyle.fromIndex(8))
        assertEquals(AppPaletteStyle.Content, AppPaletteStyle.fromIndex(99))
    }

    @Test
    fun resolvesMainTabsByActiveState() {
        assertEquals(
            listOf(MainTab.Info, MainTab.Apps, MainTab.Monitor, MainTab.Settings),
            MainTab.forActive(true),
        )
        assertEquals(
            listOf(MainTab.Info, MainTab.Settings),
            MainTab.forActive(false),
        )
    }
}
