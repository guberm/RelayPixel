package dev.guber.relay

import android.Manifest
import androidx.activity.viewModels
import androidx.lifecycle.ViewModel
import androidx.compose.runtime.saveable.rememberSaveable
import android.app.LocaleManager
import android.os.LocaleList
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.core.view.WindowCompat
import android.os.Bundle
import android.view.WindowManager.LayoutParams.*
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import okhttp3.*
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.util.concurrent.TimeUnit

// Keep unsaved provider keys in memory, never in the saved-state Bundle.
class SettingsDraft : ViewModel() {
    val fields = mutableStateMapOf<String, String>()
}

class MainActivity:ComponentActivity(){
    private val client=OkHttpClient.Builder().pingInterval(10,TimeUnit.SECONDS).followRedirects(false).build()
    private var socket:WebSocket?=null
    private lateinit var vault:Vault
    private var audio:Sound?=null
    private var state by mutableStateOf("ended")
    private var mode by mutableStateOf("text")
    private var error by mutableStateOf("")
    private var partial by mutableStateOf("")
    private var history by mutableStateOf("")
    private var enabled by mutableStateOf(false)
    private val log=mutableStateListOf<Pair<String,String>>()
    private val draft by viewModels<SettingsDraft>()
    private val cfg get()=draft.fields
    private var theme by mutableStateOf("system")
    private val fields get()=linkedMapOf("host" to getString(R.string.host), "token" to getString(R.string.token), "caller" to "Caller ID +…", "account" to "Twilio Account SID", "auth" to "Twilio Auth Token", "deepgram" to "Deepgram", "openai" to "OpenAI", "local" to getString(R.string.local_token), "eleven" to "ElevenLabs API", "voice" to "ElevenLabs Voice ID", "presets" to getString(R.string.presets))
    private val request=registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if(granted && state=="live" && mode!="text"){enabled=true;updateMic()}
        else error=getString(R.string.mic_off)
    }
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        window.addFlags(FLAG_SECURE or FLAG_KEEP_SCREEN_ON)
        vault=Vault(this)
        history=vault.load("history")
        val saved=JSONObject(vault.load("config").ifEmpty {"{}"})
        if(cfg.isEmpty()) {
            for(k in fields.keys+"provider")cfg[k]=saved.optString(k,if(k=="provider")"local" else "")
        }
        theme=vault.load("theme").takeIf { it in setOf("light","dark") } ?: "system"
        setContent {
            val dark=useDarkTheme(theme,isSystemInDarkTheme())
            val colors=if(dark) darkColorScheme(primary=Color(0xff74dac5),onPrimary=Color(0xff00382f))
                       else lightColorScheme(primary=Color(0xff006959))
            SideEffect {
                WindowCompat.getInsetsController(window,window.decorView).apply {
                    isAppearanceLightStatusBars=!dark
                    isAppearanceLightNavigationBars=!dark
                }
            }
            MaterialTheme(colorScheme=colors){ Surface(Modifier.fillMaxSize()){ Screen() } }
        }
    }
    private fun send(k:String,v:Any){socket?.send(JSONObject().put(k,v).toString())}
    private fun updateMic(){
        val ws=socket?:return
        audio?.input(mic(state,mode,enabled)){if(ws.queueSize()<6400)ws.send(it.toByteString())}
    }
    private fun finishCall(){
        if(socket==null)return
        enabled=false;audio?.stop();audio=null
        socket?.close(1000,"end");socket=null;state="ended";partial=""
        if(log.isNotEmpty()){
            history=(java.util.Date().toString()+"\n"+log.joinToString("\n"){it.first+"\n"+it.second}+"\n\n"+history)
            vault.save("history",history)
        }
    }
    override fun onStop(){enabled=false;updateMic();super.onStop()}
    override fun onDestroy(){send("end",true);finishCall();super.onDestroy()}
    private fun dial(number:String,record:Boolean,summary:Boolean){
        error=""
        val host=cfg["host"].orEmpty()
        if(!host.matches(Regex("[a-zA-Z0-9.-]+")) || !number.matches(Regex("[+][1-9][0-9]{7,14}")) ||
            listOf("token","account","caller","auth","deepgram","openai").any { cfg[it].isNullOrBlank() }){
            error=getString(R.string.invalid);return
        }
        val data=JSONObject(cfg.toMap()).apply {
            remove("token");remove("host");remove("presets")
            put("to",number);put("mode",mode);put("record",record);put("summary",summary)
            if(cfg["provider"]=="local"){remove("eleven");remove("voice")}
            if(cfg["provider"]=="cloud")remove("local")
        }.toString()
        val req=runCatching {Request.Builder().url("wss://$host/phone").header("Authorization","Bearer "+cfg["token"]).build()}.getOrNull()
        if(req==null){error=getString(R.string.address);return}
        log.clear();state="connecting"
        socket=client.newWebSocket(req,object:WebSocketListener(){
            fun ui(ws:WebSocket,block:()->Unit){runOnUiThread {if(socket===ws)block()}}
            override fun onOpen(webSocket:WebSocket,response:Response){ui(webSocket){if(state=="connecting")webSocket.send(data)}}
            override fun onMessage(webSocket:WebSocket,bytes:ByteString){ui(webSocket){audio?.play(bytes.toByteArray())}}
            override fun onMessage(webSocket:WebSocket,text:String){ui(webSocket){
                val d=JSONObject(text)
                when {
                    d.has("error")->error=d.getString("error").let { message ->
                        when {
                            message=="Проверь завершение в Twilio" -> getString(R.string.hangup_error)
                            message.startsWith("TTS / перевод:") -> getString(R.string.tts_error)+":"+message.substringAfter(":")
                            else -> message
                        }
                    }
                    d.has("summary")->log.add(getString(R.string.summary) to d.getString("summary"))
                    d.has("mode")-> {mode=d.getString("mode");partial=""}
                    d.has("partial")->partial=d.getString("partial")
                    d.has("who")-> {partial="";val speaker=when(val who=d.getString("who")){
                        "Я" -> getString(R.string.me)
                        "Собеседник" -> getString(R.string.remote)
                        else -> who
                    }
                    val ru=d.getString("ru")
                    log.add((speaker+": "+d.getString("en")) to if(ru=="[Перевод недоступен]")getString(R.string.translation_error) else ru)}
                    d.has("state")->when(val phase=d.getString("state")){
                        "ended"->finishCall()
                        "live"->{state=phase;audio=Sound(this@MainActivity){msg->runOnUiThread {error=msg}}.also {it.start()}}
                        else->state=phase
                    }
                }
            }}
            override fun onFailure(webSocket:WebSocket,t:Throwable,response:Response?){ui(webSocket){error=getString(R.string.lost);finishCall()}}
            override fun onClosing(webSocket:WebSocket,code:Int,reason:String){ui(webSocket){finishCall()}}
        })
    }
    @Composable private fun Choices(selected:String?, options:List<Pair<String,Int>>, choose:(String)->Unit){
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            for((id,label) in options) FilterChip(selected==id,{if(selected!=id)choose(id)},{Text(stringResource(label))})
        }
    }
    @Composable private fun Screen(){
        val configuration=LocalConfiguration.current
        val localeManager=getSystemService(LocaleManager::class.java)
        val language=remember(configuration){localeManager.applicationLocales.toLanguageTags().substringBefore(',').substringBefore('-')}
        var number by remember { mutableStateOf("+1") }
        var text by remember { mutableStateOf("") }
        var lang by remember { mutableStateOf("ru") }
        var page by rememberSaveable { mutableStateOf("") }
        var keys by remember { mutableStateOf(false) }
        var record by remember { mutableStateOf(false) }
        var summary by remember { mutableStateOf(false) }
        val live=state=="live"
        val idle=state=="ended"
        Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal=16.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                Text(if(idle)"Relay Pixel" else when(state){"live"->stringResource(R.string.live);"ending"->stringResource(R.string.ending);else->stringResource(R.string.connecting)},style=MaterialTheme.typography.headlineSmall)
                if(!idle)Button(onClick={if(state=="connecting"){socket?.cancel();finishCall()}else{enabled=false;updateMic();state="ending";send("end",true)}},colors=ButtonDefaults.buttonColors(containerColor=Color(0xffb52c40),contentColor=Color.White)){Text(stringResource(R.string.hangup))}
            }
            if(error.isNotEmpty())Text(error,color=MaterialTheme.colorScheme.error)
            if(idle){
                Row {
                    TextButton({page=""}){Text(stringResource(R.string.dial))};TextButton({page="settings"}){Text(stringResource(R.string.settings))};TextButton({page="history"}){Text(stringResource(R.string.history))}
                }
                Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    when(page){
                        "settings"->{
                            Text(stringResource(R.string.theme),style=MaterialTheme.typography.titleMedium)
                            Choices(theme,listOf("system" to R.string.system,"light" to R.string.light,"dark" to R.string.dark)){ value ->
                                theme=value
                                vault.save("theme",value)
                            }
                            Text(stringResource(R.string.language),style=MaterialTheme.typography.titleMedium)
                            Choices(language,listOf("" to R.string.default_lang,"ru" to R.string.russian,"en" to R.string.english)){ code ->
                                error=""
                                localeManager.applicationLocales=LocaleList.forLanguageTags(code)
                            }
                            HorizontalDivider()
                            Text(stringResource(R.string.provider),style=MaterialTheme.typography.titleMedium)
                            Text(stringResource(R.string.privacy))
                            Choices(cfg["provider"], listOf("local" to R.string.local_voice,"auto" to R.string.auto_voice,"cloud" to R.string.cloud_voice)) { cfg["provider"]=it }
                            fields.forEach { (k,label)->OutlinedTextField(cfg[k].orEmpty(),{cfg[k]=it.trimStart()},Modifier.fillMaxWidth(),label={Text(label)},singleLine=true,visualTransformation=if(k in listOf("auth","token","local","deepgram","openai","eleven"))PasswordVisualTransformation() else VisualTransformation.None) }
                            Button({vault.save("config",JSONObject(cfg.toMap()).toString());page="";error=""}){Text(stringResource(R.string.save))}
                        }
                        "history"->{TextButton({history="";vault.save("history",history)}){Text(stringResource(R.string.clear))};Text(history.ifEmpty {stringResource(R.string.empty)})}
                        else->{
                            OutlinedTextField(number,{number=it.trim()},Modifier.fillMaxWidth(),label={Text(stringResource(R.string.number))},singleLine=true)
                            Row {Checkbox(record,{record=it});Text(stringResource(R.string.record))}
                            Row {Checkbox(summary,{summary=it});Text(stringResource(R.string.ai))}
                            Text(stringResource(R.string.warning))
                            Button({mode="text";dial(number,record,summary);record=false;keys=false},Modifier.fillMaxWidth()){Text(stringResource(R.string.call))}
                        }
                    }
                }
            } else if(live){
                Row {for((v,label) in mapOf("text" to stringResource(R.string.captions),"voice" to stringResource(R.string.voice),"ivr" to "IVR"))FilterChip(mode==v,{enabled=false;updateMic();send("mode",v);keys=v=="ivr"},{Text(label)})}
                Row {
                    TextButton({keys=!keys}){Text(if(keys)stringResource(R.string.hide) else "123 #")}
                    for(bt in listOf(true,false))TextButton({error=if(audio?.route(bt)==true)"" else getString(R.string.route_error)}){Text(if(bt)"Buds" else stringResource(R.string.speaker))}
                }
                if(mode!="text")Button({if(enabled){enabled=false;updateMic()}else request.launch(Manifest.permission.RECORD_AUDIO)}){Text(stringResource(if(mode=="ivr") {
                    if(enabled) R.string.direct_off else R.string.direct_on
                } else if(enabled) R.string.translate_off else R.string.translate_on))}
                if(keys)for(row in "123456789*0#".chunked(3))Row {for(ch in row)OutlinedButton({send("key",ch.toString())},Modifier.weight(1f)){Text(ch.toString())}}
                LazyColumn(Modifier.weight(1f),reverseLayout=true){
                    item {Text(partial)}
                    items(log.asReversed()){line->Column(Modifier.padding(vertical=8.dp)){Text(line.first);Text(line.second,fontSize=22.sp,lineHeight=27.sp,color=MaterialTheme.colorScheme.primary)}}
                }
                if(mode!="ivr" && !keys){
                    LazyRow {items(("Повторите, пожалуйста|Одну минуту|Спасибо|"+cfg["presets"]).split('|').filter{it.isNotBlank()}){v->AssistChip({text=v;lang="ru"},{Text(v)})}}
                    OutlinedTextField(text,{text=it.take(1000)},Modifier.fillMaxWidth(),label={Text(stringResource(R.string.type_hint))},maxLines=3)
                    Row {TextButton({lang=if(lang=="ru")"en" else "ru"}){Text(lang.uppercase())};Button({socket?.send(JSONObject().put("text",text).put("lang",lang).toString());text=""},enabled=text.isNotBlank()){Text(stringResource(R.string.speak))}}
                }
            }
        }
    }
}