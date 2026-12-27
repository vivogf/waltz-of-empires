package io.github.ray.greatpowers.shared

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.github.ray.greatpowers.shared.ui.pickTargetShift
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PickTargetShiftTest {
    private val safe = Rect(10f, 10f, 190f, 90f)
    private val clock = Rect(125f, 0f, 200f, 30f)
    private val room = Rect(-40f, -40f, 40f, 40f)

    @Test
    fun clearsTheClockWithoutCoveringAnotherTarget() {
        val points = listOf(Offset(150f, 23f), Offset(105f, 50f), Offset(150f, 68f))
        val shift = pickTargetShift(points, safe, listOf(clock), room, 48f)!!
        assertEquals(Offset(0f, 9f), shift)
        assertTrue(points.all { safe.contains(it + shift) && !clock.contains(it + shift) })
    }

    @Test
    fun leavesAnAlreadyClearPickStill() {
        assertNull(pickTargetShift(listOf(Offset(124f, 29f)), safe, listOf(clock), room, 48f))
    }

    @Test
    fun keepsTheTableBoundaryWhenItBlocksTheNecessaryPan() {
        assertNull(pickTargetShift(listOf(Offset(150f, 23f)), safe, listOf(clock), Rect(-20f, -10f, 20f, 5f), 48f))
    }

    @Test
    fun keepsTheViewWhenItWouldLoseAnExistingTarget() {
        val points = listOf(Offset(150f, 23f), Offset(160f, 88f))
        assertNull(pickTargetShift(points, safe, listOf(clock), Rect(-20f, -40f, 20f, 40f), 48f))
    }
}
