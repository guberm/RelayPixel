package dev.guber.relay

import android.Manifest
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
    private val cfg=mutableStateMapOf<String,String>()
    private val fields=linkedMapOf("host" to "Домен моста без https://", "token" to "Relay token", "caller" to "Caller ID +…", "account" to "Twilio Account SID", "auth" to "Twilio Auth Token", "deepgram" to "Deepgram", "openai" to "OpenAI", "local" to "Mimvox token (если нужен)", "eleven" to "ElevenLabs API", "voice" to "ElevenLabs Voice ID", "presets" to "Свои фразы через |")
    private val request=registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if(granted && state=="live" && mode!="text"){enabled=true;updateMic()}
        else error="Микрофон выключен"
    }
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        window.addFlags(FLAG_SECURE or FLAG_KEEP_SCREEN_ON)
        vault=Vault(this)
        history=vault.load("history")
        val saved=JSONObject(vault.load("config").ifEmpty {"{}"})
        for(k in fields.keys+"provider")cfg[k]=saved.optString(k,if(k=="provider")"local" else "")
        setContent { MaterialTheme(colorScheme=lightColorScheme(primary=Color(0xff006959))){ Screen() } }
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
            error="Проверь номер и настройки";return
        }
        val data=JSONObject(cfg.toMap()).apply {
            remove("token");remove("host");remove("presets")
            put("to",number);put("mode",mode);put("record",record);put("summary",summary)
            if(cfg["provider"]=="local"){remove("eleven");remove("voice")}
            if(cfg["provider"]=="cloud")remove("local")
        }.toString()
        val req=runCatching {Request.Builder().url("wss://$host/phone").header("Authorization","Bearer "+cfg["token"]).build()}.getOrNull()
        if(req==null){error="Неверный адрес";return}
        log.clear();state="connecting"
        socket=client.newWebSocket(req,object:WebSocketListener(){
            fun ui(ws:WebSocket,block:()->Unit){runOnUiThread {if(socket===ws)block()}}
            override fun onOpen(webSocket:WebSocket,response:Response){ui(webSocket){if(state=="connecting")webSocket.send(data)}}
            override fun onMessage(webSocket:WebSocket,bytes:ByteString){ui(webSocket){audio?.play(bytes.toByteArray())}}
            override fun onMessage(webSocket:WebSocket,text:String){ui(webSocket){
                val d=JSONObject(text)
                when {
                    d.has("error")->error=d.getString("error")
                    d.has("summary")->log.add("Итоги" to d.getString("summary"))
                    d.has("mode")-> {mode=d.getString("mode");partial=""}
                    d.has("partial")->partial=d.getString("partial")
                    d.has("who")-> {partial="";log.add((d.getString("who")+": "+d.getString("en")) to d.getString("ru"))}
                    d.has("state")->when(val phase=d.getString("state")){
                        "ended"->finishCall()
                        "live"->{state=phase;audio=Sound(this@MainActivity){msg->runOnUiThread {error=msg}}.also {it.start()}}
                        else->state=phase
                    }
                }
            }}
            override fun onFailure(webSocket:WebSocket,t:Throwable,response:Response?){ui(webSocket){error="Связь потеряна. Проверь звонок в Twilio";finishCall()}}
            override fun onClosing(webSocket:WebSocket,code:Int,reason:String){ui(webSocket){finishCall()}}
        })
    }
    @Composable private fun Screen(){
        var number by remember { mutableStateOf("+1") }
        var text by remember { mutableStateOf("") }
        var lang by remember { mutableStateOf("ru") }
        var page by remember { mutableStateOf("") }
        var keys by remember { mutableStateOf(false) }
        var record by remember { mutableStateOf(false) }
        var summary by remember { mutableStateOf(false) }
        val live=state=="live"
        val idle=state=="ended"
        Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal=16.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                Text(if(idle)"Relay Pixel" else when(state){"live"->"На линии";"ending"->"Завершаю";else->"Соединение"},style=MaterialTheme.typography.headlineSmall)
                if(!idle)Button(onClick={if(state=="connecting"){socket?.cancel();finishCall()}else{enabled=false;updateMic();state="ending";send("end",true)}},colors=ButtonDefaults.buttonColors(containerColor=Color(0xffb52c40))){Text("Завершить")}
            }
            if(error.isNotEmpty())Text(error,color=MaterialTheme.colorScheme.error)
            if(idle){
                Row {
                    TextButton({page=""}){Text("Набор")};TextButton({page="settings"}){Text("Настройки")};TextButton({page="history"}){Text("История")}
                }
                Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    when(page){
                        "settings"->{
                            Text("Только доверенный сервер: ключи передаются на время звонка. Auto отправляет текст в ElevenLabs при сбое локального голоса.")
                            Row {for(v in listOf("local","auto","cloud"))FilterChip(cfg["provider"]==v,{cfg["provider"]=v},{Text(v)})}
                            fields.forEach { (k,label)->OutlinedTextField(cfg[k].orEmpty(),{cfg[k]=it.trimStart()},Modifier.fillMaxWidth(),label={Text(label)},singleLine=true,visualTransformation=if(k in listOf("auth","token","local","deepgram","openai","eleven"))PasswordVisualTransformation() else VisualTransformation.None) }
                            Button({vault.save("config",JSONObject(cfg.toMap()).toString());page="";error=""}){Text("Сохранить")}
                        }
                        "history"->{TextButton({history="";vault.save("history",history)}){Text("Очистить историю")};Text(history.ifEmpty {"Нет разговоров"})}
                        else->{
                            OutlinedTextField(number,{number=it.trim()},Modifier.fillMaxWidth(),label={Text("Телефон в формате +1…")},singleLine=true)
                            Row {Checkbox(record,{record=it});Text("Запись в Twilio с согласия участников")}
                            Row {Checkbox(summary,{summary=it});Text("Итоги через OpenAI")}
                            Text("Платный звонок. Сообщи собеседнику о переводе и синтезе голоса. Не для экстренных вызовов и голосовой авторизации.")
                            Button({mode="text";dial(number,record,summary);record=false;keys=false},Modifier.fillMaxWidth()){Text("Позвонить с субтитрами")}
                        }
                    }
                }
            } else if(live){
                Row {for((v,label) in mapOf("text" to "Субтитры","voice" to "Голос","ivr" to "IVR"))FilterChip(mode==v,{enabled=false;updateMic();send("mode",v);keys=v=="ivr"},{Text(label)})}
                Row {
                    TextButton({keys=!keys}){Text(if(keys)"Скрыть" else "123 #")}
                    for(bt in listOf(true,false))TextButton({error=if(audio?.route(bt)==true)"" else "Выход недоступен"}){Text(if(bt)"Buds" else "Динамик")}
                }
                if(mode!="text")Button({if(enabled){enabled=false;updateMic()}else request.launch(Manifest.permission.RECORD_AUDIO)}){Text((if(enabled)"Выключить" else "Включить")+if(mode=="ivr")" микрофон напрямую" else " перевод с микрофона")}
                if(keys)for(row in "123456789*0#".chunked(3))Row {for(ch in row)OutlinedButton({send("key",ch.toString())},Modifier.weight(1f)){Text(ch.toString())}}
                LazyColumn(Modifier.weight(1f),reverseLayout=true){
                    item {Text(partial)}
                    items(log.asReversed()){line->Column(Modifier.padding(vertical=8.dp)){Text(line.first);Text(line.second,fontSize=22.sp,lineHeight=27.sp,color=MaterialTheme.colorScheme.primary)}}
                }
                if(mode!="ivr" && !keys){
                    LazyRow {items(("Повторите, пожалуйста|Одну минуту|Спасибо|"+cfg["presets"]).split('|').filter{it.isNotBlank()}){v->AssistChip({text=v;lang="ru"},{Text(v)})}}
                    OutlinedTextField(text,{text=it.take(1000)},Modifier.fillMaxWidth(),label={Text("Type to Speak")},maxLines=3)
                    Row {TextButton({lang=if(lang=="ru")"en" else "ru"}){Text(lang.uppercase())};Button({socket?.send(JSONObject().put("text",text).put("lang",lang).toString());text=""},enabled=text.isNotBlank()){Text("Озвучить")}}
                }
            }
        }
    }
}
