package cc.tpys

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BrightnessTest {
    @Test
    fun lutClampsToDomainAnd255() {
        val l = BrightnessAdjust.lut(30)
        assertEquals(30, l[0])
        assertEquals(158, l[128])
        assertEquals(255, l[255])
        assertEquals(255, BrightnessAdjust.lut(60)[250])
        assertEquals(0, BrightnessAdjust.lut(-60)[10])
    }

    @Test
    fun argbPixelsShiftRgbAndKeepAlpha() {
        val px = intArrayOf(
            0xFF2864C8.toInt(), // (40,100,200,255)
            0x8032FA01.toInt(), // (50,250,1,128)
            0x001E3C96 // (30,60,150,0)
        )
        BrightnessAdjust.applyToArgbInPlace(px, 30)
        assertEquals(0xFF4682E6.toInt(), px[0]) // (70,130,230) alpha 255 unchanged
        assertEquals(0x8050FF1F.toInt(), px[1]) // (80,255,31) alpha 128 unchanged
        assertEquals(0x003C5AB4, px[2])         // (60,90,180) alpha 0 unchanged

        BrightnessAdjust.applyToArgbInPlace(px, 60)
        assertEquals(0xFF82BEFF.toInt(), px[0])
        assertEquals(0x808CFF5B.toInt(), px[1])
    }

    @Test
    fun brightnessZeroLeavesArrayUntouched() {
        val px = intArrayOf(0x11223344, 0xFFFFFFFF.toInt())
        BrightnessAdjust.applyToArgbInPlace(px, 0)
        assertEquals(0x11223344, px[0])
        assertEquals(-1, px[1])
    }

    @Test
    fun nonCollidingNamesStayUnchanged() {
        val files = listOf(File("/a/DCIM/Camera/IMG_001.jpg"), File("/b/Download/shot.png"))
        val out = BrightnessAdjust.resolveSourceNames(files, listOf("other.jpg"))
        assertEquals(listOf("IMG_001.jpg", "shot.png"), out)
    }

    @Test
    fun collisionWithExistingGetsParentSuffix() {
        val files = listOf(File("/storage/DCIM/Camera/IMG_001.jpg"))
        val out = BrightnessAdjust.resolveSourceNames(files, listOf("img_001.JPG"))
        assertEquals(listOf("IMG_001-Camera.jpg"), out)
    }

    @Test
    fun collisionInsideBatchOnlySuffixesSecondAndRepeatUsesCounter() {
        val files = listOf(
            File("/sdcard/A/Photos/IMG_1.png"),
            File("/sdcard/B/Pics/IMG_1.png"),
            File("/sdcard/C/Pics/IMG_1.png")
        )
        val out = BrightnessAdjust.resolveSourceNames(files, emptyList())
        assertEquals("IMG_1.png", out[0])
        assertEquals("IMG_1-Pics.png", out[1])
        assertEquals("IMG_1-Pics-2.png", out[2])
    }

    @Test
    fun illegalParentCharsAndLongNamesAreCleaned() {
        val longParent = "a/b:c*?d".replace('/', '_') // "a_b:c*?d" has illegal chars on disk if we test cleanSegment directly
        assertEquals("a_b_c__d", BrightnessAdjust.cleanSegment("a\\b:c*?d"))
        val deep = "非常长的目录名称用于测试截断长度不会超过限制条件一二三四五六七八九十"
        val f = File("/tmp/$deep/IMG_${"x".repeat(180)}.jpg")
        val out = BrightnessAdjust.resolveSourceNames(listOf(f), listOf(f.name))
        assertEquals(1, out.size)
        assertTrue(out[0].endsWith(".jpg"))
        assertTrue(out[0].substringBeforeLast('.').length <= 100)
    }

    @Test
    fun limitsMatchSpec() {
        assertEquals(-60, BrightnessAdjust.MIN)
        assertEquals(60, BrightnessAdjust.MAX)
        assertEquals(2000, BrightnessAdjust.HOME_ADD_CAP)
    }
}
