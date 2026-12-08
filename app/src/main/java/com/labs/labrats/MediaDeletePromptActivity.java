package com.labs.labrats;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.IntentSender;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;

/**
 * Translucent helper Activity that displays Android's MediaStore.createDeleteRequest
 * confirmation dialog when deleting media files owned by a previous app install.
 */
public class MediaDeletePromptActivity extends Activity {

    private static final String TAG = "MediaDeletePrompt";
    private static final int REQ_MEDIA_DELETE = 3201;
    public static final String EXTRA_PENDING_INTENT = "pending_intent";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0);
                overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0);
            } else {
                overridePendingTransition(0, 0);
            }
        } catch (Throwable ignored) {}

        PendingIntent pi = null;
        try {
            if (getIntent() != null) {
                pi = getIntent().getParcelableExtra(EXTRA_PENDING_INTENT);
            }
        } catch (Throwable ignored) {}

        if (pi == null) {
            finish();
            return;
        }

        try {
            startIntentSenderForResult(pi.getIntentSender(), REQ_MEDIA_DELETE, null, 0, 0, 0);
        } catch (IntentSender.SendIntentException e) {
            Log.e(TAG, "Failed to launch media delete prompt: " + e.getMessage());
            finish();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_MEDIA_DELETE) {
            Log.d(TAG, "Media delete confirmation resultCode=" + resultCode);
            finish();
        }
    }
}
