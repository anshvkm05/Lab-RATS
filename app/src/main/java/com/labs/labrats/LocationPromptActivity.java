package com.labs.labrats;

import android.app.Activity;
import android.content.Intent;
import android.content.IntentSender;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;

import com.google.android.gms.common.api.ResolvableApiException;
import com.google.android.gms.location.LocationRequest;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.LocationSettingsRequest;
import com.google.android.gms.location.LocationSettingsResponse;
import com.google.android.gms.location.Priority;
import com.google.android.gms.tasks.Task;

/**
 * Translucent prompt helper that triggers Android's native system
 * "Turn on device location?" dialog via Play Services LocationSettingsRequest,
 * falling back to Location Settings when resolution is unavailable.
 */
public class LocationPromptActivity extends Activity {

    private static final String TAG = "LocationPromptActivity";
    private static final int REQ_LOCATION_SETTINGS = 3101;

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

        requestLocationEnable();
    }

    private void requestLocationEnable() {
        try {
            LocationRequest locationRequest = new LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 5000L)
                    .setMinUpdateIntervalMillis(2000L)
                    .build();

            LocationSettingsRequest settingsRequest = new LocationSettingsRequest.Builder()
                    .addLocationRequest(locationRequest)
                    .setAlwaysShow(true)
                    .build();

            Task<LocationSettingsResponse> task = LocationServices.getSettingsClient(this)
                    .checkLocationSettings(settingsRequest);

            task.addOnSuccessListener(this, response -> {
                Log.d(TAG, "Location settings already satisfied");
                finishSilently();
            });

            task.addOnFailureListener(this, e -> {
                if (e instanceof ResolvableApiException) {
                    try {
                        ResolvableApiException resolvable = (ResolvableApiException) e;
                        resolvable.startResolutionForResult(LocationPromptActivity.this, REQ_LOCATION_SETTINGS);
                        return;
                    } catch (IntentSender.SendIntentException sendEx) {
                        Log.w(TAG, "Resolution intent failed: " + sendEx.getMessage());
                    }
                } else {
                    Log.w(TAG, "LocationSettings check non-resolvable: " + e.getMessage());
                }
                openLocationSettingsFallback();
            });
        } catch (Throwable t) {
            Log.w(TAG, "Play Services location prompt unavailable, opening settings: " + t.getMessage());
            openLocationSettingsFallback();
        }
    }

    private void openLocationSettingsFallback() {
        try {
            Intent intent = new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            Log.e(TAG, "Failed to open Location settings: " + e.getMessage());
        }
        finishSilently();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_LOCATION_SETTINGS) {
            Log.d(TAG, "Location resolution resultCode=" + resultCode);
            finishSilently();
        }
    }

    private void finishSilently() {
        if (!isFinishing()) {
            finish();
        }
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0);
            } else {
                overridePendingTransition(0, 0);
            }
        } catch (Throwable ignored) {}
    }
}
