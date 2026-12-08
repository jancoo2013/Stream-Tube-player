package com.jancoo2013.videoplayer.updateprobe;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;

/** Runs only on a disposable emulator with the same test signer as both app builds. */
public final class SigningUpdateProbe extends Instrumentation {
    private static final String MARKER = "synthetic signing update state";
    private String mode;

    @Override
    public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        mode = arguments.getString("mode");
        start();
    }

    @Override
    public void onStart() {
        SharedPreferences preferences = getTargetContext()
                .getSharedPreferences("task020_update_probe", Context.MODE_PRIVATE);
        boolean passed;
        if ("write".equals(mode)) {
            passed = !preferences.contains("marker")
                    && preferences.edit().putString("marker", MARKER).commit();
        } else {
            passed = "read".equals(mode) && MARKER.equals(preferences.getString("marker", ""));
        }
        Bundle result = new Bundle();
        result.putString("task020_probe", passed ? "ok" : "failed");
        finish(passed ? Activity.RESULT_OK : Activity.RESULT_CANCELED, result);
    }
}
