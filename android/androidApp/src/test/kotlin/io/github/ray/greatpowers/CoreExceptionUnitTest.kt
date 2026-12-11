package io.github.ray.greatpowers

import io.github.ray.greatpowers.shared.engine.CoreException
import org.junit.Assert.assertEquals
import org.junit.Test

class CoreExceptionUnitTest {
    @Test
    fun goErrorTextSplitsIntoCodeAndDetail() {
        val e = CoreException.fromMessage("unknown_game: g9")
        assertEquals("unknown_game", e.code)
        assertEquals("g9", e.detail)
        assertEquals("unknown_game: g9", e.message)
    }

    @Test
    fun textWithoutCodeBecomesInternal() {
        val e = CoreException.fromMessage("something odd happened")
        assertEquals("internal", e.code)
        assertEquals("something odd happened", e.detail)
    }
}
