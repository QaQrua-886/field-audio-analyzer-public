package com.fieldaudio.analyzer.desktop

import androidx.compose.ui.graphics.Color
import com.fieldaudio.analyzer.desktop.ui.Pal
import com.fieldaudio.analyzer.ui.PaletteArgb
import org.junit.Assert.assertEquals
import org.junit.Test

/** 电脑配色取自与手机共用的 PaletteArgb，不再各写一份。 */
class PalSharedTest {
    @Test fun desktopPaletteComesFromShared() {
        assertEquals(Color(PaletteArgb.Bg), Pal.Bg); assertEquals(Color(PaletteArgb.Cursor), Pal.Cursor)
        assertEquals(Color(PaletteArgb.Play), Pal.Play); assertEquals(Color(PaletteArgb.Grid), Pal.Grid)
    }
}
