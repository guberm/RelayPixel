package dev.guber.relay
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.*
import android.media.audiofx.AcousticEchoCanceler
import java.util.concurrent.ArrayBlockingQueue
import kotlin.concurrent.thread

class Sound(private val ctx:Context, val warn:(String)->Unit){
    private val manager=ctx.getSystemService(AudioManager::class.java)
    private val buffer=ArrayBlockingQueue<ByteArray>(16)
    @Volatile private var active=false
    @Volatile private var capture=0
    private var playback:Thread?=null
    fun start(){
        active=true
        manager.mode=AudioManager.MODE_IN_COMMUNICATION
        playback=thread {
            val out=AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(16000).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(maxOf(3200,AudioTrack.getMinBufferSize(16000,4,2))).build()
            try {
                out.play()
                while(active){val b=buffer.take();out.write(b,0,b.size)}
            } catch(_:InterruptedException){} finally {out.release()}
        }
    }
    fun route(bt:Boolean):Boolean {
        val types=if(bt) setOf(AudioDeviceInfo.TYPE_BLE_HEADSET,AudioDeviceInfo.TYPE_BLUETOOTH_SCO) else setOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        val device=manager.availableCommunicationDevices.firstOrNull { it.type in types }?:return false
        return manager.setCommunicationDevice(device)
    }
    fun play(b:ByteArray){if(!buffer.offer(b)){buffer.poll();buffer.offer(b)}}
    fun input(on:Boolean,send:(ByteArray)->Unit){
        val id=++capture
        if(!on)return
        thread {
            if(ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){warn(ctx.getString(R.string.no_mic));return@thread}
            runCatching {
                val rec=AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION,16000,AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,maxOf(3200,AudioRecord.getMinBufferSize(16000,16,2)))
                val aec=if(AcousticEchoCanceler.isAvailable())AcousticEchoCanceler.create(rec.audioSessionId) else null
                try {
                    aec?.enabled=true
                    rec.startRecording()
                    val b=ByteArray(640)
                    while(active && id==capture){
                        check(rec.read(b,0,b.size)==b.size)
                        if(active && id==capture)send(b)
                    }
                } finally {aec?.release();rec.release()}
            }.onFailure {if(active && id==capture)warn(ctx.getString(R.string.mic_error))}
        }
    }
    fun stop(){
        active=false;capture++;playback?.interrupt();buffer.clear()
        manager.clearCommunicationDevice();manager.mode=AudioManager.MODE_NORMAL
    }
}