package com.kumarsunil.netalerthindi;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Monitors Wi-Fi and internet validation continuously and displays a large-font Hindi overlay
 * whenever Wi-Fi is disconnected or connected without working internet.
 */
public class NetworkWatchService extends Service {
    static final String EXTRA_BOOT = "boot";
    static final String EXTRA_PREVIEW = "preview";

    private static final String CHANNEL = "net_watch";
    private static final String SETTINGS_PKG = "com.android.tv.settings";
    private static final long GRACE_MS = 8000L;
    private static final long BOOT_GRACE_MS = 14000L;
    private static final long RECHECK_MS = 15000L;
    private static final long FOREGROUND_POLL_MS = 1500L;

    private enum NetState {
        OK,
        NO_WIFI,
        NO_INTERNET
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private ConnectivityManager cm;
    private WifiManager wifi;
    private WindowManager wm;
    private UsageStatsManager usm;
    private String lastForegroundPkg = "";

    private View overlayView;
    private TextView badgeView;
    private TextView titleView;
    private TextView subtitleView;
    private GradientDrawable cardBg;
    private GradientDrawable badgeBg;

    private NetState pendingState = NetState.OK;
    private NetState shownState = NetState.OK;
    private NetState previewState = null;
    private boolean showPendingScheduled = false;
    private boolean foregroundPollScheduled = false;

    private final ConnectivityManager.NetworkCallback networkCallback =
            new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    handler.post(() -> evaluate(false));
                }

                @Override
                public void onLost(Network network) {
                    handler.post(() -> evaluate(false));
                }

