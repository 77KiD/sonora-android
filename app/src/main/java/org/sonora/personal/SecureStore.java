package org.sonora.personal;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import java.nio.charset.StandardCharsets;

/** Keeps reusable Spotify credentials encrypted with a device-bound Android Keystore key. */
final class SecureStore {
    private static final String ALIAS="sonora.spotify.v1";
    private final Context context;
    private final String preferenceName;
    SecureStore(Context context) { this(context,"account"); }
    SecureStore(Context context,String preferenceName) { this.context=context.getApplicationContext();this.preferenceName=preferenceName; }
    private SecretKey key() throws Exception {
        KeyStore store=KeyStore.getInstance("AndroidKeyStore"); store.load(null);
        if(store.containsAlias(ALIAS)) return (SecretKey)store.getKey(ALIAS,null);
        KeyGenerator generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }
    void save(String text) throws Exception {
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE,key());
        boolean saved=context.getSharedPreferences(preferenceName,0).edit()
            .putString("iv",Base64.encodeToString(c.getIV(),Base64.NO_WRAP))
            .putString("data",Base64.encodeToString(c.doFinal(text.getBytes(StandardCharsets.UTF_8)),Base64.NO_WRAP)).commit();
        if(!saved)throw new java.io.IOException("Credential storage failed");
    }
    String read() throws Exception {
        var prefs=context.getSharedPreferences(preferenceName,0);
        String data=prefs.getString("data",null),iv=prefs.getString("iv",null);
        if(data==null||iv==null) return null;
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,Base64.decode(iv,Base64.NO_WRAP)));
        return new String(c.doFinal(Base64.decode(data,Base64.NO_WRAP)),StandardCharsets.UTF_8);
    }
    void clear() { context.getSharedPreferences(preferenceName,0).edit().clear().commit(); }
}
