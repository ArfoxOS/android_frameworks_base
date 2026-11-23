/*
 * Copyright (C) 2026 The ArfoxOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.internal.util;

import android.app.Application;
import android.os.Build;
import android.os.Process;
import android.provider.Settings;
import android.util.Log;

import org.json.JSONObject;

/** Per-app Build identity spoofing, applied in the target app's own process. */
public final class ImitationHooks {
    private static final String TAG = "ImitationHooks";
    public static final String CONFIG_KEY = "arfox_spoof_config";

    private static final String[] KEYS = {"model", "brand", "manufacturer", "device", "fingerprint"};
    private static final String[] FIELDS = {"MODEL", "BRAND", "MANUFACTURER", "DEVICE", "FINGERPRINT"};

    private ImitationHooks() {}

    public static void setProps(Application app) {
        final String pkg = app.getPackageName();
        if (pkg == null || "android".equals(pkg)) {
            return;
        }
        try {
            if (app.getApplicationInfo() == null
                    || app.getApplicationInfo().uid < Process.FIRST_APPLICATION_UID) {
                return;
            }
            final String json = Settings.Secure.getString(app.getContentResolver(), CONFIG_KEY);
            if (json == null || json.isEmpty()) {
                return;
            }
            final JSONObject profile = new JSONObject(json).optJSONObject(pkg);
            if (profile == null) {
                return;
            }
            for (int i = 0; i < KEYS.length; i++) {
                final String value = profile.optString(KEYS[i], null);
                if (value != null && !value.isEmpty()) {
                    setBuildField(FIELDS[i], value);
                }
            }
            final String fingerprint = profile.optString("fingerprint", null);
            if (fingerprint != null) {
                final String[] parts = fingerprint.split(":");
                if (parts.length > 1) {
                    final String[] segments = parts[1].split("/");
                    if (segments.length > 1) {
                        setBuildField("ID", segments[1]);
                    }
                }
            }
            Log.i(TAG, "Applied spoofed Build identity to " + pkg);
        } catch (Throwable t) {
            Log.e(TAG, "Failed to apply spoof config for " + pkg, t);
        }
    }

    private static void setBuildField(String field, String value) {
        try {
            final java.lang.reflect.Field f = Build.class.getDeclaredField(field);
            f.setAccessible(true);
            f.set(null, value);
            f.setAccessible(false);
        } catch (Exception e) {
            Log.e(TAG, "Failed to set Build." + field, e);
        }
    }
}
