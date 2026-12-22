package io.github.himanshujain112.skytaps

import org.junit.Assert.*
import org.junit.Test

class BuiltInTest {
    @Test fun aSavedValueWinsOverTheBuiltInOne() {
        assertEquals("mine", BuiltIn.pick("mine", "built"))
        assertEquals("mine", BuiltIn.pick("  mine ", ""))
    }

    @Test fun theBuiltInValueFillsInWhenNothingIsSaved() {
        assertEquals("built", BuiltIn.pick(null, "built"))
        assertEquals("built", BuiltIn.pick("  ", "built"))
        assertNull(BuiltIn.pick(null, ""))
        assertNull(BuiltIn.pick("", " "))
    }

    @Test fun setupIsCompleteWithABuiltInProvider() {
        assertTrue(BuiltIn.setupComplete(true, gemini = false, custom = false))
        assertTrue(BuiltIn.setupComplete(false, gemini = true, custom = false))
        assertTrue(BuiltIn.setupComplete(false, gemini = false, custom = true))
        assertFalse(BuiltIn.setupComplete(false, gemini = false, custom = false))
    }

    @Test fun geminiModelNamesGetTheApiPrefix() {
        assertEquals("models/x-1", BuiltIn.geminiModel("x-1", "models/d"))
        assertEquals("models/x-1", BuiltIn.geminiModel("models/x-1", "models/d"))
        assertEquals("models/d", BuiltIn.geminiModel(" ", "models/d"))
    }

    @Test fun aBuiltInGeminiKeyStartsNewInstallsOnGeminiLive() {
        assertEquals(Mode.GEMINI_LIVE, Mode.initial(null, setupComplete = false, builtInGemini = true))
        assertEquals(Mode.COMPAT, Mode.initial(Mode.COMPAT, setupComplete = false, builtInGemini = true))
    }
}
