package com.gisli.ftpuploader;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;

import java.io.File;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static com.gisli.ftpuploader.CameraControls.*;

public final class MainActivity extends Activity {
    private final ExecutorService background = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CameraControls controls = new CameraControls();
    private SharedPreferences prefs;
    private CameraScreen screen;
    private CameraWifi wifi;
    private PhotoPicker picker;
    private TransferPower power;
    private boolean scanning, exitAfterStop;
    private volatile int generation;
    private volatile boolean cancelled;
    private volatile FtpSession session;
    private List<File> photos = Collections.emptyList();

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("ftp-settings", MODE_PRIVATE);
        controls.host = prefs.getString("host", "");
        controls.pin = prefs.getString("pairing", "");
        if (controls.host.length() > 0) controls.row = PIN;
        screen = new CameraScreen(this, controls);
        picker = new PhotoPicker(screen);
        power = new TransferPower(this);
        wifi = new CameraWifi(this, screen);
        setContentView(screen);
        screen.requestFocus();
        scan();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int action = decode(event.getScanCode(), event.getKeyCode());
        if (action == NONE) return super.dispatchKeyEvent(event);
        // Consume both edges so the focused view cannot trigger a second action on release.
        if (event.getAction() == KeyEvent.ACTION_DOWN &&
                (event.getRepeatCount() == 0 || repeatable(action))) handle(action);
        return true;
    }

    @Override public void onBackPressed() { handle(BACK); }

    void handle(int action) {
        if (action != OK && wifi.cancelPicker() && action == BACK) return;
        if (screen.cancelling) return;
        int previous = controls.page;
        switch (controls.press(action, screen.sending)) {
            case EXIT: finish(); return;
            case STOP_AND_EXIT: exitAfterStop = true; cancelUpload(); break;
            case STOP: cancelUpload(); break;
            case WIFI: wifi.openPicker(); break;
            case ACCEPT_IP:
                prefs.edit().putString("host", controls.host).apply();
                notice("手机地址已保存", false);
                break;
            case ACCEPT_PIN:
                prefs.edit().putString("pairing", controls.pin).apply();
                notice("配对码已保存", false);
                break;
            case FORMAT:
                String[] types = {"JPEG + RAW", "JPEG", "RAW"};
                int i = types[0].equals(screen.format) ? 0 : types[1].equals(screen.format) ? 1 : 2;
                screen.format = types[(i + (action == LEFT ? 2 : 1)) % 3];
                notice("", false);
                scan();
                break;
            case SCAN: notice("", false); scan(); break;
            case SEND:
                if (CameraControls.normalize(controls.host) == null) controls.edit(true);
                else if (!controls.pin.matches("[0-9]{6}")) controls.edit(false);
                else if (scanning) notice("正在扫描，请稍候", false);
                else if (photos.isEmpty()) { notice("", false); scan(); }
                else controls.openModes(photos);
                break;
            case UPLOAD:
                List<File> batch = new ArrayList<File>();
                for (int index=0; index<photos.size(); index++)
                    if (controls.includes(index)) batch.add(photos.get(index));
                controls.reset();
                picker.clear();
                if (!batch.isEmpty()) beginUpload(batch);
                break;
        }
        if (controls.page == PICK) picker.show(photos, controls.photo);
        else if (controls.page == REVIEW && previous != REVIEW)
            screen.review = (controls.byFolder ? controls.chosen.cardinality() + " 个文件夹   " : "")
                    + screen.format + "    共 " + controls.quantity() + " 张";
        else if (controls.page == MODES && previous == PICK) picker.clear();
        screen.invalidate();
    }

    private void notice(String text, boolean error) {
        screen.status = text;
        screen.failed = error;
        screen.invalidate();
    }

    private void scan() {
        if (screen.sending) return;
        scanning = true;
        screen.summary = "扫描中";
        screen.invalidate();
        final String imageType = screen.format;
        final int ticket = ++generation;
        background.execute(() -> {
            List<File> found = new ArrayList<File>();
            File storage = Environment.getExternalStorageDirectory();
            File dcim = new File(storage, "DCIM");
            ArrayList<File> queue = new ArrayList<File>();
            queue.add(dcim.isDirectory() ? dcim : storage);
            while (!queue.isEmpty() && found.size() < 10000) {
                if (ticket != generation) return;
                File folder = queue.remove(queue.size() - 1);
                File[] children = folder.listFiles();
                if (children == null) continue;
                for (File file : children) {
                    if (file.isDirectory()) {
                        if (!file.getName().startsWith(".") && queue.size() < 2000) queue.add(file);
                    } else {
                        String lower = file.getName().toLowerCase(Locale.US);
                        boolean jpg = lower.endsWith(".jpg") || lower.endsWith(".jpeg");
                        boolean raw = lower.endsWith(".arw");
                        if (((jpg && !imageType.equals("RAW")) || (raw && !imageType.equals("JPEG")))
                                && file.length() > 0 && file.length() <= 512L * 1024 * 1024) {
                            found.add(file);
                        }
                    }
                }
            }
            Collections.sort(found, new Comparator<File>() {
                public int compare(File a, File b) {
                    long aTime = a.lastModified();
                    long bTime = b.lastModified();
                    int byTime = aTime < bTime ? -1 : (aTime == bTime ? 0 : 1);
                    return byTime != 0 ? byTime : a.getAbsolutePath().compareTo(b.getAbsolutePath());
                }
            });
            List<File> pending = new ArrayList<File>();
            for (File file : found) {
                if (ticket != generation) return;
                if (!isUploaded(file)) pending.add(file);
            }
            main.post(() -> {
                if (ticket != generation) return;
                scanning = false;
                Collections.reverse(pending);
                photos = pending;
                screen.summary = pending.isEmpty() ? "暂无待传照片" : "待传 " + pending.size() + " 张";
                if (screen.status.length() == 0 || "正在扫描，请稍候".equals(screen.status))
                    screen.status = "已扫描 " + found.size() + " 张，原片保留在卡中";
                screen.invalidate();
            });
        });
    }

    private boolean isUploaded(File file) {
        String key = prefKey(file);
        return prefs.getBoolean("sent_" + key, false);
    }

    private String prefKey(File file) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String input = file.getAbsolutePath() + "|" + file.length() + "|" + file.lastModified();
            byte[] bytes = digest.digest(input.getBytes("UTF-8"));
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < bytes.length; i++) out.append(String.format(Locale.US, "%02x", bytes[i]));
            return out.toString();
        } catch (Exception error) { return Integer.toHexString(file.getAbsolutePath().hashCode()); }
    }


    private void beginUpload(final List<File> batch) {
        exitAfterStop = false;
        power.start();
        screen.sending = true;
        screen.cancelling = cancelled = false;
        screen.filename = "正在连接手机";
        screen.counter = "0 / " + batch.size();
        screen.percent = screen.batchPercent = 0;
        screen.link = "准备本批信息";
        screen.stats = "";
        final String host = controls.host, pin = controls.pin;
        final int ticket = ++generation;
        background.execute(() -> {
            int done = 0;
            String problem = null;
            FtpSession ftp = new FtpSession();
            session = ftp;
            try {
                long planned = 0;
                for (File item : batch) {
                    if (cancelled) break;
                    long length = item.length();
                    if (length <= 0) throw new IOException("Photo unavailable");
                    planned += length;
                }
                final long total = planned;
                long confirmed = 0;
                if (!cancelled) ftp.connect(host, 2121, "camera", pin, "/");
                final boolean enhanced = !cancelled && ftp.beginBatch(batch.size(), total);
                main.post(() -> {
                    if (generation != ticket || cancelled) return;
                    screen.link = enhanced ? "手机已确认本批" : "普通 FTP 模式";
                    screen.invalidate();
                });
                for (File file : batch) {
                    if (cancelled) break;
                    String name = file.getParentFile().getName() + "_" + file.getName();
                    final long length = Math.max(1L, file.length());
                    final String position = (done + 1) + " / " + batch.size();
                    final long before = confirmed;
                    final long started = SystemClock.uptimeMillis();
                    main.post(() -> {
                        if (generation != ticket || cancelled) return;
                        screen.filename = name;
                        screen.counter = position;
                        screen.percent = 0;
                        screen.stats = "开始发送";
                        screen.invalidate();
                    });
                    ftp.upload(file, name, new FtpSession.Progress() {
                        private long last;
                        public void onBytes(long bytes) {
                            long now = SystemClock.uptimeMillis();
                            if (last != 0 && now - last < 125 && bytes != length) return;
                            last = now;
                            final String rate = bytes == length ? "等待手机保存" :
                                    String.format(Locale.US, "%.1f / %.1f MB    %.1f MB/s",
                                            bytes/1048576.0, length/1048576.0,
                                            bytes*1000.0/1048576.0/Math.max(1L,now-started));
                            main.post(() -> {
                                if (generation != ticket || cancelled) return;
                                screen.filename = name;
                                screen.counter = position;
                                screen.percent = (int)Math.min(100L, bytes * 100L / length);
                                screen.stats = rate;
                                screen.batchPercent = (int)Math.min(99L,(before+bytes)*100L/total);
                                screen.invalidate();
                            });
                        }
                    });
                    prefs.edit().putBoolean("sent_" + prefKey(file), true).apply();
                    done++;
                    confirmed += length;
                    final int saved = done;
                    final long ack = confirmed;
                    main.post(() -> {
                        if (generation != ticket || cancelled) return;
                        screen.link = "手机已保存 " + saved + " / " + batch.size();
                        screen.batchPercent = (int)Math.min(100L,ack*100L/total);
                        screen.invalidate();
                    });
                }
            } catch (FtpSession.NameConflictException exists) {
                problem = "手机有同名文件，已停止";
            } catch (IOException e) {
                String message = e.getMessage();
                problem = message != null && message.contains("530") ? "配对码错误，请按 C2 修改" :
                        message != null && message.contains("501") ? "本批大小有变化，请刷新" :
                        message != null && message.contains("553") ? "请检查手机保存目录或同名文件" :
                        message != null && message.contains("552") ? "请检查手机剩余空间" : "请检查网络和手机接收状态";
            } catch (RuntimeException e) {
                problem = "上传失败，请检查连接和存储卡";
            } finally {
                ftp.close();
                session = null;
            }
            final int count = done;
            final String failure = problem;
            main.post(() -> {
                if (generation != ticket) return;
                power.stop();
                screen.cancelling = false;
                screen.sending = false;
                controls.reset();
                if (exitAfterStop) { finish(); return; }
                String status = cancelled ? "已取消" : failure == null ? "上传完成" : failure;
                notice(status + "   " + count + " / " + batch.size(), !cancelled && failure != null);
                scan();
            });
        });
    }

    private void cancelUpload() {
        if (!screen.sending || cancelled) return;
        screen.cancelling = cancelled = true;
        FtpSession active = session;
        if (active != null) active.close();
        screen.invalidate();
    }

    @Override protected void onResume() {
        super.onResume();
        wifi.resume();
    }

    @Override protected void onPause() {
        wifi.pause();
        super.onPause();
    }

    @Override protected void onStop() {
        cancelUpload();
        power.stop();
        super.onStop();
    }

    @Override protected void onDestroy() {
        generation++;
        cancelUpload();
        main.removeCallbacksAndMessages(null);
        background.shutdownNow();
        power.stop();
        picker.release();
        wifi.release();
        super.onDestroy();
    }
}
