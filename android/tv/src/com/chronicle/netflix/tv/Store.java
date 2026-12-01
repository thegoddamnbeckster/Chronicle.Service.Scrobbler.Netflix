package com.chronicle.netflix.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import com.chronicle.netflix.core.Account;
import com.chronicle.netflix.core.Clock;
import com.chronicle.netflix.core.Watched;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** What the app keeps: the Chronicle address, the device key (encrypted with a key that
 *  never leaves the Android keystore), whether the TV was set up, and its "watched at"
 *  setting. No password. */
final class Store implements Account, Clock {
    private static final String ALIAS = "chronicle-api-key";
    private final Context context;
    private final SharedPreferences saved;
    private volatile String key;
    private volatile boolean keyRead;

    Store(Context context) {
        this.context = context;
        saved = context.getSharedPreferences("chronicle", Context.MODE_PRIVATE);
    }

    @Override public String address() { return saved.getString("address", null); }

    @Override public synchronized String apiKey() {
        if (!keyRead) {
            String sealed = saved.getString("key", null);
            try {
                key = sealed == null ? null : open(sealed);
            } catch (GeneralSecurityException | IOException | IllegalArgumentException e) {
                key = null; // unreadable: the user signs in again
            }
            keyRead = true;
        }
        return key;
    }

    /** Stores a new pairing. Throws if the key cannot be encrypted; nothing is kept. */
    synchronized void register(String address, String apiKey)
            throws GeneralSecurityException, IOException {
        String sealed = seal(apiKey);
        saved.edit().putString("address", address).putString("key", sealed)
                .putBoolean("rejected", false).commit();
        key = apiKey;
        keyRead = true;
    }

    @Override public String deviceName() {
        String name = Settings.Global.getString(context.getContentResolver(), "device_name");
        return name == null || name.trim().isEmpty() ? Build.MODEL : name.trim();
    }

    @Override public int watchedPercent() {
        return Watched.clamp(saved.getInt("watched", Watched.DEFAULT));
    }

    void watchedPercent(int percent) {
        saved.edit().putInt("watched", Watched.clamp(percent)).apply();
    }

    @Override public boolean rejected() { return saved.getBoolean("rejected", false); }

    @Override public void rejected(boolean rejected) {
        saved.edit().putBoolean("rejected", rejected).apply();
    }

    @Override public void sent(long wall) { saved.edit().putLong("sent", wall).apply(); }

    /** When a report last reached Chronicle, or 0. */
    long lastSent() { return saved.getLong("sent", 0); }

    boolean setUp() { return saved.getBoolean("setUp", false); }

    void setUp(boolean done) { saved.edit().putBoolean("setUp", done).apply(); }

    /** The speech engine in use before setup, or "". */
    String previousEngine() { return saved.getString("engine", ""); }

    void previousEngine(String engine) { saved.edit().putString("engine", engine).apply(); }

    @Override public long wall() { return System.currentTimeMillis(); }

    @Override public long mono() { return SystemClock.elapsedRealtime(); }

    @Override public int boot() {
        return Settings.Global.getInt(context.getContentResolver(),
                Settings.Global.BOOT_COUNT, 0);
    }

    private static SecretKey secret() throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        java.security.Key existing = store.getKey(ALIAS, null);
        if (existing != null) return (SecretKey) existing;
        KeyGenerator generator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        return generator.generateKey();
    }

    private static String seal(String text) throws GeneralSecurityException, IOException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, secret());
        byte[] body = cipher.doFinal(text.getBytes("UTF-8"));
        return Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":"
                + Base64.encodeToString(body, Base64.NO_WRAP);
    }

    private static String open(String sealed) throws GeneralSecurityException, IOException {
        String[] parts = sealed.split(":");
        if (parts.length != 2) throw new IllegalArgumentException("damaged");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, secret(),
                new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
        return new String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), "UTF-8");
    }
}
