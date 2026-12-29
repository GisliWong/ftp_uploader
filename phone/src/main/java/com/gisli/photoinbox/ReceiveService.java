package com.gisli.photoinbox;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A single, user-started receiver. All state and observer callbacks run on the main thread. */
public final class ReceiveService extends Service {
    static final String CHANNEL = "camera_receiving";
    private static final String STOP = "com.gisli.photoinbox.STOP";
    private static final int ID = 2121;
    private static final int FLAGS = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private NotificationManager manager;
    private PhotoServer server;
    private PowerManager.WakeLock cpu;
    private WifiManager.WifiLock wlan;
    private boolean connected;
    private String host, code;
    private ReceiveProgress progress = new ReceiveProgress();
    private boolean notificationPending;

    // Activity and service share a process. Do not persist or broadcast the PIN.
    interface Observer { void changed(String address, String pin, int received, String status, int batchPercent); }
    private static Observer observer;
    private static ReceiveService live;
    private static String last = "仅用于可信局域网  ·  FTP 明文传输";

    static void attach(Observer next) {
        observer = next;
        if (live == null) next.changed(null, null, 0, last, -1);
        else live.publish();
    }

    static void detach(Observer previous) {
        if (observer == previous) observer = null;
    }

    static void start(Context context, String address) {
        context.startForegroundService(new Intent(context, ReceiveService.class).putExtra("ip", address));
    }

    static void stop(Context context) {
        context.startService(new Intent(context, ReceiveService.class).setAction(STOP));
    }

    @Override public IBinder onBind(Intent ignored) { return null; }

