package com.chronicle.netflix.tv;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.AudioFormat;
import android.os.Bundle;
import android.speech.tts.SynthesisCallback;
import android.speech.tts.SynthesisRequest;
import android.speech.tts.TextToSpeech;
import android.speech.tts.TextToSpeechService;
import android.speech.tts.UtteranceProgressListener;
import android.view.accessibility.AccessibilityManager;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** The speech engine. Netflix's phrases go to the tracker and are neither logged nor kept.
 *  They are answered with silence unless a real screen reader is on. All other speech is
 *  passed, unread, to the engine that was in use before, through a cache file that is
 *  deleted as soon as it has been played. */
public class Speech extends TextToSpeechService {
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
        Hub.get(this);
        String engine = previousEngine();
        if (engine == null) {
            ready.countDown(); // no other engine: never create one that would call back here
            return;
        }
        real = new TextToSpeech(this, status -> {
            engineOk = status == TextToSpeech.SUCCESS;
            ready.countDown();
        }, engine);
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

    /** The engine in use before setup if it is still installed, otherwise a system engine;
     *  null if there is no other engine at all. Never this app. */
    private String previousEngine() {
        Intent intent = new Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE);
        List<String> installed = new ArrayList<>();
        for (ResolveInfo r : getPackageManager().queryIntentServices(intent, 0))
            installed.add(r.serviceInfo.packageName);
        installed.remove(getPackageName());
        String saved = Hub.get(this).store.previousEngine();
        if (installed.contains(saved)) return saved;
        for (ResolveInfo r : getPackageManager().queryIntentServices(intent,
                PackageManager.MATCH_SYSTEM_ONLY)) {
            if (installed.contains(r.serviceInfo.packageName)) return r.serviceInfo.packageName;
        }
        return installed.isEmpty() ? null : installed.get(0);
    }

    @Override public void onDestroy() {
        if (real != null) real.shutdown();
        super.onDestroy();
    }

    @Override protected void onSynthesizeText(SynthesisRequest request, SynthesisCallback callback) {
        if (request.getCallerUid() == android.os.Process.myUid()) {
            callback.error(); // the other engine fell back to this one: do not go in circles
            return;
        }
        String[] callers = getPackageManager().getPackagesForUid(request.getCallerUid());
        boolean netflix = callers != null && Arrays.asList(callers).contains(Setup.NETFLIX);
        if (netflix) Hub.get(this).phrase(request.getCharSequenceText());
        if (!netflix || realScreenReaderOn()) forward(request, callback);
        else silence(callback);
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
        callback.start(16000, AudioFormat.ENCODING_PCM_16BIT, 1);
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
