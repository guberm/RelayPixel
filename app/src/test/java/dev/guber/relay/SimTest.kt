package dev.guber.relay
import org.junit.Assert.*
import org.junit.Test
class SimTest {
    @Test fun failClosed() {
        for (mode in -1..6) {
            assertFalse(simAllowed(mode,false,true))
            assertFalse(simAllowed(mode,true,false))
            assertEquals(mode==2,simAllowed(mode,true,true))
        }
    }
    @Test fun credentials(){
        val data=simConfig(listOf("auth","account","caller","token","deepgram","openai","provider","local","eleven","voice").associateWith { if(it=="provider")"local" else "test" },false)
        assertEquals(setOf("mode","deepgram","openai","provider","local"),data.keys)
        assertEquals("text",data["mode"])
    }
}
