package com.gisli.photoinbox;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static com.gisli.photoinbox.Gallery.*;

/** Album and controls for the local receiver. */
public final class MainActivity extends Activity {
    private static final int BG = 0xff101316, PANEL = 0xff1c2227, INK = 0xff18200f;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private File root;
    private Gallery gallery;
    private LinearLayout content;
    private ScrollView controls;
    private TextView state, address, pin, message, toggle, count, expand, switchIp, hint;
    private boolean running, pending, expanded;
    private String selectedAddress;
    private int generation;
    private int received;
    private FirstRun guide;
    private TextView destination;
    private static final int PICK_ALBUM = 74;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        guide = new FirstRun(this, saved);
        root = new File(getFilesDir(), "photos");
        LinearLayout frame = column();
        frame.setBackgroundColor(BG);
        frame.setFitsSystemWindows(true);
        setContentView(frame);
        LinearLayout title = row();
        title.setPadding(d(16), d(6), d(10), d(6));
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_launcher);
        title.addView(icon, d(38), d(38));
        TextView name = text("相机收片", 22, WHITE, true);
        name.setPadding(d(10), 0, 0, 0);
        title.addView(name, weight());
        title.addView(button("帮助与关于", MUTED, BG, v -> help()), d(108), d(48));
        frame.addView(title, -1, -2);
        content = new LinearLayout(this);
        frame.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));

        controls = new ScrollView(this);
        controls.setVerticalScrollBarEnabled(false);
        LinearLayout card = column();
        card.setBackground(round(PANEL, 22));
        card.setPadding(d(18), d(12), d(18), d(18));
        controls.setPadding(d(16), 0, d(16), 0);
        controls.addView(card, -1, -2);
        content.addView(controls);
        LinearLayout line = row();
        state = text("", 14, GREEN, true);
        line.addView(state, weight());
        switchIp = button("切换网络", MUTED, PANEL, v -> choose(false));
        line.addView(switchIp, d(88), d(46));
        card.addView(line, -1, -2);
        LinearLayout values = row();
        address = value(values, "手机 IP 地址", 1.6f);
        pin = value(values, "配对码", 1);
        pin.setTextColor(GREEN);
        card.addView(values, -1, d(70));
        hint = text("", 12, MUTED, false);
        hint.setPadding(0, d(6), 0, d(14));
        card.addView(hint, -1, -2);
        toggle = button("", INK, GREEN, v -> {
            if (running || pending) stop();
            else choose(true);
        });
        toggle.setTextSize(16);
        card.addView(toggle, -1, d(50));
        destination = button("", MUTED, PANEL, v -> chooseAlbum());
        destination.setSingleLine(true);
        destination.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        card.addView(destination, -1, d(46));
        folderLabel();

        LinearLayout album = column();
        content.addView(album, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout heading = row();
        heading.setPadding(d(18), 0, d(10), 0);
        heading.addView(text("收到的照片", 18, WHITE, true), -2, -2);
        count = text("", 14, MUTED, false);
        count.setPadding(d(10), 0, 0, 0);
        heading.addView(count, weight());
        expand = button("展开相册", GREEN, BG, v -> { expanded = !expanded; layout(); });
        heading.addView(expand, d(88), d(48));
        album.addView(heading, -1, d(56));
        gallery = new Gallery(this, root);
        gallery.setCountListener(n -> count.setText(n + " 张"));
        gallery.setPadding(d(12), 0, d(12), d(6));
        album.addView(gallery, new LinearLayout.LayoutParams(-1, 0, 1));

        message = text("", 13, MUTED, false);
        message.setGravity(Gravity.CENTER);
        message.setMaxLines(3);
        message.setPadding(d(8), d(8), d(8), d(10));
        message.setBackgroundColor(PANEL);
        frame.addView(message, -1, -2);
        layout();
        idle("仅用于可信局域网  ·  FTP 明文传输");
    }

    private final ReceiveService.Observer observer = this::render;

    @Override protected void onStart() {
        super.onStart();
        ReceiveService.attach(observer);
    }

    @Override protected void onResume() {
        super.onResume();
        gallery.refresh();
        if (!running && !pending) discover(false, false);
        else receiveHint();
        guide.resume();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        guide.save(out);
        super.onSaveInstanceState(out);
    }

    @Override protected void onStop() {
        generation++;
        ReceiveService.detach(observer);
        super.onStop();
    }

    @Override protected void onDestroy() {
        guide.close();
        gallery.release();
        io.shutdownNow();
        super.onDestroy();
    }

    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        layout();
    }

    private void layout() {
        Configuration c = getResources().getConfiguration();
        boolean wide = c.screenWidthDp >= 640 && c.screenWidthDp > c.screenHeightDp;
        content.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        controls.setVisibility(expanded ? View.GONE : View.VISIBLE);
        controls.setLayoutParams(wide ? new LinearLayout.LayoutParams(d(356), -1) :
                new LinearLayout.LayoutParams(-1, Math.min(d(344), d(c.screenHeightDp * .57f))));
        content.getChildAt(1).setLayoutParams(wide ? weight() : new LinearLayout.LayoutParams(-1, 0, 1));
        expand.setText(expanded ? "接收设置" : "展开相册");
        gallery.setNumColumns(Math.max(3, (c.screenWidthDp - (wide && !expanded ? 356 : 0)) / 118));
    }

    private void folderLabel() {
        destination.setText("保存位置  ·  " + AlbumStorage.label(this) + "   ›");
    }

    private void chooseAlbum() {
        if (running || pending) {
            message.setText("更改目录前请先停止接收");
            return;
        }
        new AlertDialog.Builder(this).setTitle("保存位置")
                .setMessage("当前目录为 " + AlbumStorage.label(this)
                        + "。自选目录按相机日期建子文件夹并保留原文件名。仅影响新照片，建议选择本机文件夹。")
                .setPositiveButton("选择文件夹", (dialog, which) -> pickAlbum())
                .setNeutralButton("应用内相册", (dialog, which) -> {
                    AlbumStorage.internal(this);
                    folderLabel();
                    gallery.refresh();
                    message.setText("新照片将保存到应用内相册");
                })
                .setNegativeButton("取消", null).show();
    }

    boolean pickAlbum() {
        if (running || pending) {
            message.setText("请先停止接收，再更改保存位置");
            return false;
        }
        try {
            startActivityForResult(new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT_TREE)
                    .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                            | android.content.Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                            | android.content.Intent.FLAG_GRANT_PREFIX_URI_PERMISSION), PICK_ALBUM);
            return true;
        } catch (RuntimeException unsupported) {
            message.setText("无法打开文件夹选择器");
            return false;
        }
    }

    @Override protected void onActivityResult(int request, int result, android.content.Intent data) {
        super.onActivityResult(request,result,data);
        if (request != PICK_ALBUM) {
            guide.permissionResult(request);
            return;
        }
        if (result != RESULT_OK || running || pending) {
            guide.storageResult(false, "保存位置未更改。");
            return;
        }
        try {
            AlbumStorage.choose(this,data);
            folderLabel();
            gallery.refresh();
            message.setText("保存位置已更新，按拍摄日期建目录");
            guide.storageResult(true,"");
        } catch (java.io.IOException | RuntimeException error) {
            message.setText("未取得读写权限，原保存位置不变");
            guide.storageResult(false,"没有取得文件夹读写权限，请另选目录。");
        }
    }

    private void choose(boolean start) {
        if (!running && !pending) discover(true, start);
    }

    private void discover(boolean interact, boolean start) {
        int ticket = ++generation;
        io.execute(() -> {
            List<InetAddress> options = new ArrayList<>();
            try {
                for (NetworkInterface net : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                    if (!net.isUp() || net.isLoopback() || net.isPointToPoint()) continue;
                    String name = net.getName();
                    if (name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("tun")) continue;
                    for (InetAddress ip : Collections.list(net.getInetAddresses())) {
                        if (ip instanceof Inet4Address && ip.isSiteLocalAddress()) {
                            if (name.startsWith("wlan") || name.startsWith("ap")) options.add(0, ip);
                            else options.add(ip);
                        }
                    }
                }
            } catch (SocketException | SecurityException ignored) {}
            runOnUiThread(() -> {
                if (generation != ticket || isFinishing()) return;
                if (options.isEmpty()) {
                    selectedAddress = null;
                    idle("未找到局域网地址，请连接 Wi-Fi 或打开手机热点");
                    return;
                }
                String[] labels = new String[options.size()];
                int active = 0;
                for (int i = 0; i < options.size(); i++) {
                    labels[i] = options.get(i).getHostAddress();
                    if (labels[i].equals(selectedAddress)) active = i;
                }
                selectedAddress = labels[active];
                address.setText(selectedAddress);
                if (!interact) return;
                if (start) {
                    begin(options.get(active));
                } else {
                    new AlertDialog.Builder(this).setTitle("选择相机可访问的地址")
                            .setSingleChoiceItems(labels, active, (dialog, index) -> {
                                selectedAddress = labels[index];
                                address.setText(selectedAddress);
                                dialog.dismiss();
                            }).setNegativeButton("取消", null).show();
                }
            });
        });
    }

    private void begin(InetAddress ip) {
        generation++;
        pending = true;
        state.setText("正在启动…");
        toggle.setText("取消");
        switchIp.setVisibility(View.INVISIBLE);
        try {
            ReceiveService.start(this, ip.getHostAddress());
        } catch (RuntimeException e) {
            idle("系统未允许后台接收，请回到前台重试");
            return;
        }
    }

    private void receiveHint() {
        hint.setText(FirstRun.notifications(this)
                ? "可切到后台，收片结束后请在这里或通知栏停止接收"
                : "建议开启通知以查看后台进度，点此设置");
        hint.setOnClickListener(v -> {
            if (!FirstRun.notifications(this)) {
                try {
                    startActivity(new android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName()));
                } catch (RuntimeException ignored) { message.setText("请在系统设置中开启通知"); }
            }
        });
    }

    @Override public void onRequestPermissionsResult(int request, String[] names, int[] grants) {
        super.onRequestPermissionsResult(request,names,grants);
        guide.permissionResult(request);
        if (running || pending) receiveHint();
    }

    private void stop() {
        generation++;
        ReceiveService.stop(this);
    }

    private void render(String ip, String code, int saved, String status) {
        generation++;
        if (ip == null) {
            idle(status);
            gallery.refresh();
            return;
        }
        if (saved != received) gallery.refresh();
        received = saved;
        if (running && code != null && code.contentEquals(pin.getText()) && ip.equals(selectedAddress)) {
            message.setText(status);
            return;
        }
        selectedAddress = ip;
        address.setText(ip);
        pending = code == null;
        running = !pending;
        pin.setText(pending ? "——" : code);
        state.setText(pending ? "正在启动…" : "●  正在接收");
        state.setTextColor(GREEN);
        switchIp.setVisibility(View.INVISIBLE);
        toggle.setText(pending ? "取消" : "停止接收");
        toggle.setTextColor(WHITE);
        toggle.setBackground(round(0xff394149, 14));
        receiveHint();
        message.setText(status);
    }

    private void idle(String status) {
        pending = running = false;
        state.setText("●  接收已关闭");
        state.setTextColor(MUTED);
        switchIp.setVisibility(View.VISIBLE);
        address.setText(selectedAddress == null ? "未连接" : selectedAddress);
        pin.setText("——");
        toggle.setText("开启接收");
        toggle.setTextColor(INK);
        toggle.setBackground(round(GREEN, 14));
        hint.setOnClickListener(null);
        hint.setText("连接同一 Wi-Fi，或让相机连接手机热点");
        message.setText(status);
    }

    private void help() {
        String[] sections = {"连接相机", "选图和按文件夹上传", "保存位置与相册", "后台接收与故障排查", "应用信息与版权"};
        String[] details = {
            "让相机连接手机的 2.4 GHz 热点，或让两台设备加入同一可信 Wi-Fi。\n\n"
                + "选择保存位置，点开启接收。在相机端 FTP Uploader 用 C1 填手机 IP，C2 填六位配对码，Fn 保存。手机有多个地址时先点切换网络。\n\n"
                + "FTP 使用被动模式，端口 2121，账号 camera，根目录 /。配对码就是密码，同一次接收可连续传多批，只有重新开启接收时才会更新。照片和配对码明文传输，请只使用可信局域网。",
            "相机按 C3 选 JPEG、RAW 或两者，Fn 刷新，在开始上传中选择上传方式。\n\n"
                + "选图时左右换图，上下翻页。按文件夹上传时上下移动，左右翻页。中央键可跨页勾选多项，Fn 查看数量，再确认开始。全部待传会发送当前格式下所有未上传的文件。最终确认后才提交本批信息。相机 1.6 起可在通知中查看单张和整批进度。\n\n"
                + "相机按 MENU 可中止。已完成的文件会保留，卡上原片不会被删除。相机主页按 C4 可查看说明。",
            "停止接收后，点保存位置可指定本机文件夹。选择只影响新照片。默认应用内相册会随卸载或清除数据而删除，重要照片请先导出原图。\n\n"
                + "自选目录会保留相机日期目录和原文件名。例如 10061228 表示编号 100、年份末位 6、12 月 28 日。普通目录先读拍摄日期，再用相机文件日期，最后用接收日期。\n\n"
                + "相册显示应用内照片和当前授权目录的照片。点开可滑动、缩放或导出原图。部分 ARW 无内嵌预览，原片仍可导出。",
            "开启接收后可切换应用。建议允许通知，完成后在通知栏或接收页停止接收。若锁屏断线，请检查后台耗电限制和热点自动关闭设置。\n\n"
                + "网络变化或服务被系统停止时，重新开启接收并在相机更新 IP 和配对码。同名文件不会覆盖，请检查目标目录、写入权限和剩余空间。",
            "相机收片  v1.3\ncom.gisli.photoinbox\nAndroid 8.0 及以上\n\n"
                + "与 A7R II 机内 FTP Uploader 配套，在局域网接收、浏览和导出 JPG 与 ARW 原片。\n\n"
                + "本应用独立开发，与索尼无隶属关系。应用代码、图标和商标归各自权利人。接收与导出照片不改变照片的权利归属。\n\n"
                + "机内配套应用使用 Noto Sans SC 字体及 Lucide 图标，许可文本随相机安装包提供。"
        };
        new AlertDialog.Builder(this).setTitle("相机收片  v1.3")
                .setItems(sections, (dialog, i) -> {
                    boolean about = i == sections.length-1;
                    AlertDialog page = new AlertDialog.Builder(this).setTitle(sections[i])
                            .setMessage(about ? FirstRun.project("\n\n" + details[i]) : details[i])
                            .setNegativeButton("返回目录", (d, which) -> help())
                            .setPositiveButton("关闭", null).show();
                    if (about) FirstRun.links(page);
                })
                .setNeutralButton("重新设置", (dialog, which) -> {
                    if (running || pending) message.setText("请先停止接收，再重新设置");
                    else guide.restart();
                })
                .setNegativeButton("关闭", null).show();
    }

    private TextView value(LinearLayout parent, String caption, float weight) {
        LinearLayout group = column();
        group.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(group, new LinearLayout.LayoutParams(0, -1, weight));
        group.addView(text(caption, 12, MUTED, false));
        TextView number = text("", 24, WHITE, true);
        number.setSingleLine(true);
        number.setPadding(0, d(6), d(6), 0);
        number.setAutoSizeTextTypeUniformWithConfiguration(12, 24, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        group.addView(number, -1, d(40));
        return number;
    }

    private int d(float n) { return dp(this, n); }

    private LinearLayout column() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    private LinearLayout row() {
        LinearLayout view = new LinearLayout(this);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    private LinearLayout.LayoutParams weight() { return new LinearLayout.LayoutParams(0, -1, 1); }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(d(radius));
        shape.setColor(color);
        return shape;
    }

    private TextView text(String value, float sp, int color, boolean bold) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(sp);
        text.setGravity(Gravity.CENTER_VERTICAL);
        text.setTextColor(color);
        if (bold) text.setTypeface(Typeface.DEFAULT_BOLD);
        text.setEllipsize(TextUtils.TruncateAt.END);
        text.setMaxLines(2);
        return text;
    }

    private TextView button(String value, int color, int bg, View.OnClickListener onClick) {
        TextView button = text(value, 14, color, true);
        button.setGravity(Gravity.CENTER);
        button.setBackground(round(bg, 14));
        button.setFocusable(true);
        button.setOnClickListener(onClick);
        return button;
    }
}
