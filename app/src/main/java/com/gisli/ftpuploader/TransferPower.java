package com.gisli.ftpuploader;

import android.app.Activity;
import android.content.Intent;
import android.os.Handler;
import android.os.PowerManager;
import android.view.WindowManager;

/** PMCA power policy is scoped to the running application, never write global camera settings. */
final class TransferPower {
    private final Activity owner;
    private final Handler main = new Handler();
    private PowerManager.WakeLock lock;
    private boolean active;

    TransferPower(Activity owner) { this.owner = owner; }

    void start() {
        if (active) return;
        active = true;
        owner.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        try {
            PowerManager power = (PowerManager)owner.getSystemService(Activity.POWER_SERVICE);
            lock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CameraUploader:ftp");
            lock.setReferenceCounted(false);
        } catch (RuntimeException unsupported) { lock = null; }
        refresh.run();
    }

    private final Runnable refresh = new Runnable() {
        public void run() {
            if (!active) return;
            try { if (lock != null) lock.acquire(180000L); } catch (RuntimeException ignored) {}
            try {
                Intent policy = new Intent("com.android.server.DAConnectionManagerService.AppInfoReceive");
                policy.putExtra("cycleTime", "APO/NO");
                owner.sendBroadcast(policy);
            } catch (RuntimeException ignored) {}
            main.postDelayed(this,90000);
        }
    };

    void stop() {
        if (!active) return;
        active = false;
        main.removeCallbacks(refresh);
        owner.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        try { if (lock != null && lock.isHeld()) lock.release(); } catch (RuntimeException ignored) {}
        lock = null;
    }
}
