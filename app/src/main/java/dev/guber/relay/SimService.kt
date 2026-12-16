package dev.guber.relay

import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.media.AudioManager
import android.os.*
import android.provider.Settings
import android.view.*
import android.widget.ImageButton
import android.widget.ImageView
import androidx.compose.runtime.*
import okhttp3.*
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import rikka.shizuku.Shizuku
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.concurrent.thread

object SimUi {
    var running by mutableStateOf(false)
    var live by mutableStateOf(false)
    var waiting by mutableStateOf(false)
    var auto by mutableStateOf(false)
    var status by mutableStateOf("")
    var caption by mutableStateOf("")
    private var reference=java.lang.ref.WeakReference<SimService>(null)
    var instance:SimService?
        get()=reference.get()
        set(value){ reference=java.lang.ref.WeakReference(value) }
    fun authorized()=runCatching {Shizuku.pingBinder() && Shizuku.checkSelfPermission()==PackageManager.PERMISSION_GRANTED}.getOrDefault(false)
    fun args(ctx:Context)=Shizuku.UserServiceArgs(ComponentName(ctx,SimAudio::class.java))
        .daemon(false).version(4).processNameSuffix("relay_sim")
}

class SimService:Service(),ServiceConnection {
    private val handler=Handler(Looper.getMainLooper())
    private val am by lazy {getSystemService(AudioManager::class.java)}
    private val nm by lazy {getSystemService(NotificationManager::class.java)}
    private val wm by lazy {getSystemService(WindowManager::class.java)}
    private val client=OkHttpClient.Builder().pingInterval(8,TimeUnit.SECONDS).followRedirects(false).build()
    private val args by lazy {SimUi.args(this)}
    private var overlay:ImageButton?=null
    private var touchDownX=0f
    private var touchDownY=0f
    private var touchStartX=0
    private var touchStartY=0
    private var dragged=false
    private val touchSlop by lazy {ViewConfiguration.get(this).scaledTouchSlop}
    @Volatile private var remote:ISimAudio?=null
    private var voice=false
    private var myLang="ru"
    private var otherLang="en"
    private var bound=false
    private var auto=false
    private var deadline=0L
    var paused by mutableStateOf(false)
        private set
    @Volatile private var socket:WebSocket?=null
    private val watcher=object:Runnable {
        override fun run(){
            if(!SimUi.running)return
            if(!nm.areNotificationsEnabled()){stop(R.string.sim_end);return}
            if(!paused && !SimUi.live && deadline>0 && SystemClock.elapsedRealtime()>deadline){
                deadline=0
                fail(R.string.sim_fail)
            }
            handler.postDelayed(this,400)
        }
    }
    private val changes=AudioManager.OnModeChangedListener { mode ->
        if(!SimUi.running)return@OnModeChangedListener
        if(floatingVisible(mode,Settings.canDrawOverlays(this)))showOverlay() else hideOverlay()
        if(mode==AudioManager.MODE_IN_CALL)enterCall() else leaveCall()
    }
    override fun onBind(intent:Intent):IBinder?=null
    private fun notification():Notification {
        val flags=PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open=PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),flags)
        val end=PendingIntent.getService(this,1,Intent(this,SimService::class.java).setAction("stop"),flags)
        return Notification.Builder(this,"sim").setSmallIcon(R.drawable.relay_mark)
            .setContentTitle(getString(R.string.app_name)+" · SIM").setContentText(SimUi.status).setContentIntent(open)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setOngoing(true)
            .addAction(Notification.Action.Builder(null,getString(R.string.sim_stop),end).build()).build()
    }
    private fun showStatus(message:String){
        SimUi.status=message
        updateOverlay()
        nm.notify(42,notification())
    }
    private fun showOverlay(){
        if(!SimUi.running || !floatingVisible(am.mode,Settings.canDrawOverlays(this)))return
        if(overlay==null){
            val metrics=resources.displayMetrics
            val size=(56*metrics.density).toInt()
            val stored=Vault(this)
            val startX=stored.load("fab_x").toIntOrNull() ?: (metrics.widthPixels-size)
            val startY=stored.load("fab_y").toIntOrNull() ?: ((metrics.heightPixels-size)/2)
            val (posX,posY)=fabPosition(startX,startY,metrics.widthPixels,metrics.heightPixels,size)
            val params=WindowManager.LayoutParams(size,size,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_SECURE,PixelFormat.TRANSLUCENT)
            params.gravity=Gravity.TOP or Gravity.START
            params.x=posX;params.y=posY
            val b=ImageButton(this).apply {
                setImageResource(R.drawable.relay_mark)
                scaleType=ImageView.ScaleType.FIT_CENTER
                setPadding(size/5,size/5,size/5,size/5)
                setOnClickListener {toggle()}
                setOnTouchListener {view,event->
                    when(event.actionMasked){
                        MotionEvent.ACTION_DOWN->{
                            touchDownX=event.rawX;touchDownY=event.rawY
                            touchStartX=params.x;touchStartY=params.y
                            dragged=false;true
                        }
                        MotionEvent.ACTION_MOVE->{
                            val dx=event.rawX-touchDownX;val dy=event.rawY-touchDownY
                            if(!dragged && (abs(dx)>touchSlop || abs(dy)>touchSlop))dragged=true
                            if(dragged){
                                val screen=resources.displayMetrics
                                val (x,y)=fabPosition(touchStartX+dx.toInt(),touchStartY+dy.toInt(),
                                    screen.widthPixels,screen.heightPixels,size)
                                params.x=x;params.y=y
                                runCatching {wm.updateViewLayout(view,params)}
                            }
                            true
                        }
                        MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL->{
                            if(dragged){
                                stored.save("fab_x",params.x.toString())
                                stored.save("fab_y",params.y.toString())
                                dragged=false
                            }else if(event.actionMasked==MotionEvent.ACTION_UP)view.performClick()
                            true
                        }
                        else->false
                    }
                }
            }
            runCatching {wm.addView(b,params);overlay=b}
        }
        updateOverlay()
    }
    private fun hideOverlay(){
        hideOverlay()
        overlay=null
    }
    private fun updateOverlay(){
        overlay?.let {b->
            val active=SimUi.live && !paused
            b.setBackgroundResource(if(active) R.drawable.relay_fab else R.drawable.relay_fab_paused)
            b.contentDescription=getString(if(active) R.string.sim_pause else R.string.sim_resume)
            b.alpha=1f
        }
    }
    private fun bind(){
        if(bound)return
        try {bound=true;Shizuku.bindUserService(args,this)}
        catch(e:Exception){bound=false;fail(R.string.sim_fail,e.javaClass.simpleName)}
    }
    private fun enterCall(){
        if(!SimUi.running || paused)return
        SimUi.waiting=false
        if(!simAllowed(am.mode,SimUi.authorized())){
            paused=true;showStatus(getString(R.string.sim_missing));return
        }
        deadline=SystemClock.elapsedRealtime()+20000
        if(remote==null)bind() else connect()
    }
    private fun leaveCall(){
        if(!SimUi.running)return
        hideOverlay()
        disconnect()
        paused=false
        deadline=0
        if(auto){
            SimUi.waiting=true;SimUi.caption=""
            showStatus(getString(R.string.sim_waiting))
        }else stop(R.string.sim_end)
    }
    private fun fail(reason:Int=R.string.sim_fail,detail:String=""){
        disconnect()
        deadline=0
        val message=(getString(reason)+" "+detail).trim()
        if(auto && SimUi.running && am.mode==AudioManager.MODE_IN_CALL){paused=true;showStatus(message)}
        else if(auto && SimUi.running){SimUi.waiting=true;showStatus(message)}
        else stop(reason,detail)
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        if(intent?.action!="start"){
            if(intent?.action=="stop")Vault(this).save("auto_start","0")
            stop(R.string.sim_end);return START_NOT_STICKY
        }
        if(SimUi.running)return START_NOT_STICKY
        voice=intent.getBooleanExtra("voice",true)
        myLang=intent.getStringExtra("my_lang") ?: "ru"
        otherLang=intent.getStringExtra("other_lang") ?: "en"
        auto=intent.getBooleanExtra("auto",false)
        SimUi.auto=auto
        nm.createNotificationChannel(NotificationChannel("sim",getString(R.string.app_name)+" SIM",NotificationManager.IMPORTANCE_LOW))
        SimUi.status=getString(if(auto)R.string.sim_waiting else R.string.connecting)
        try {
            startForeground(42,notification())
            check(autoWatchAllowed(SimUi.authorized(),nm.areNotificationsEnabled()))
            if(!auto)check(simAllowed(am.mode,SimUi.authorized()))
            SimUi.instance=this;SimUi.running=true;SimUi.caption="";SimUi.waiting=auto
            am.addOnModeChangedListener(mainExecutor,changes)
            handler.post(watcher)
            bind()
            if(auto){
                if(am.mode==AudioManager.MODE_IN_CALL){showOverlay();enterCall()}
            }else{showOverlay();deadline=SystemClock.elapsedRealtime()+20000}
        }catch(e:Exception){stop(R.string.sim_fail,e.javaClass.simpleName)}
        return START_NOT_STICKY
    }
    override fun onServiceConnected(name:ComponentName,binder:IBinder){
        if(!SimUi.running)return
        remote=ISimAudio.Stub.asInterface(binder)
        if(audioAllowed(am.mode,paused,SimUi.authorized(),SimUi.live))connect()
    }
    override fun onServiceDisconnected(name:ComponentName){ if(!SimUi.running)return; remote=null;bound=false;fail(R.string.sim_fail,"Shizuku") }
    fun toggle(){
        if(!SimUi.running || (!paused && !SimUi.live))return
        paused=!paused
        if(paused){disconnect();showStatus(getString(R.string.sim_resume))}else enterCall()
    }
    private fun connect(){
        try {
            check(simAllowed(am.mode,SimUi.authorized()))
            val data=JSONObject(Vault(this).load("config"))
            val cfg=data.keys().asSequence().associateWith {data.getString(it)}
            val host=cfg.getValue("host")
            require(host.matches(Regex("[a-zA-Z0-9.-]+")))
            val request=Request.Builder().url("wss://$host/sim").header("Authorization","Bearer "+cfg.getValue("token")).build()
            val payload=JSONObject(simConfig(cfg,voice,myLang,otherLang)).toString()
            deadline=SystemClock.elapsedRealtime()+20000
            showStatus(getString(R.string.connecting))
            socket=client.newWebSocket(request,object:WebSocketListener(){
                fun current(ws:WebSocket,action:()->Unit){handler.post {if(socket===ws)action()}}
                override fun onOpen(webSocket:WebSocket,response:Response){current(webSocket){webSocket.send(payload)}}
                override fun onMessage(webSocket:WebSocket,text:String){current(webSocket){
                    val d=runCatching {JSONObject(text)}.getOrNull()?:return@current fail(R.string.sim_fail)
                    when {
                        d.optString("state")=="live" && !SimUi.live -> begin(webSocket)
                        d.has("error") -> fail(R.string.sim_fail,d.optString("error").take(90))
                        d.has("partial") -> SimUi.caption=d.optString("partial")
                        d.has("translated") -> SimUi.caption=d.optString("original")+"\n"+d.optString("translated")
                        d.has("en") -> SimUi.caption=d.optString("en")+"\n"+d.optString("ru")
                    }
                }}
                override fun onMessage(webSocket:WebSocket,bytes:ByteString){
                    if(socket!==webSocket)return
                    try {
                        val audio=checkNotNull(remote)
                        var raw=bytes.toByteArray();require(raw.size in 2..4096 && raw.size%2==0)
                        val limit=SystemClock.elapsedRealtime()+600
                        while(raw.isNotEmpty() && socket===webSocket){
                            val n=audio.play(raw);check(n>=0 && SystemClock.elapsedRealtime()<limit)
                            if(n==0)Thread.sleep(5) else raw=raw.copyOfRange(n,raw.size)
                        }
                    }catch(e:Exception){current(webSocket){fail(R.string.sim_fail,"TX: "+e.javaClass.simpleName)}}
                }
                override fun onFailure(webSocket:WebSocket,t:Throwable,response:Response?){current(webSocket){fail(R.string.sim_fail,response?.code?.toString()?:t.javaClass.simpleName)}}
                override fun onClosing(webSocket:WebSocket,code:Int,reason:String){current(webSocket){fail(R.string.sim_end)}}
            })
        }catch(e:Exception){fail(R.string.sim_fail,e.javaClass.simpleName)}
    }
    private fun begin(ws:WebSocket){
        val audio=remote?:return stop(R.string.sim_fail)
        thread(name="relay-pcm") {
            try {
                if(socket!==ws)return@thread
                synchronized(audio){
                    if(socket!==ws)return@thread
                    audio.open(voice)
                }
                if(socket!==ws)return@thread
                handler.post {if(socket===ws){SimUi.live=true;SimUi.waiting=false;deadline=0;showStatus(getString(if(voice)R.string.sim_voice else R.string.sim_text))}}
                val frames=Array(if(voice)2 else 1){i->ByteArray(641).apply {this[0]=i.toByte()}}
                val offsets=IntArray(frames.size){1}
                var last=SystemClock.elapsedRealtime()
                while(socket===ws){
                    var idle=true
                    for(i in frames.indices){
                        val chunk=audio.read(i==1)
                        if(chunk.isEmpty())continue
                        idle=false
                        if(i==0)last=SystemClock.elapsedRealtime()
                        var pos=0
                        while(pos<chunk.size){
                            val count=minOf(641-offsets[i],chunk.size-pos)
                            chunk.copyInto(frames[i],offsets[i],pos,pos+count)
                            pos+=count;offsets[i]+=count
                            if(offsets[i]==641){
                                if(socket!==ws)return@thread
                                check(ws.queueSize()<64000 && ws.send(frames[i].toByteString()))
                                offsets[i]=1
                            }
                        }
                    }
                    check(SystemClock.elapsedRealtime()-last<5000)
                    if(idle)Thread.sleep(10)
                }
            }catch(e:Exception){handler.post {if(socket===ws)fail(R.string.sim_fail,"RX: "+e.javaClass.simpleName)}}
        }
    }
    fun speak(text:String,lang:String){if(SimUi.live)socket?.send(JSONObject().put("text",text).put("lang",lang).toString())}
    private fun disconnect(){
        val ws=socket;socket=null;SimUi.live=false
        ws?.cancel();remote?.let { audio->synchronized(audio){runCatching {audio.closeAudio()}} }
    }
    fun stop(reason:Int=R.string.sim_end,detail:String=""){
        SimUi.status=(getString(reason)+" "+detail).trim()
        SimUi.running=false;SimUi.waiting=false;SimUi.auto=false;disconnect();stopSelf()
    }
    override fun onDestroy(){
        handler.removeCallbacksAndMessages(null)
        runCatching {am.removeOnModeChangedListener(changes)}
        SimUi.running=false;SimUi.waiting=false;SimUi.auto=false;SimUi.instance=null;SimUi.caption=""
        disconnect()
        if(bound)runCatching {Shizuku.unbindUserService(args,this,true)}
        overlay?.let {runCatching {wm.removeView(it)}}
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}