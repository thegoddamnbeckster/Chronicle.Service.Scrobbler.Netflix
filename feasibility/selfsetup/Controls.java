package com.chronicle.netflixsetup;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Log;
import java.io.File;

/** Switch off without any permission: the app only disables its own parts. The broadcast
 *  entry points are test hooks that only the system or a debugging shell can reach. */
public class Controls extends BroadcastReceiver {
    private static final String TAG = "NfSetup";

    static void parts(Context context, boolean on) {
        for (Class<?> part : new Class<?>[] { Speech.class, PlaybackListener.class }) {
            context.getPackageManager().setComponentEnabledSetting(
                    new ComponentName(context, part),
                    on ? PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
                            : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP);
        }
    }

    static void switchOff(Context context) {
        ScreenReader reader = ScreenReader.running;
        if (reader != null) reader.disableSelf();
        parts(context, false);
        context.getSharedPreferences("setup", Context.MODE_PRIVATE).edit()
                .putBoolean("setUp", false).apply();
        Log.i(TAG, "switched off (screen reader " + (reader != null ? "disabled" : "not running") + ")");
    }

    @Override public void onReceive(Context context, Intent intent) {
        if ("off".equals(intent.getStringExtra("do"))) {
            switchOff(context);
            return;
        }
        speakCheck(context.getApplicationContext(), goAsync());
    }

    /** Silently synthesizes one word with the default engine, to prove speech still works. */
    private void speakCheck(Context context, PendingResult pending) {
        TextToSpeech[] speech = new TextToSpeech[1];
        speech[0] = new TextToSpeech(context, status -> {
            if (status != TextToSpeech.SUCCESS) {
                Log.i(TAG, "speak check: engine did not start");
                pending.finish();
                return;
            }
            speech[0].setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) { }
                @Override public void onDone(String id) { end("done"); }
                @Override public void onError(String id) { end("error"); }
                private void end(String result) {
                    File out = new File(context.getCacheDir(), "check.wav");
                    Log.i(TAG, "speak check: " + result + ", bytes=" + out.length()
                            + ", default engine setting=" + speech[0].getDefaultEngine());
                    out.delete();
                    speech[0].shutdown();
                    pending.finish();
                }
            });
            speech[0].synthesizeToFile("test", new Bundle(),
                    new File(context.getCacheDir(), "check.wav"), "check");
        });
    }
}
