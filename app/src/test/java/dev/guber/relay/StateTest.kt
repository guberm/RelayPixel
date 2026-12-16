package dev.guber.relay
import org.junit.Test
import org.junit.Assert.*
class StateTest {
 @Test fun privacy(){
    assertFalse(mic("dialing","voice",true))
    assertFalse(mic("live","text",true))
    assertFalse(mic("live","ivr",false))
    assertTrue(mic("live","voice",true))
    assertTrue(mic("live","ivr",true))
    assertFalse(mic("ended","ivr",true))
 }
}
