package io.github.ray.greatpowers.bot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * Characterization of timing labels. The helper must copy the configured build type
 * and the invocation arguments. It must not invent benchmark or a device serial.
 */
class TimingRunLabelTest {
    @Test
    fun keepsTheConfiguredBuildType() {
        assertEquals("debug", timingRunLabel("debug", "serial-a", "on").buildType)
        assertEquals("benchmark", timingRunLabel("benchmark", "serial-a", "on").buildType)
    }

    @Test
    fun copiesTheSerialItWasGiven() {
        assertEquals("serial-a", timingRunLabel("debug", "serial-a", "unmeasured").deviceSerial)
        assertEquals(
            "TESTSERIAL0001",
            timingRunLabel("benchmark", "TESTSERIAL0001", "on").deviceSerial,
        )
    }

    @Test
    fun rejectsAMissingSerialInsteadOfInventingOne() {
        for (serial in listOf(null, "", "   ")) {
            val error = runCatching { timingRunLabel("debug", serial, "unmeasured") }.exceptionOrNull()
            assertEquals(IllegalArgumentException::class.java, error?.javaClass)
            val text = error?.message.orEmpty()
            assertEquals("deviceSerial instrumentation argument is required", text)
            assertFalse(text.contains("benchmark"))
        }
    }

    @Test
    fun missingMirroringStaysUnmeasured() {
        assertEquals("unmeasured", timingRunLabel("debug", "serial-a", null).deviceMirroring)
        assertEquals("unmeasured", timingRunLabel("debug", "serial-a", "").deviceMirroring)
        assertEquals("unmeasured", timingRunLabel("debug", "serial-a", "   ").deviceMirroring)
    }

    @Test
    fun copiesAMeasuredMirroringValue() {
        assertEquals("on", timingRunLabel("debug", "serial-a", "on").deviceMirroring)
        assertEquals("off", timingRunLabel("debug", "serial-a", "off").deviceMirroring)
    }
}
