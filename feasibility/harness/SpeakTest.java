package com.chronicle.netflixprobe;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import java.io.File;

/** Asks one engine to synthesize a sentence to a file (nothing is played) and reports
 *  how much audio came back and how loud it was. */
public class SpeakTest extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        final Context app = context.getApplicationContext();
        final PendingResult pending = goAsync();
        final String engine = intent.getStringExtra("engine");
        final File file = new File(app.getCacheDir(), "speaktest.wav");
        final long begun = System.currentTimeMillis();
        final TextToSpeech[] tts = new TextToSpeech[1];
        final int[] bytes = {0}, peak = {0};
        final long[] first = {-1};
        final boolean[] finished = {false};
        final Handler handler = new Handler(Looper.getMainLooper());
        final java.util.function.Consumer<String> finish = outcome -> handler.post(() -> {
            if (finished[0]) return;
            finished[0] = true;
            pending.setResultCode(1);
            pending.setResultData(outcome + " bytes=" + bytes[0] + " peak=" + peak[0]
                    + " firstAudioMs=" + first[0]
                    + " totalMs=" + (System.currentTimeMillis() - begun));
            tts[0].shutdown();
            file.delete();
            pending.finish();
        });
        handler.postDelayed(() -> finish.accept("timeout"), 8000);
        tts[0] = new TextToSpeech(app, status -> {
            if (status != TextToSpeech.SUCCESS) { finish.accept("init-failed"); return; }
            tts[0].setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) { }
                @Override public void onAudioAvailable(String id, byte[] chunk) {
                    if (first[0] < 0) first[0] = System.currentTimeMillis() - begun;
                    bytes[0] += chunk.length;
                    for (int i = 0; i + 1 < chunk.length; i += 2) {
                        int v = Math.abs((short) ((chunk[i] & 0xff) | (chunk[i + 1] << 8)));
                        peak[0] = Math.max(peak[0], v);
                    }
                }
                @Override public void onDone(String id) { finish.accept("done"); }
                @Override public void onError(String id) { finish.accept("error"); }
            });
            tts[0].synthesizeToFile("This is a speech pass through test.", new Bundle(),
                    file, "t");
        }, engine);
    }
}
