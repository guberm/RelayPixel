package dev.guber.relay

// Only Android MODE_IN_CALL, never MODE_IN_COMMUNICATION or call screening.
fun floatingVisible(mode:Int, allowed:Boolean) = mode == 2 && allowed
fun simAllowed(mode:Int, authorized:Boolean) = mode == 2 && authorized
fun autoWatchAllowed(authorized:Boolean, notifications:Boolean) = authorized && notifications
fun audioAllowed(mode:Int, paused:Boolean, authorized:Boolean, live:Boolean) = !paused && !live && simAllowed(mode, authorized)

fun fabPosition(x:Int,y:Int,width:Int,height:Int,size:Int):Pair<Int,Int> {
    return x.coerceIn(0,maxOf(0,width-size)) to y.coerceIn(0,maxOf(0,height-size))
}

fun simConfig(cfg:Map<String,String>, voice:Boolean, myLang:String, otherLang:String):Map<String,String> {
    val allowed=mutableSetOf("openai","deepgram","provider")
    if(cfg["provider"]!="cloud") allowed.add("local")
    if(cfg["provider"] in listOf("cloud","auto")) allowed.addAll(setOf("eleven","voice"))
    val languages=setOf("en","ru")
    return cfg.filterKeys { it in allowed } + mapOf(
        "mode" to if(voice) "voice" else "text",
        "my_lang" to myLang.takeIf { it in languages }.orEmpty().ifEmpty { "ru" },
        "other_lang" to otherLang.takeIf { it in languages }.orEmpty().ifEmpty { "en" }
    )
}