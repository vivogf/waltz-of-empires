package io.github.ray.greatpowers.desktop

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import io.github.ray.greatpowers.encodeQrMatrix
import io.github.ray.greatpowers.formatInviteCode
import io.github.ray.greatpowers.parseInviteInput
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QrCodeTest {
    @Test
    fun shortCodeAndFullInviteRoundTripThroughZxing() {
        val shortCode = "ABCD2345"
        val fullInvite = "ABCD2345.aB3-cD4_eF5gH6iJ7kL8mQ"
        assertEquals(31, fullInvite.length)

        for (payload in listOf(shortCode, fullInvite)) {
            val matrix = encodeQrMatrix(payload, margin = 4)
            assertTrue(matrix.size >= 29, "expected quiet-zoned QR matrix for length ${payload.length}")
            for (y in 0 until matrix.size) {
                for (x in 0 until 4) {
                    assertFalse(matrix.get(x, y), "left quiet zone module set at ($x,$y)")
                    assertFalse(matrix.get(matrix.size - 1 - x, y), "right quiet zone module set at ($x,$y)")
                }
            }
            for (x in 0 until matrix.size) {
                for (y in 0 until 4) {
                    assertFalse(matrix.get(x, y), "top quiet zone module set at ($x,$y)")
                    assertFalse(matrix.get(x, matrix.size - 1 - y), "bottom quiet zone module set at ($x,$y)")
                }
            }

            val scale = 6
            val dim = matrix.size * scale
            val pixels = IntArray(dim * dim) { idx ->
                val x = (idx % dim) / scale
                val y = (idx / dim) / scale
                if (matrix.get(x, y)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
            }
            val bitmap = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(dim, dim, pixels)))
            val result = QRCodeReader().decode(
                bitmap,
                mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)),
            )
            assertEquals(BarcodeFormat.QR_CODE, result.barcodeFormat)
            assertEquals(payload, result.text)
            assertNotNull(parseInviteInput(result.text))
        }
    }

    @Test
    fun parseInviteInputHandlesNormalizationAndFailsClosed() {
        assertEquals("ABCD-2345", formatInviteCode("ABCD2345"))
        assertEquals("ABCD2345", parseInviteInput("ABCD-2345")?.code)
        assertNull(parseInviteInput("ABCD-2345")?.pass)
        assertEquals("ABCD2345", parseInviteInput("abcd 2345")?.code)
        assertEquals("ABCD2345", parseInviteInput("ABCD\u20132345")?.code)
        assertEquals("ABCD2345", parseInviteInput("ABCD\u20142345")?.code)
        assertEquals("ABCD2345", parseInviteInput("ABCD\u00A02345")?.code)
        assertEquals("ABCD2345", parseInviteInput("ABCD\u20102345")?.code)
        assertEquals("ABCD2345", parseInviteInput("ABCD\u20112345")?.code)
        assertEquals("ABCD2345", parseInviteInput("ABCD\u20122345")?.code)
        assertEquals("ABCD2345", parseInviteInput("ABCD\u22122345")?.code)
        assertEquals("ABCD2345", parseInviteInput("ABCD\u20092345")?.code)
        assertEquals("ABCD2345", parseInviteInput("ABCD\u202F2345")?.code)
        assertEquals("ABCD2345", parseInviteInput("ABCD\u200D2345")?.code)
        assertEquals("ABCD2345", parseInviteInput("\uFEFFABCD\u200B-2345\u200B")?.code)
        assertNull(parseInviteInput("ABCD0189"))
        assertNull(parseInviteInput("ABCD2345."))
        assertNull(parseInviteInput("ABCD2345.short"))
        val validPass = "aB3-cD4_eF5gH6iJ7kL8mQ"
        assertNull(parseInviteInput("ABCD2345.$validPass.extra"))
        val full = parseInviteInput("\u200B abcd\u2011\u202F2345.$validPass \uFEFF")
        assertNotNull(full)
        assertEquals("ABCD2345", full.code)
        assertEquals(validPass, full.pass)
    }
}
