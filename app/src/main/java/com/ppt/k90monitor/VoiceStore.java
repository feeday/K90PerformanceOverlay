package com.ppt.k90monitor;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Encrypted private preferences. Credentials never appear in intents, logs or APK exports. */
final class VoiceStore {
    private static final String ALIAS = "k90_voice_aes_v1";
    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("assistant_private", Context.MODE_PRIVATE);
    }
    static boolean configured(Context context) { return prefs(context).contains("data"); }

    private static SecretKey key(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(ALIAS)) return (SecretKey) store.getKey(ALIAS, null);
        if (!create) throw new IllegalStateException();
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setKeySize(256)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }

    static synchronized VoiceProfile load(Context context) throws Exception {
        SharedPreferences p = prefs(context);
        if (!p.contains("data")) return new VoiceProfile();
        Cipher aes = Cipher.getInstance("AES/GCM/NoPadding");
        aes.init(Cipher.DECRYPT_MODE, key(false),
                new GCMParameterSpec(128, Base64.getDecoder().decode(p.getString("iv", ""))));
        byte[] decoded = aes.doFinal(Base64.getDecoder().decode(p.getString("data", "")));
        return new VoiceProfile(new JSONObject(new String(decoded, StandardCharsets.UTF_8)));
    }

    static synchronized void save(Context context, VoiceProfile profile) throws Exception {
        profile.validate();
        Cipher aes = Cipher.getInstance("AES/GCM/NoPadding");
        aes.init(Cipher.ENCRYPT_MODE, key(true));
        byte[] data = aes.doFinal(profile.json().toString().getBytes(StandardCharsets.UTF_8));
        if (!prefs(context).edit().putString("iv", Base64.getEncoder().encodeToString(aes.getIV()))
                .putString("data", Base64.getEncoder().encodeToString(data)).commit()) throw new IllegalStateException();
    }

    static synchronized void clear(Context context) {
        prefs(context).edit().clear().apply();
        try {
            KeyStore store = KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            store.deleteEntry(ALIAS);
        } catch (Exception ignored) { }
    }
}
