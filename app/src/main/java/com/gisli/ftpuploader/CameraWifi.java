package com.gisli.ftpuploader;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.wifi.SupplicantState;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.SystemClock;

/** PMCA hosts the Wi-Fi picker in a separate activity. Keep the radio on across that handoff. */
final class CameraWifi implements Runnable {
    private static final String PICKER = "com.sony.scalar.app.wifisettings.WifiSettings";
    private static final int PICK_NETWORK = 21;
    private static final int POWER_TIMEOUT_MS = 12000;
    private final Activity owner;
    private final CameraScreen screen;
    private final Handler ui = new Handler();
    private final WifiManager radio;
    private boolean active, requested, owned, pendingPicker, reconnect;
    private long deadline;

    CameraWifi(Activity owner, CameraScreen screen) {
        this.owner = owner;
        this.screen = screen;
        radio = (WifiManager) owner.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
    }

    void resume() {
        active = true;
        reconnect = true;
        begin(false);
    }

    void openPicker() {
        if (active && !pendingPicker) begin(true);
    }

    private void begin(boolean open) {
        ui.removeCallbacks(this);
        pendingPicker = open;
        requested = false;
        deadline = SystemClock.elapsedRealtime() + POWER_TIMEOUT_MS;
        run();
    }

    /** Do not open a deferred picker over a different screen after the user has moved on. */
    boolean cancelPicker() {
        boolean wasPending = pendingPicker;
        pendingPicker = false;
        return wasPending;
    }

    void pause() {
        active = false;
        cancelPicker();
        ui.removeCallbacks(this);
    }

    void release() {
        pause();
        if (owned && owner.isFinishing()) {
            try { radio.setWifiEnabled(false); } catch (RuntimeException ignored) {}
        }
    }

    private void status(String value) {
        if (!value.equals(screen.wifi)) {
            screen.wifi = value;
            screen.invalidate();
        }
    }

    private void fail(String value) {
        cancelPicker();
        status(value);
    }

    @Override public void run() {
        if (!active || owner.isFinishing()) return;
        if (radio == null) {
            fail("请使用机身无线菜单");
            return;
        }
        try {
            int state = radio.getWifiState();
            if (state != WifiManager.WIFI_STATE_ENABLED) {
                if (SystemClock.elapsedRealtime() >= deadline) {
                    fail("开启超时，按中央键重试");
                    return;
                }
                if (state == WifiManager.WIFI_STATE_DISABLED && !requested) {
                    requested = true;
                    if (!radio.setWifiEnabled(true)) {
                        fail("未能开启，按中央键重试");
                        return;
                    }
                    owned = true;
                }
                status("正在开启 Wi-Fi");
                ui.postDelayed(this, 300);
                return;
            }
            // Enabling is asynchronous. Do not hand off while the driver is still starting.
            if (pendingPicker) {
                pendingPicker = false;
                status("正在搜索访问点");
                try {
                    // The Sony settings page also scans. A rejected refresh must not block it.
                    radio.startScan();
                } catch (RuntimeException unsupported) {}
                owner.startActivityForResult(new Intent(PICKER), PICK_NETWORK);
                return;
            }

            WifiInfo info = radio.getConnectionInfo();
            int ip = info == null ? 0 : info.getIpAddress();
            SupplicantState link = info == null ? null : info.getSupplicantState();
            if (ip != 0) {
                status("已连接  " + (ip & 255) + "." + (ip >> 8 & 255) + "."
                        + (ip >> 16 & 255) + "." + (ip >>> 24));
            } else if (link == SupplicantState.COMPLETED) {
                status("正在获取 IP");
            } else {
                if (reconnect && (link == SupplicantState.DISCONNECTED || link == SupplicantState.INACTIVE)) {
                    try { radio.reconnect(); } catch (RuntimeException unsupported) {}
                }
                status("未连接，按中央键设置");
            }
            reconnect = false;
            ui.postDelayed(this, ip == 0 ? 1200 : 3000);
        } catch (RuntimeException unavailable) {
            fail("请使用机身无线菜单");
        }
    }
}
