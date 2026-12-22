package com.fieldaudio.analyzer.desktop

import org.junit.Assert.assertEquals
import org.junit.Test
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.io.File

class DropTest {
    @Test fun textDropGivesNoFiles() {
        assertEquals(emptyList<File>(), wavFilesFromDrop(StringSelection("https://example.com/a.wav")))
    }

    @Test fun fileDropKeepsWavOnly() {
        val list = listOf(File("a.WAV"), File("b.txt"), File("c.wav"))
        val t = object : Transferable {
            override fun getTransferDataFlavors() = arrayOf(DataFlavor.javaFileListFlavor)
            override fun isDataFlavorSupported(f: DataFlavor) = f == DataFlavor.javaFileListFlavor
            override fun getTransferData(f: DataFlavor): Any = list
        }
        assertEquals(listOf(File("a.WAV"), File("c.wav")), wavFilesFromDrop(t))
    }
}
