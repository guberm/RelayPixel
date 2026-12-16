package dev.guber.relay
import org.junit.Assert.*
import org.junit.Test
class SimTest {
    @Test fun failClosed() {
        for (mode in -1..6) {
            assertFalse(simAllowed(mode,false))
            assertEquals(mode==2,simAllowed(mode,true))
        }
    }
    @Test fun automaticWaiting() {
        assertFalse(autoWatchAllowed(true,false))
        assertFalse(autoWatchAllowed(false,true))
        assertTrue(autoWatchAllowed(true,true))
        for (mode in -1..6) {
            assertFalse(audioAllowed(mode,true,true,false))
            assertFalse(audioAllowed(mode,false,true,true))
            assertEquals(mode==2,audioAllowed(mode,false,true,false))
        }
    }
    @Test fun floatingOnlyInCall() {
        for (mode in -1..6) {
            assertFalse(floatingVisible(mode,false))
            assertEquals(mode==2,floatingVisible(mode,true))
        }
    }
    @Test fun credentials(){
        val base=listOf("auth","account","caller","token","deepgram","openai","provider","local","eleven","voice").associateWith { if(it=="provider")"local" else "test" }
        val text=simConfig(base,false,"ru","en")
        assertEquals(setOf("mode","deepgram","openai","provider","local","my_lang","other_lang"),text.keys)
        assertEquals("text",text["mode"])
        assertEquals("ru",text["my_lang"])
        assertEquals("en",text["other_lang"])
        val voice=simConfig(base,true,"en","ru")
        assertEquals("voice",voice["mode"])
        assertEquals("en",voice["my_lang"])
        assertEquals("ru",voice["other_lang"])
        assertEquals("text",simConfig(base,false,"de","xx")["mode"])
        assertEquals("ru",simConfig(base,false,"de","xx")["my_lang"])
        assertEquals("en",simConfig(base,false,"de","xx")["other_lang"])
    }
}