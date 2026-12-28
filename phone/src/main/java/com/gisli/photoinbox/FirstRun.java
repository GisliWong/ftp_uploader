package com.gisli.photoinbox;

import android.Manifest;
import android.app.AlertDialog;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.method.LinkMovementMethod;
import android.text.style.URLSpan;
import android.widget.TextView;

/** The user controls all three choices. Permission and directory results can outlive an activity. */
final class FirstRun {
    private static final String PROFILE = "https://github.com/GisliWong";
    private static final String WELCOME = "本项目由 Gisli 负责。\n" + PROFILE
            + "\n\n本项目开源，免费使用。项目负责人不收取任何费用，也不从中获利。"
            + "如果你付费获取了本应用，请联系卖方。";
    private static final int NOTIFY = 75, SETTINGS = 76;
    private final MainActivity owner;
    private final SharedPreferences preferences;
    private AlertDialog current;
    private int step;
    private boolean waiting;
    private String feedback;

    FirstRun(MainActivity owner, Bundle saved) {
        this.owner = owner;
        preferences = owner.getPreferences(MainActivity.MODE_PRIVATE);
        step = saved == null ? (preferences.getBoolean("setupFinished",false) ? 0 : 1)
                : saved.getInt("welcome_step");
        waiting = saved != null && saved.getBoolean("welcome_wait");
    }

    void save(Bundle state) {
        state.putInt("welcome_step",step);
        state.putBoolean("welcome_wait",waiting);
    }

    void close() {
        if (current != null) current.dismiss();
        current = null;
    }

    void resume() {
        if (owner.isFinishing() || owner.isDestroyed() || step == 0 || waiting
                || (current != null && current.isShowing())) return;
        show(step);
    }

    static boolean notifications(MainActivity activity) {
        NotificationManager nm = activity.getSystemService(NotificationManager.class);
        NotificationChannel channel = nm.getNotificationChannel(ReceiveService.CHANNEL);
        return nm.areNotificationsEnabled() &&
                (channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE);
    }

    static CharSequence project(String extra) {
        SpannableString label = new SpannableString(WELCOME + extra);
        int offset = WELCOME.indexOf(PROFILE);
        label.setSpan(new URLSpan(PROFILE), offset, offset+PROFILE.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return label;
    }

    static void links(AlertDialog dialog) {
        TextView message = dialog.findViewById(android.R.id.message);
        if (message != null) {
            message.setMovementMethod(LinkMovementMethod.getInstance());
            message.setLinkTextColor(0xffd3f574);
        }
    }

    void restart() { show(1); }

    private void finish() {
        step = 0;
        preferences.edit().putBoolean("setupFinished",true).apply();
        close();
    }

    private void show(int page) {
        close();
        step = page;
        waiting = false;
        AlertDialog.Builder box = new AlertDialog.Builder(owner);
        String note = feedback == null ? "" : feedback + "\n\n";
        feedback = null;
        switch (step) {
            case 1:
                box.setTitle("欢迎使用相机收片")
                        .setMessage(project("\n\n先设置照片保存位置和接收通知，之后就可以从相机传图。"))
                        .setPositiveButton("开始设置", (d,w) -> show(2))
                        .setNegativeButton("稍后设置", (d,w) -> finish());
                break;
            case 2:
                box.setTitle("1 / 3    照片保存到哪里？")
                        .setMessage(note + "当前保存位置为「" + AlbumStorage.label(owner) + "」。\n\n"
                                + "建议在手机的 Pictures 下新建「相机收片」文件夹。照片会按相机日期分目录保存，卸载后仍保留。\n\n"
                                + "应用内相册无需文件权限，卸载或清除数据会删除其中的照片。更改位置仅影响新照片。")
                        .setPositiveButton("选择文件夹", (d,w) -> {
                            waiting = true;
                            if (!owner.pickAlbum()) storageResult(false,"无法打开选择器，可保留当前位置。");
                        })
                        .setNegativeButton("沿用当前位置", (d,w) -> show(3))
                        .setNeutralButton("上一步",(d,w) -> show(1));
                break;
            case 3:
                boolean enabled = notifications(owner);
                box.setTitle("2 / 3    后台传输通知")
                        .setMessage(note + "保存到「" + AlbumStorage.label(owner) + "」\n\n"
                                + (enabled ? "通知已开启。" : "建议开启通知。")
                                + "切到后台后，可在通知栏查看照片进度、速度和已保存数量，也可以随时停止接收。通知不会显示配对码。\n\n"
                                + "关闭通知仍可收片，请回到应用查看进度。若锁屏后断线，请检查系统后台耗电限制。")
                        .setPositiveButton(enabled ? "下一步" : "开启通知", (d,w) -> {
                            if (enabled) show(4); else ask();
                        })
                        .setNeutralButton("上一步", (d,w) -> show(2));
                if (!enabled) box.setNegativeButton("暂不开启", (d,w) -> show(4));
                break;
            case 4:
                box.setTitle("3 / 3    连接相机")
                        .setMessage("保存到「" + AlbumStorage.label(owner) + "」  ·  通知"
                                + (notifications(owner) ? "已开启" : "未开启")
                                + "\n\n1. 让相机和手机加入同一可信 Wi-Fi，或让相机连接手机的 2.4 GHz 热点。"
                                + "\n\n2. 点「开启接收」，记下手机 IP 和六位配对码。"
                                + "\n\n3. 相机端按 C1 填手机 IP，C2 填配对码，Fn 保存。选择「开始上传」并确认本批。下批可继续用同一配对码。"
                                + "\n\nFTP 为明文传输。收片结束后请停止接收。可从「帮助与关于」重新设置。")
                        .setPositiveButton("完成", (d,w) -> finish())
                        .setNegativeButton("上一步", (d,w) -> show(3));
                break;
            default: return;
        }
        current = box.create();
        current.setCanceledOnTouchOutside(false);
        current.setOnCancelListener(d -> {
            if (step == 1) finish(); else show(step-1);
        });
        current.show();
        if (step == 1) links(current);
    }

    private void ask() {
        waiting = true;
        try {
            if (Build.VERSION.SDK_INT >= 33 &&
                    owner.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    && (!preferences.getBoolean("asked",false)
                    || owner.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))) {
                preferences.edit().putBoolean("asked",true).apply();
                owner.requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS},NOTIFY);
                return;
            }
            NotificationManager nm = owner.getSystemService(NotificationManager.class);
            NotificationChannel channel = nm.getNotificationChannel(ReceiveService.CHANNEL);
            boolean blocked = nm.areNotificationsEnabled() && channel != null
                    && channel.getImportance() == NotificationManager.IMPORTANCE_NONE;
            Intent intent = new Intent(blocked ? Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS
                    : Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            intent.putExtra(Settings.EXTRA_APP_PACKAGE,owner.getPackageName());
            if (blocked) intent.putExtra(Settings.EXTRA_CHANNEL_ID,ReceiveService.CHANNEL);
            owner.startActivityForResult(intent,SETTINGS);
        } catch (RuntimeException unavailable) {
            feedback = "请从系统应用设置中打开相机收片的通知。";
            show(3);
        }
    }

    void storageResult(boolean ok, String status) {
        if (step != 2 || !waiting) return;
        feedback = ok ? null : status;
        show(ok ? 3 : 2);
    }

    void permissionResult(int request) {
        if ((request != NOTIFY && request != SETTINGS) || step != 3 || !waiting) return;
        if (notifications(owner)) show(4);
        else {
            feedback = "通知尚未开启，可重新设置或稍后再开。";
            show(3);
        }
    }
}
