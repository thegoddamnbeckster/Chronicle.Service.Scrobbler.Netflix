package com.chronicle.netflixprobe;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.speech.tts.SynthesisCallback;
import android.speech.tts.SynthesisRequest;
import android.speech.tts.TextToSpeech;
import android.speech.tts.TextToSpeechService;
import android.speech.tts.UtteranceProgressListener;
import android.util.Log;
import android.view.accessibility.AccessibilityManager;
import java.io.File;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Test speech engine. Netflix text is logged; it is silenced only when no real screen
 *  reader is on. All other speech is forwarded to Google's engine. Text from other
 *  callers is never logged. */
public class Tts extends TextToSpeechService {
    private static final String TAG = "NfProbeTts";
    private static final String REAL_ENGINE = "com.google.android.tts";
    private static final Object FAILED = new Object();
    private static final Object DONE = new Object();

    private final CountDownLatch ready = new CountDownLatch(1);
    private final LinkedBlockingQueue<Object> audio = new LinkedBlockingQueue<>();
    private volatile boolean engineOk;
    private volatile String current = "";
    private TextToSpeech real;
    private int sequence;

    private static final class Format {
        final int rate, encoding, channels;
        Format(int r, int e, int c) { rate = r; encoding = e; channels = c; }
    }

    @Override public void onCreate() {
        super.onCreate();
        real = new TextToSpeech(this, status -> {
            engineOk = status == TextToSpeech.SUCCESS;
            ready.countDown();
        }, REAL_ENGINE);
        real.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) { }
            @Override public void onBeginSynthesis(String id, int r, int e, int c) {
                if (id.equals(current)) audio.add(new Format(r, e, c));
            }
            @Override public void onAudioAvailable(String id, byte[] chunk) {
                if (id.equals(current)) audio.add(chunk.clone());
            }
            @Override public void onDone(String id) { if (id.equals(current)) audio.add(DONE); }
            @Override public void onError(String id) { if (id.equals(current)) audio.add(FAILED); }
        });
    }

    @Override public void onDestroy() {
        if (real != null) real.shutdown();
        super.onDestroy();
    }

    @Override protected void onSynthesizeText(SynthesisRequest request, SynthesisCallback callback) {
        String[] callers = getPackageManager().getPackagesForUid(request.getCallerUid());
        boolean netflix = callers != null
                && Arrays.asList(callers).contains("com.netflix.ninja");
        boolean speak = !netflix || realScreenReaderOn();
        if (netflix) {
            String text = String.valueOf(request.getCharSequenceText());
            Log.i(TAG, "netflix" + (speak ? " (spoken): " : ": ")
                    + (text.length() > 3500 ? text.substring(0, 3500) : text));
        } else {
            Log.i(TAG, "other caller (text not logged)");
        }
        if (speak) forward(request, callback); else silence(callback);
    }

    /** True when any spoken-feedback accessibility service other than ours is enabled. */
    private boolean realScreenReaderOn() {
        AccessibilityManager manager = getSystemService(AccessibilityManager.class);
        for (AccessibilityServiceInfo info : manager.getEnabledAccessibilityServiceList(
                AccessibilityServiceInfo.FEEDBACK_SPOKEN)) {
            if (!info.getId().startsWith(getPackageName() + "/")) return true;
        }
        return false;
    }

    private void silence(SynthesisCallback callback) {
        callback.start(16000, android.media.AudioFormat.ENCODING_PCM_16BIT, 1);
        byte[] quiet = new byte[640]; // 20 ms
        callback.audioAvailable(quiet, 0, quiet.length);
        callback.done();
    }

    private void forward(SynthesisRequest request, SynthesisCallback callback) {
        File scratch = new File(getCacheDir(), "forward.wav");
        try {
            if (!ready.await(5, TimeUnit.SECONDS) || !engineOk) { callback.error(); return; }
            audio.clear();
            current = "f" + (++sequence);
            real.setLanguage(locale(request.getLanguage(), request.getCountry()));
            real.setSpeechRate(request.getSpeechRate() / 100f);
            real.setPitch(request.getPitch() / 100f);
            if (real.synthesizeToFile(request.getCharSequenceText(), new Bundle(), scratch,
                    current) != TextToSpeech.SUCCESS) { callback.error(); return; }
            boolean started = false;
            while (true) {
                Object next = audio.poll(15, TimeUnit.SECONDS);
                if (next == null || next == FAILED) { real.stop(); callback.error(); return; }
                if (next == DONE) break;
                if (next instanceof Format) {
                    Format f = (Format) next;
                    callback.start(f.rate, f.encoding, f.channels);
                    started = true;
                    continue;
                }
                byte[] chunk = (byte[]) next;
                int max = callback.getMaxBufferSize();
                for (int at = 0; at < chunk.length; at += max) {
                    if (callback.audioAvailable(chunk, at, Math.min(max, chunk.length - at))
                            != TextToSpeech.SUCCESS) { real.stop(); return; }
                }
            }
            if (started) callback.done(); else callback.error();
            Log.i(TAG, "forwarded to real engine: " + (started ? "audio returned" : "no audio"));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            callback.error();
        } finally {
            scratch.delete();
        }
    }

    /** The framework passes ISO 639-2 / ISO 3166 alpha-3 codes. */
    private static Locale locale(String language3, String country3) {
        for (Locale l : Locale.getAvailableLocales()) {
            try {
                if (l.getISO3Language().equals(language3)
                        && l.getISO3Country().equals(country3)) return l;
            } catch (java.util.MissingResourceException ignored) { }
        }
        for (Locale l : Locale.getAvailableLocales()) {
            try { if (l.getISO3Language().equals(language3)) return new Locale(l.getLanguage()); }
            catch (java.util.MissingResourceException ignored) { }
        }
        return Locale.US;
    }

    @Override protected int onIsLanguageAvailable(String lang, String country, String variant) {
        return TextToSpeech.LANG_COUNTRY_AVAILABLE;
    }

    @Override protected int onLoadLanguage(String lang, String country, String variant) {
        return TextToSpeech.LANG_COUNTRY_AVAILABLE;
    }

    @Override protected String[] onGetLanguage() {
        return new String[] { "eng", "USA", "" };
    }

    @Override protected void onStop() {
        audio.add(FAILED);
    }
}
