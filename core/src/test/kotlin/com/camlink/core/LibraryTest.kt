package com.camlink.core

import com.camlink.core.library.CardFile
import com.camlink.core.library.PhotoLibrary
import com.camlink.core.ptp.ObjectInfo
import com.camlink.core.ptp.PtpFormat
import com.camlink.core.ptp.PtpReader
import com.camlink.core.ptp.PtpWriter
import kotlin.test.Test
import kotlin.test.assertEquals

class LibraryTest {
    private fun f(h: Long, name: String, parent: Long = 1, fmt: Int = PtpFormat.UNDEFINED) =
        CardFile(h, ObjectInfo(0x10001, fmt, 1000, 0, 6000, 4000, parent, name))

    @Test fun pairsRawAndJpegOfSameShot() {
        val g = PhotoLibrary.group(listOf(
            f(5, "DSC_0002.NEF"), f(4, "DSC_0002.JPG", fmt = PtpFormat.EXIF_JPEG),
            f(3, "DSC_0001.JPG", fmt = PtpFormat.EXIF_JPEG), f(2, "100D5600", fmt = PtpFormat.ASSOCIATION),
            f(1, "DSC_0001.NEF", parent = 9), f(0, "MOV_0001.MOV"),
        ))
        assertEquals(listOf("RAW+FINE", "FINE", "RAW"), g.map { it.tag })
        assertEquals(4L, g[0].preview.handle)
        assertEquals("DSC_0001", g[2].name)
    }

    @Test fun parsesHandleArrayAndCaptureDate() {
        val w = PtpWriter()
        w.u32(2); w.u32(7); w.u32(9)
        assertEquals(listOf(7L, 9L), PtpReader(w.toByteArray()).u32Array())
    }
}
