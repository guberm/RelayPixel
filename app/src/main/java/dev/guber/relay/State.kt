package dev.guber.relay
fun mic(state:String,mode:String,enabled:Boolean)=state=="live" && enabled && (mode=="voice" || mode=="ivr")