    private Notification notification() {
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP), FLAGS);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, ReceiveService.class).setAction(STOP), FLAGS);
        Notification.Builder builder = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_receive)
                .setContentTitle(progress.title())
                .setContentText(progress.summary())
                .setStyle(new Notification.BigTextStyle().bigText(progress.expanded()))
                .setShowWhen(false)
                .setColor(0xff82aa39)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setOnlyAlertOnce(true).setOngoing(true).setContentIntent(open)
                .addAction(new Notification.Action.Builder(
                        android.graphics.drawable.Icon.createWithResource(this, android.R.drawable.ic_media_pause),
                        "停止接收", stop).build());
        if (progress.active()) builder.setProgress(100,progress.percent(),progress.unknown());
        return builder.build();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || STOP.equals(intent.getAction())) {
            shutdown("已停止接收  ·  本次保存 " + progress.sessionCount + " 张");
            return START_NOT_STICKY;
        }
        if (live == this) {
            publish();
            return START_NOT_STICKY;
        }
        live = this;
        progress = new ReceiveProgress();
        host = intent.getStringExtra("ip");

        manager = getSystemService(NotificationManager.class);
        try {
            manager.createNotificationChannel(new NotificationChannel(CHANNEL, "相机接收服务",
                    NotificationManager.IMPORTANCE_LOW));
            if (Build.VERSION.SDK_INT >= 29)
                startForeground(ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            else startForeground(ID, notification());
        } catch (RuntimeException e) {
            shutdown("无法启动后台接收，请在应用内重试");
            return START_NOT_STICKY;
        }
        publish();
        final String address = host;
        final Object token = new Object();
        session = token;
        IO.execute(() -> {
            PhotoServer candidate = null;
            try {
                String pin = String.format(Locale.US, "%06d", new SecureRandom().nextInt(1000000));
                InetAddress ip = InetAddress.getByName(address);
                if (!ip.isSiteLocalAddress()) throw new IOException("LAN only");
                final AlbumStorage album = AlbumStorage.current(this);
                candidate = new PhotoServer(new File(getFilesDir(), "photos"), "camera", pin,
                        new PhotoServer.Listener() {
                    @Override public boolean external() { return album != null; }

                    @Override public boolean exists(File target, String exif, String alias) throws IOException {
                        if (session != token) throw new IOException("Stopped");
                        return album == null ? PhotoServer.Listener.super.exists(target, exif, alias)
                                : album.exists(target.getName(), exif, alias);
                    }

                    @Override public PhotoNames.Result save(File temp, File destination, String alias,
                                                           PhotoNames.Policy policy) throws IOException {
                        if (session != token) throw new IOException("Stopped");
                        if (album == null) {
                            return PhotoServer.Listener.super.save(temp, destination, alias, policy);
                        } else {
                            PhotoNames.Result result = album.save(temp, destination.getName(), alias, policy, () -> session == token);
                            // A verified original is already in the selected tree. On restart
                            // the FTP server also removes any leftover private staging files.
                            try { java.nio.file.Files.deleteIfExists(temp.toPath()); }
                            catch (IOException ignored) {}
                            return result;
                        }
                    }

                    public void onStatus(String text) { post(token, () -> update(text)); }
                    public void onBatch(int count, long total) {
                        post(token, () -> { progress.batch(count,total); changed(); });
                    }
                    public void onFile(String name,long size) {
                        post(token, () -> { progress.file(name,size); changed(); });
                    }
                    public void onProgress(long size,long rate) {
                        post(token, () -> { progress.bytes(size,rate); changed(); });
                    }
                    public void onSaving() {
                        post(token, () -> { progress.saving(); changed(); });
                    }
                    public void onReceived(File file) {
                        post(token, () -> { progress.saved(); changed(); });
                    }
                    public void onSkipped(long bytes) {
                        post(token, () -> { progress.skipped(bytes); changed(); });
                    }
                    public void onCopy() {
                        post(token, () -> progress.copy());
                    }
                    public void onBatchStopped() {
                        post(token, () -> { progress.stopped(); changed(); });
                    }
                    public void onBatchEnd(boolean complete) {
                        post(token, () -> { progress.end(complete); changed(); });
                    }
                    public void onFailure() {
                        post(token, () -> shutdown("接收已中断，请重新开启"));
                    }
                    public void onConnection(boolean active) {
                        post(token, () -> {
                            power(active);
                            if (!active) { progress.disconnected(); changed(); }
                        });
                    }
                });
                if (session != token) return;
                candidate.start(ip, ID);
                PhotoServer ready = candidate;
                ui.post(() -> {
                    if (token != session) { IO.execute(ready::stop); return; }
                    server = ready;
                    code = pin;
                    update("等待相机连接");
                    ui.postDelayed(checkAddress, 15000);
                });
            } catch (IOException | RuntimeException e) {
                if (candidate != null) candidate.stop();
                post(token, () -> shutdown("开启失败，请检查网络、端口 2121 和存储空间"));
            }
        });
        return START_NOT_STICKY;
    }

    private volatile Object session;
    private void post(Object token, Runnable work) {
        ui.post(() -> { if (token == session) work.run(); });
    }

    private final Runnable checkAddress = new Runnable() {
        @Override public void run() {
            Object token = session;
            String address = host;
            IO.execute(() -> {
                try {
                    if (NetworkInterface.getByInetAddress(InetAddress.getByName(address)) == null) {
                        post(token, () -> shutdown("网络地址已失效，请连接后重新开启接收"));
                        return;
                    }
                } catch (IOException | SecurityException ignored) {}
                post(token, () -> ui.postDelayed(this, 15000));
            });
        }
    };

    private void publish() {
        if (observer != null) observer.changed(host, code, progress.sessionCount,
                progress.activityStatus(),
                !progress.active() ? -1 : progress.unknown() ? -2 : progress.percent());
    }

    private void update(String status) {
        progress.status(status);
        changed();
    }

    private void changed() {
        publish();
        if (!notificationPending) {
            notificationPending = true;
            ui.postDelayed(refresh, 300);
        }
    }

    private final Runnable refresh = () -> {
        notificationPending = false;
        if (live == this) {
            try { manager.notify(ID, notification()); } catch (SecurityException ignored) {}
        }
    };

    // Only authenticated transfers hold the CPU. Idle listening needs no indefinite wake lock.
    private void power(boolean on) {
        connected = on;
        ui.removeCallbacks(renew);
        if (on) {
            try {
                if (cpu == null) {
                    cpu = getSystemService(PowerManager.class).newWakeLock(
                            PowerManager.PARTIAL_WAKE_LOCK, "PhotoInbox:transfer");
                    cpu.setReferenceCounted(false);
                }
                cpu.acquire(180000L);
            } catch (RuntimeException ignored) {}
            try {
                if (wlan == null) {
                    WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
                    wlan = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "PhotoInbox:link");
                    wlan.setReferenceCounted(false);
                }
                if (!wlan.isHeld()) wlan.acquire();
            } catch (RuntimeException ignored) {}
            ui.postDelayed(renew, 90000);
        } else {
            try { if (wlan != null && wlan.isHeld()) wlan.release(); } catch (RuntimeException ignored) {}
            try { if (cpu != null && cpu.isHeld()) cpu.release(); } catch (RuntimeException ignored) {}
        }
    }

    private final Runnable renew = () -> { if (connected) power(true); };

    private void closeReceiver(String reason) {
        session = null;
        ui.removeCallbacks(refresh);
        notificationPending = false;
        ui.removeCallbacks(checkAddress);
        power(false);
        PhotoServer previous = server;
        server = null;
        code = null;
        if (previous != null) IO.execute(previous::stop);
        if (live == this) {
            live = null;
            last = reason;
            if (observer != null) observer.changed(null, null, progress.sessionCount, reason, -1);
        }
    }

    private void shutdown(String reason) {
        closeReceiver(reason);
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override public void onDestroy() {
        closeReceiver("接收已停止，请重新开启");
        super.onDestroy();
    }
}
