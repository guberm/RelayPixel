package dev.guber.relay

// Only Android MODE_IN_CALL, never MODE_IN_COMMUNICATION or call screening.
fun simAllowed(mode:Int, consent:Boolean, authorized:Boolean) = mode == 2 && consent && authorized

fun simConfig(cfg:Map<String,String>, voice:Boolean):Map<String,String> {
    val allowed=mutableSetOf("openai","deepgram","provider")
    if(cfg["provider"]!="cloud") allowed.add("local")
    if(cfg["provider"] in listOf("cloud","auto")) allowed.addAll(listOf("eleven","voice"))
    return cfg.filterKeys { it in allowed } + ("mode" to if(voice) "voice" else "text")
}