                @Override
                public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
                    handler.post(() -> evaluate(false));
                }

                @Override
                public void onUnavailable() {
                    handler.post(() -> evaluate(false));
                }
            };

    private final BroadcastReceiver wifiReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            evaluate(false);
        }
    };

    private final Runnable showPending = new Runnable() {
        @Override
        public void run() {
            showPendingScheduled = false;
            if (previewState != null) return;
            NetState current = readCurrentState();
            if (current == NetState.OK || isSettingsInForeground()) {
                hideOverlay();
            } else {
                showOrUpdateOverlay(current);
            }
        }
    };

    private final Runnable foregroundPoll = new Runnable() {
        @Override
        public void run() {
            foregroundPollScheduled = false;
            if (previewState != null) {
                if (isSettingsInForeground()) {
                    hideOverlay();
                } else if (overlayView == null || overlayView.getParent() == null) {
                    showOrUpdateOverlay(previewState);
                }
                scheduleForegroundPoll();
                return;
            }
            if (pendingState != NetState.OK) {
                evaluate(false);
                if (pendingState != NetState.OK) {
                    scheduleForegroundPoll();
                }
            }
        }
    };

    private final Runnable periodicRecheck = new Runnable() {
        @Override
        public void run() {
            if (previewState == null) {
                evaluate(false);
            }
            handler.postDelayed(this, RECHECK_MS);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        goForeground();
        cm = getSystemService(ConnectivityManager.class);
        wifi = getApplicationContext().getSystemService(WifiManager.class);
        wm = getSystemService(WindowManager.class);
        usm = getSystemService(UsageStatsManager.class);

        if (cm != null) {
            cm.registerDefaultNetworkCallback(networkCallback);
        }
        IntentFilter filter = new IntentFilter();
        filter.addAction(WifiManager.WIFI_STATE_CHANGED_ACTION);
        filter.addAction(ConnectivityManager.CONNECTIVITY_ACTION);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(wifiReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(wifiReceiver, filter);
        }

        evaluate(false);
        handler.postDelayed(periodicRecheck, RECHECK_MS);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        goForeground();
        if (intent != null) {
            String preview = intent.getStringExtra(EXTRA_PREVIEW);
            if ("no_wifi".equals(preview)) {
                previewState = NetState.NO_WIFI;
                cancelShowPending();
                if (!isSettingsInForeground()) showOrUpdateOverlay(NetState.NO_WIFI);
                scheduleForegroundPoll();
                return START_STICKY;
            } else if ("no_internet".equals(preview)) {
                previewState = NetState.NO_INTERNET;
                cancelShowPending();
                if (!isSettingsInForeground()) showOrUpdateOverlay(NetState.NO_INTERNET);
                scheduleForegroundPoll();
                return START_STICKY;
            } else if ("clear".equals(preview)) {
                previewState = null;
                cancelForegroundPoll();
                evaluate(false);
                return START_STICKY;
            }
            boolean boot = intent.getBooleanExtra(EXTRA_BOOT, false);
            evaluate(boot);
        }
        return START_STICKY;
    }

    private void goForeground() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(
                CHANNEL, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_MIN));
        Notification notification = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setContentTitle(getString(R.string.notif_title))
                .build();
        startForeground(1, notification);
    }

    private NetState readCurrentState() {
        if (cm == null) return NetState.NO_WIFI;
        Network active = cm.getActiveNetwork();
        NetworkCapabilities caps = active != null ? cm.getNetworkCapabilities(active) : null;
        if (caps != null
                && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
            return NetState.OK;
        }
        if (wifi == null || !wifi.isWifiEnabled()) {
            return NetState.NO_WIFI;
        }
        boolean wifiConnected = false;
        for (Network net : cm.getAllNetworks()) {
            NetworkCapabilities nc = cm.getNetworkCapabilities(net);
            if (nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                wifiConnected = true;
                break;
            }
        }
        if (!wifiConnected && wifi.getConnectionInfo() != null
                && wifi.getConnectionInfo().getNetworkId() != -1) {
            wifiConnected = true;
        }
        return wifiConnected ? NetState.NO_INTERNET : NetState.NO_WIFI;
    }

    private boolean isSettingsInForeground() {
        if (usm == null) return false;
        long now = System.currentTimeMillis();
        try {
            UsageEvents events = usm.queryEvents(now - 600_000L, now);
            UsageEvents.Event event = new UsageEvents.Event();
            String latest = null;
            while (events != null && events.hasNextEvent()) {
                events.getNextEvent(event);
                if (event.getEventType() == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                    latest = event.getPackageName();
                }
            }
            if (latest != null) lastForegroundPkg = latest;
        } catch (RuntimeException ignored) {
            return false;
        }
        return SETTINGS_PKG.equals(lastForegroundPkg);
    }

    private void scheduleShowPending(long delayMs) {
        handler.removeCallbacks(showPending);
        showPendingScheduled = true;
        handler.postDelayed(showPending, delayMs);
    }

    private void cancelShowPending() {
        handler.removeCallbacks(showPending);
        showPendingScheduled = false;
    }

    private void scheduleForegroundPoll() {
        if (foregroundPollScheduled) return;
        foregroundPollScheduled = true;
        handler.postDelayed(foregroundPoll, FOREGROUND_POLL_MS);
    }

    private void cancelForegroundPoll() {
        handler.removeCallbacks(foregroundPoll);
        foregroundPollScheduled = false;
    }

    private void evaluate(boolean isBoot) {
        if (previewState != null) return;
        NetState current = readCurrentState();
        if (current == NetState.OK) {
            pendingState = NetState.OK;
            cancelShowPending();
            cancelForegroundPoll();
            hideOverlay();
            return;
        }
        if (isSettingsInForeground()) {
            pendingState = current;
            cancelShowPending();
            hideOverlay();
            scheduleForegroundPoll();
            return;
        }
        if (overlayView != null && overlayView.getParent() != null) {
            pendingState = current;
            showOrUpdateOverlay(current);
            scheduleForegroundPoll();
            return;
        }
        if (pendingState == NetState.OK) {
            pendingState = current;
            scheduleShowPending(isBoot ? BOOT_GRACE_MS : GRACE_MS);
            scheduleForegroundPoll();
        } else {
            pendingState = current;
            if (!showPendingScheduled) {
                showOrUpdateOverlay(current);
            }
            scheduleForegroundPoll();
        }
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }

    private void ensureOverlayCreated() {
        if (overlayView != null) return;

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(44), dp(34), dp(44), dp(32));

        cardBg = new GradientDrawable();
        cardBg.setColor(0xF0121622);
        cardBg.setCornerRadius(dp(22));
        cardBg.setStroke(dp(4), 0xFFFF453A);
        card.setBackground(cardBg);

        badgeView = new TextView(this);
        badgeView.setTypeface(Typeface.DEFAULT_BOLD);
        badgeView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        badgeView.setTextColor(Color.WHITE);
        badgeView.setPadding(dp(20), dp(8), dp(20), dp(8));
        badgeBg = new GradientDrawable();
        badgeBg.setCornerRadius(dp(99));
        badgeBg.setColor(0xFFD92D20);
        badgeView.setBackground(badgeBg);
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        badgeLp.bottomMargin = dp(20);
        card.addView(badgeView, badgeLp);

        titleView = new TextView(this);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 32);
        titleView.setTextColor(Color.WHITE);
        titleView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        titleLp.bottomMargin = dp(14);
        card.addView(titleView, titleLp);

        subtitleView = new TextView(this);
        subtitleView.setTypeface(Typeface.DEFAULT);
        subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        subtitleView.setTextColor(0xFFE5E7EB);
        subtitleView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        subLp.bottomMargin = dp(22);
        card.addView(subtitleView, subLp);

        TextView footerView = new TextView(this);
        footerView.setText(R.string.footer_hint);
        footerView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        footerView.setTextColor(0xFF9CA3AF);
        footerView.setGravity(Gravity.CENTER);
        card.addView(footerView);

        overlayView = card;
    }

    private void showOrUpdateOverlay(NetState state) {
        if (wm == null || !Settings.canDrawOverlays(this)) return;
        ensureOverlayCreated();

        if (state == NetState.NO_WIFI) {
            badgeView.setText(R.string.badge_no_wifi);
            titleView.setText(R.string.title_no_wifi);
            subtitleView.setText(R.string.sub_no_wifi);
            cardBg.setStroke(dp(4), 0xFFFF453A);
            badgeBg.setColor(0xFFD92D20);
        } else {
            badgeView.setText(R.string.badge_no_internet);
            titleView.setText(R.string.title_no_internet);
            subtitleView.setText(R.string.sub_no_internet);
            cardBg.setStroke(dp(4), 0xFFFF9F0A);
            badgeBg.setColor(0xFFD97706);
        }

        if (overlayView.getParent() == null) {
            int widthPx = Math.round(getResources().getDisplayMetrics().widthPixels * 0.72f);
            WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    widthPx,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            params.gravity = Gravity.CENTER;
            wm.addView(overlayView, params);
        }
        shownState = state;
    }

    private void hideOverlay() {
        if (overlayView != null && overlayView.getParent() != null && wm != null) {
            try {
                wm.removeViewImmediate(overlayView);
            } catch (RuntimeException ignored) {
            }
        }
        shownState = NetState.OK;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        hideOverlay();
        if (cm != null) {
            try {
                cm.unregisterNetworkCallback(networkCallback);
            } catch (RuntimeException ignored) {
            }
        }
        try {
            unregisterReceiver(wifiReceiver);
        } catch (RuntimeException ignored) {
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
