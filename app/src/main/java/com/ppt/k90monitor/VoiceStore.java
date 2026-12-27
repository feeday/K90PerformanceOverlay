package com.ppt.k90monitor;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Encrypted private preferences. Credentials never appear in intents, logs or APK exports. */
final class VoiceStore {
    private static final String ALIAS = "k90_voice_aes_v1";
    static final String REVISION = "voice_revision";
    static SharedPreferences prefs(Context context) {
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

    private static String decrypt(SharedPreferences p, String prefix) throws Exception {
        Cipher aes = Cipher.getInstance("AES/GCM/NoPadding");
        aes.init(Cipher.DECRYPT_MODE, key(false),
                new GCMParameterSpec(128, Base64.getDecoder().decode(p.getString(prefix + "iv", ""))));
        // The original unprefixed config has no associated data. Preserve compatibility with 7.2.
        if (!prefix.isEmpty()) aes.updateAAD(prefix.getBytes(StandardCharsets.UTF_8));
        byte[] decoded = aes.doFinal(Base64.getDecoder().decode(p.getString(prefix + "data", "")));
        return new String(decoded, StandardCharsets.UTF_8);
    }

    private static void encrypt(SharedPreferences.Editor editor, String prefix, String value) throws Exception {
        Cipher aes = Cipher.getInstance("AES/GCM/NoPadding");
        aes.init(Cipher.ENCRYPT_MODE, key(true));
        if (!prefix.isEmpty()) aes.updateAAD(prefix.getBytes(StandardCharsets.UTF_8));
        byte[] data = aes.doFinal(value.getBytes(StandardCharsets.UTF_8));
        editor.putString(prefix + "iv", Base64.getEncoder().encodeToString(aes.getIV()))
                .putString(prefix + "data", Base64.getEncoder().encodeToString(data));
    }

    static synchronized VoiceProfile load(Context context) throws Exception {
        SharedPreferences p = prefs(context);
        if (!p.contains("data")) return new VoiceProfile();
        return new VoiceProfile(new JSONObject(decrypt(p, "")));
    }

    private static SharedPreferences.Editor change(SharedPreferences p) {
        return p.edit().putLong(REVISION, p.getLong(REVISION, 0) + 1);
    }

    static synchronized void save(Context context, VoiceProfile profile) throws Exception {
        profile.validate();
        SharedPreferences.Editor editor = change(prefs(context));
        encrypt(editor, "", profile.json().toString());
        if (!editor.commit()) throw new IllegalStateException();
    }

    // Keep history separate by chat endpoint and account. Voice or model changes do not erase it.
    static String scope(VoiceProfile profile) throws Exception {
        byte[] id = (profile.chatURL() + "\n" + profile.key).getBytes(StandardCharsets.UTF_8);
        return "chat." + Base64.getUrlEncoder().withoutPadding()
                .encodeToString(MessageDigest.getInstance("SHA-256").digest(id)) + ".";
    }

    static synchronized Memory memory(Context context, VoiceProfile profile) throws Exception {
        return new Memory(prefs(context), scope(profile));
    }

    static final class Memory implements ChatHistory.Store {
        private final SharedPreferences p;
        private final String prefix;
        private final long revision;

        private Memory(SharedPreferences p, String prefix) {
            this.p = p;
            this.prefix = prefix;
            revision = p.getLong(REVISION, 0);
        }

        private void checkCurrent() {
            if (revision != p.getLong(REVISION, 0) || !p.contains("data"))
                throw new IllegalStateException("配置或对话已变化");
        }

        @Override public ChatHistory read() throws Exception {
            synchronized (VoiceStore.class) {
                checkCurrent();
                return p.contains(prefix + "data") ? ChatHistory.decode(decrypt(p, prefix)) : new ChatHistory();
            }
        }

        @Override public void write(ChatHistory history) throws Exception {
            synchronized (VoiceStore.class) {
                checkCurrent();
                SharedPreferences.Editor editor = p.edit();
                encrypt(editor, prefix, history.encode());
                if (!editor.commit()) throw new IllegalStateException();
            }
        }

        // Manual import/clear invalidates pending turns so late replies cannot undo the change.
        void replace(ChatHistory history) throws Exception {
            synchronized (VoiceStore.class) {
                checkCurrent();
                SharedPreferences.Editor editor = change(p);
                if (history.size() == 0) editor.remove(prefix + "iv").remove(prefix + "data");
                else encrypt(editor, prefix, history.encode());
                if (!editor.commit()) throw new IllegalStateException();
            }
        }
    }

    static synchronized void clear(Context context) {
        change(prefs(context)).clear().apply();
        try {
            KeyStore store = KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            store.deleteEntry(ALIAS);
        } catch (Exception ignored) { }
    }
}
