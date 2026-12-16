package dev.guber.relay

import android.content.Context
import android.media.*
import android.os.Binder
import kotlin.system.exitProcess

/** Shizuku v13 UserService. No network, disk, telephone controls or auto-start. */
class SimAudio(context:Context):ISimAudio.Stub() {
    private val owner=context.applicationInfo.uid
    private val audio=context.createPackageContext("com.android.shell",0).getSystemService(AudioManager::class.java)
    private var incoming:AudioRecord?=null
    private var outgoing:AudioRecord?=null
    private var player:AudioTrack?=null
    private var quietUntil=0L
    private fun <T> asService(block:()->T):T {
        require(Binder.getCallingUid()==owner)
        val id=Binder.clearCallingIdentity()
        return try {block()} finally { Binder.restoreCallingIdentity(id) }
    }
    private fun available()=AudioManager::class.java.getMethod("isPstnCallAudioInterceptable").invoke(audio)==true
    private fun format(mask:Int)=AudioFormat.Builder().setSampleRate(16000)
        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(mask).build()
    private fun active(){check(audio.mode==AudioManager.MODE_IN_CALL){"SIM call inactive"}}
    override fun probe()=asService {
        val api=AudioManager::class.java
        api.getMethod("getCallDownlinkExtractionAudioRecord",AudioFormat::class.java)
        api.getMethod("getCallUplinkInjectionAudioTrack",AudioFormat::class.java)
        "UID ${android.os.Process.myUid()} · PSTN ${available()} · mode ${audio.mode}"
    }
    @Synchronized override fun open(voice:Boolean)=asService {
        active();check(available());release()
        try {
            val mono=format(AudioFormat.CHANNEL_IN_MONO)
            incoming=AudioManager::class.java.getMethod("getCallDownlinkExtractionAudioRecord",AudioFormat::class.java)
                .invoke(audio,mono) as AudioRecord
            if(voice) outgoing=AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.VOICE_UPLINK)
                .setAudioFormat(mono).setBufferSizeInBytes(maxOf(6400,AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT))).build()
            for (rec in listOfNotNull(incoming,outgoing)) {
                rec.startRecording();check(rec.recordingState==AudioRecord.RECORDSTATE_RECORDING)
            }
        } catch(e:SecurityException){ release();throw e }
        catch(e:Exception){ release();throw IllegalStateException(e.javaClass.simpleName) }
    }
    @Synchronized override fun read(mic:Boolean):ByteArray=asService {
        active()
        val rec=checkNotNull(if(mic) outgoing else incoming)
        val b=ByteArray(640)
        val n=rec.read(b,0,b.size,AudioRecord.READ_NON_BLOCKING)
        check(n>=0)
        if(mic && android.os.SystemClock.elapsedRealtime()<quietUntil)b.fill(0)
        b.copyOf(n)
    }
    @Synchronized override fun play(pcm:ByteArray):Int=asService {
        active();check(incoming!=null && pcm.size in 2..4096 && pcm.size%2==0)
        val track=player ?: (AudioManager::class.java.getMethod("getCallUplinkInjectionAudioTrack",AudioFormat::class.java)
            .invoke(audio,format(AudioFormat.CHANNEL_OUT_MONO)) as AudioTrack).also {player=it;it.play()}
        quietUntil=android.os.SystemClock.elapsedRealtime()+550
        track.write(pcm,0,pcm.size,AudioTrack.WRITE_NON_BLOCKING)
    }
    private fun release(){
        listOfNotNull(incoming,outgoing).forEach { runCatching {it.stop()};it.release() }
        incoming=null;outgoing=null
        player?.let { runCatching {it.pause();it.flush()};it.release() };player=null
    }
    @Synchronized override fun closeAudio()=asService {release()}
    @Synchronized override fun destroy(){release();exitProcess(0)}
}
