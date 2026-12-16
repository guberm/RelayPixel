package dev.guber.relay
import org.junit.Assert.*
import org.junit.Test

class AppearanceTest {
    @Test fun themeOverridesAndFallback() {
        for (night in listOf(true, false)) {
            assertTrue(useDarkTheme("dark", night))
            assertFalse(useDarkTheme("light", night))
            assertEquals(night, useDarkTheme("system", night))
            assertEquals(night, useDarkTheme("", night))
        }
    }
}
