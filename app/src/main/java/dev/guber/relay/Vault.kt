package dev.guber.relay
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties.*
import android.util.Base64
import java.security.KeyStore
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec

class Vault(ctx:Context) {
    private val prefs=ctx.getSharedPreferences("private",Context.MODE_PRIVATE)
    private val key:SecretKey = (KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        .getKey("relay",null) as? SecretKey) ?: KeyGenerator.getInstance(KEY_ALGORITHM_AES,"AndroidKeyStore").run {
        init(KeyGenParameterSpec.Builder("relay",PURPOSE_ENCRYPT or PURPOSE_DECRYPT)
            .setBlockModes(BLOCK_MODE_GCM).setEncryptionPaddings(ENCRYPTION_PADDING_NONE).build())
        generateKey()
    }
    fun save(name:String,value:String){
        val c=Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE,key)
        c.updateAAD(name.toByteArray())
        prefs.edit().putString(name,Base64.encodeToString(c.iv+c.doFinal(value.toByteArray()),Base64.NO_WRAP)).apply()
    }
    fun load(name:String):String {
        val data=Base64.decode(prefs.getString(name,null)?:return "",Base64.NO_WRAP)
        val c=Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,data,0,12))
        c.updateAAD(name.toByteArray())
        return c.doFinal(data.copyOfRange(12,data.size)).decodeToString()
    }
}
