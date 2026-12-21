package com.chen.doudoutv.core

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AppResultTest {

    @Test
    fun successWrapsValue() {
        val result = appResultOf { 42 }
        assertEquals(42, (result as AppResult.Success).value)
        assertEquals(42, result.valueOrNull())
    }

    @Test
    fun failureCapturesException() {
        val boom = IllegalStateException("boom")
        val result = appResultOf { throw boom }
        assertTrue(result is AppResult.Failure)
        assertSame(boom, (result as AppResult.Failure).error)
        assertNull(result.valueOrNull())
        assertEquals("fallback", result.valueOrElse { "fallback" })
    }

    @Test
    fun mapTransformsOnlySuccess() {
        val ok = appResultOf { 2 }.mapResult { it * 3 }
        assertEquals(6, ok.valueOrNull())
        val failed = appResultOf<Int> { throw RuntimeException("x") }.mapResult { it * 3 }
        assertEquals("x", (failed as AppResult.Failure).error.message)
    }

    @Test
    fun cancellationIsRethrown() {
        var threw = false
        try {
            appResultOf { throw CancellationException("cancel") }
        } catch (e: CancellationException) {
            threw = true
        }
        assertTrue(threw)
    }
}
