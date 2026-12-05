/*
 * Copyright (C) 2026 ArfoxOS
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.systemui.qs.tiles;

import static com.android.internal.logging.MetricsLogger.VIEW_UNKNOWN;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.service.quicksettings.Tile;
import android.text.TextUtils;

import androidx.annotation.Nullable;

import com.android.internal.logging.MetricsLogger;
import com.android.systemui.animation.Expandable;
import com.android.systemui.dagger.qualifiers.Background;
import com.android.systemui.dagger.qualifiers.Main;
import com.android.systemui.plugins.ActivityStarter;
import com.android.systemui.plugins.FalsingManager;
import com.android.systemui.plugins.qs.QSTile.BooleanState;
import com.android.systemui.plugins.statusbar.StatusBarStateController;
import com.android.systemui.qs.QSHost;
import com.android.systemui.qs.QsEventLogger;
import com.android.systemui.qs.logging.QSLogger;
import com.android.systemui.qs.tileimpl.QSTileImpl;
import com.android.systemui.res.R;

import javax.inject.Inject;

/** Quick settings tile: toggle Private DNS between previous setting and dns.adguard-dns.com */
public class AdGuardDnsTile extends QSTileImpl<BooleanState> {

    public static final String TILE_SPEC = "adguard_dns";

    private static final String MODE_HOSTNAME = "hostname";
    private static final String MODE_OPPORTUNISTIC = "opportunistic";
    private static final String ADGUARD_HOST = "dns.adguard-dns.com";

    private static final String PREFS_NAME = "arfox_adguard_dns_prefs";
    private static final String KEY_PREV_MODE = "prev_private_dns_mode";
    private static final String KEY_PREV_SPECIFIER = "prev_private_dns_specifier";

    private static final Intent WIRELESS_SETTINGS =
            new Intent(Settings.ACTION_WIRELESS_SETTINGS);

    @Nullable
    private Icon mIcon = null;
    private boolean mListening;

    private final ContentObserver mObserver = new ContentObserver(mHandler) {
        @Override
        public void onChange(boolean selfChange) {
            refreshState();
        }
    };

    @Inject
    public AdGuardDnsTile(
            QSHost host,
            QsEventLogger uiEventLogger,
            @Background Looper backgroundLooper,
            @Main Handler mainHandler,
            FalsingManager falsingManager,
            MetricsLogger metricsLogger,
            StatusBarStateController statusBarStateController,
            ActivityStarter activityStarter,
            QSLogger qsLogger
    ) {
        super(host, uiEventLogger, backgroundLooper, mainHandler, falsingManager, metricsLogger,
                statusBarStateController, activityStarter, qsLogger);
    }

    @Override
    public BooleanState newTileState() {
        return new BooleanState();
    }

    @Override
    protected void handleClick(@Nullable Expandable expandable) {
        final ContentResolver cr = mContext.getContentResolver();
        final SharedPreferences prefs =
                mContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);

        if (isAdGuardActive()) {
            String prevMode = prefs.getString(KEY_PREV_MODE, MODE_OPPORTUNISTIC);
            String prevSpecifier = prefs.getString(KEY_PREV_SPECIFIER, "");
            if (TextUtils.isEmpty(prevMode)
                    || (MODE_HOSTNAME.equals(prevMode) && ADGUARD_HOST.equals(prevSpecifier))) {
                prevMode = MODE_OPPORTUNISTIC;
                prevSpecifier = "";
            }
            Settings.Global.putString(cr, Settings.Global.PRIVATE_DNS_MODE, prevMode);
            Settings.Global.putString(cr, Settings.Global.PRIVATE_DNS_SPECIFIER, prevSpecifier);
        } else {
            String curMode = Settings.Global.getString(cr, Settings.Global.PRIVATE_DNS_MODE);
            String curSpecifier =
                    Settings.Global.getString(cr, Settings.Global.PRIVATE_DNS_SPECIFIER);
            prefs.edit()
                    .putString(KEY_PREV_MODE,
                            TextUtils.isEmpty(curMode) ? MODE_OPPORTUNISTIC : curMode)
                    .putString(KEY_PREV_SPECIFIER, curSpecifier != null ? curSpecifier : "")
                    .apply();
            Settings.Global.putString(cr, Settings.Global.PRIVATE_DNS_MODE, MODE_HOSTNAME);
            Settings.Global.putString(cr, Settings.Global.PRIVATE_DNS_SPECIFIER, ADGUARD_HOST);
        }
        refreshState();
    }

    @Override
    public Intent getLongClickIntent() {
        return WIRELESS_SETTINGS;
    }

    private boolean isAdGuardActive() {
        final ContentResolver cr = mContext.getContentResolver();
        final String mode = Settings.Global.getString(cr, Settings.Global.PRIVATE_DNS_MODE);
        final String specifier =
                Settings.Global.getString(cr, Settings.Global.PRIVATE_DNS_SPECIFIER);
        return MODE_HOSTNAME.equals(mode) && ADGUARD_HOST.equals(specifier);
    }

    @Override
    protected void handleUpdateState(BooleanState state, Object arg) {
        final boolean active = isAdGuardActive();
        state.value = active;
        state.label = mContext.getString(R.string.quick_settings_adguard_dns_label);
        if (mIcon == null) {
            mIcon = maybeLoadResourceIcon(R.drawable.ic_qs_adguard_dns);
        }
        state.icon = mIcon;
        state.state = active ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE;
        state.contentDescription = mContext.getString(active
                ? R.string.accessibility_quick_settings_adguard_dns_on
                : R.string.accessibility_quick_settings_adguard_dns_off);
    }

    @Override
    public CharSequence getTileLabel() {
        return mContext.getString(R.string.quick_settings_adguard_dns_label);
    }

    @Override
    public int getMetricsCategory() {
        return VIEW_UNKNOWN;
    }

    @Override
    public void handleSetListening(boolean listening) {
        if (mListening == listening) return;
        mListening = listening;
        final ContentResolver cr = mContext.getContentResolver();
        if (listening) {
            cr.registerContentObserver(
                    Settings.Global.getUriFor(Settings.Global.PRIVATE_DNS_MODE),
                    false, mObserver);
            cr.registerContentObserver(
                    Settings.Global.getUriFor(Settings.Global.PRIVATE_DNS_SPECIFIER),
                    false, mObserver);
        } else {
            cr.unregisterContentObserver(mObserver);
        }
    }
}
