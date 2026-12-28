package com.gisli.photoinbox;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.Configuration;
import android.content.res.ColorStateList;
import android.text.TextPaint;
import android.util.TypedValue;
import android.os.Bundle;
import android.view.Window;
import android.view.WindowInsets;
import android.os.Build;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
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
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private File root;
    private Gallery gallery;
    private LinearLayout content, album;
    private View brand, notifications;
    private ProgressBar progress;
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
        setContentView(R.layout.activity_inbox);
        protectEdges(getWindow(), findViewById(R.id.inbox_root));
        content = findViewById(R.id.panes);
        album = findViewById(R.id.album);
        controls = findViewById(R.id.controls);
        brand = findViewById(R.id.brand);
        state = findViewById(R.id.receiver_state);
        address = findViewById(R.id.phone_ip);
        pin = findViewById(R.id.pairing_code);
        toggle = findViewById(R.id.receive_toggle);
        destination = findViewById(R.id.folder);
        expand = findViewById(R.id.album_toggle);
        count = findViewById(R.id.album_count);
        switchIp = findViewById(R.id.change_network);
        hint = findViewById(R.id.instructions);
        notifications = findViewById(R.id.notification_settings);
        message = findViewById(R.id.status);
        progress = findViewById(R.id.batch_progress);
        if (saved != null) {
            selectedAddress = saved.getString("address");
            expanded = saved.getBoolean("expanded");
        }
        findViewById(R.id.help).setOnClickListener(v -> help());
        switchIp.setOnClickListener(v -> choose(false));
        toggle.setOnClickListener(v -> {
            if (running || pending) stop(); else choose(true);
        });
        destination.setOnClickListener(v -> chooseAlbum());
        notifications.setOnClickListener(v -> openNotifications());
        expand.setOnClickListener(v -> showAlbum(!expanded));
        folderLabel();

        FrameLayout host = findViewById(R.id.gallery_host);
        gallery = new Gallery(this, root);
        gallery.setPadding(0, 0, 0, dp(this, 8));
        host.addView(gallery, 0, new FrameLayout.LayoutParams(-1, -1));
        gallery.setEmptyView(findViewById(R.id.gallery_empty));
        gallery.setCountListener(n -> {
            count.setText(getString(R.string.inbox_count,n));
            describeAlbum(n);
        });

        // Size against the usable viewport after insets, including split-screen and resizes.
        content.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            if (r-l != or-ol || b-t != ob-ot) layout();
        });
        album.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            boolean show = expanded || content.getOrientation() == LinearLayout.HORIZONTAL
                    || b-t >= dp(this, 116);
            v.setVisibility(show ? View.VISIBLE : View.INVISIBLE);
        });
        View networkRow = (View) switchIp.getParent();
        networkRow.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            if (r > l && r-l != or-ol)
                switchIp.setMaxWidth(InboxSizing.actionMaxWidth(r-l, getResources().getDisplayMetrics().density));
        });
        address.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            if (r-l != or-ol) fitNumber(address, R.dimen.ip_size);
        });
        pin.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            if (running && r-l != or-ol) fitNumber(pin, R.dimen.pin_size);
        });
        showAlbum(expanded);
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
        out.putBoolean("expanded", expanded);
        out.putString("address", selectedAddress);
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

    static void protectEdges(Window window, View root) {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets safe = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(safe.left,safe.top,safe.right,safe.bottom);
                return insets;
            });
            root.requestApplyInsets();
        } else {
            root.setFitsSystemWindows(true);
        }
    }

    // Retain wrap_content height and normal line breaking even in a very narrow freeform window.
    private void fitNumber(TextView view, int dimension) {
        int width = view.getWidth() - view.getCompoundPaddingLeft() - view.getCompoundPaddingRight();
        if (width <= 0) return;
        TextPaint paint = new TextPaint(view.getPaint());
        float preferred = getResources().getDimension(dimension);
        paint.setTextSize(preferred);
        float needed = paint.measureText(view.getText().toString());
        float size = InboxSizing.numberSize(preferred, needed, width, getResources().getDisplayMetrics().density);
        // Hinting on some OEM fonts rounds each digit at the chosen size.
        float min = 14 * getResources().getDisplayMetrics().density;
        paint.setTextSize(size);
        while (size > min && paint.measureText(view.getText().toString()) > width - 1) {
            size = Math.max(min, size - 1);
            paint.setTextSize(size);
        }
        if (Math.abs(view.getTextSize()-size) > .1f) view.setTextSize(TypedValue.COMPLEX_UNIT_PX,size);
    }

    private void setIp(String value) {
        address.setText(value == null ? "未连接" : value);
        fitNumber(address, R.dimen.ip_size);
    }

    private void setPin(String value) {
        boolean empty = value == null;
        pin.setText(empty ? getString(R.string.pin_hint) : value);
        pin.setTextColor(getColor(empty ? R.color.inbox_muted : R.color.inbox_accent));
        if (empty) pin.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        else fitNumber(pin, R.dimen.pin_size);
    }

    private void describeAlbum(int photos) {
        expand.setContentDescription(expanded ? getString(R.string.close_album_desc)
                : getString(R.string.open_album_desc, photos));
    }

    private void showAlbum(boolean open) {
        expanded = open;
        controls.setVisibility(open ? View.GONE : View.VISIBLE);
        album.setVisibility(View.VISIBLE);
        expand.setText(open ? R.string.back_receiver : R.string.open_album);
        describeAlbum(gallery.countPhotos());
        layout();
    }

    @Override public void onBackPressed() {
        if (expanded) showAlbum(false);
        else super.onBackPressed();
    }

    private void layout() {
        float density = getResources().getDisplayMetrics().density;
        int width = Math.round(content.getWidth() / density);
        int height = Math.round(content.getHeight() / density);
        if (width <= 0 || height <= 0) return;
        boolean wide = InboxSizing.twoPanes(width,height);
        brand.setVisibility(width < 340 || getResources().getConfiguration().fontScale > 1.45f
                ? View.GONE : View.VISIBLE);
        content.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        controls.setLayoutParams(wide ? new LinearLayout.LayoutParams(dp(this, InboxSizing.controls(width)), -1)
                : new LinearLayout.LayoutParams(-1, -2));
        album.setLayoutParams(wide ? new LinearLayout.LayoutParams(0, -1, 1)
                : new LinearLayout.LayoutParams(-1, 0, 1));
        if (wide || expanded) album.setVisibility(View.VISIBLE);
        fitNumber(address,R.dimen.ip_size);
        if (running) fitNumber(pin,R.dimen.pin_size);
    }

    private void folderLabel() {
        destination.setText(getString(R.string.folder_label, AlbumStorage.label(this)));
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
                setIp(selectedAddress);
                if (!interact) return;
                if (start) {
                    begin(options.get(active));
                } else {
                    new AlertDialog.Builder(this).setTitle("选择相机可访问的地址")
                            .setSingleChoiceItems(labels, active, (dialog, index) -> {
                                selectedAddress = labels[index];
                                setIp(selectedAddress);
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
        switchIp.setVisibility(View.GONE);
        try {
            ReceiveService.start(this, ip.getHostAddress());
        } catch (RuntimeException e) {
            idle("系统未允许后台接收，请回到前台重试");
            return;
        }
    }

    private void receiveHint() {
        hint.setText(R.string.active_hint);
        notifications.setVisibility(FirstRun.notifications(this) ? View.GONE : View.VISIBLE);
    }

    private void openNotifications() {
        try {
            startActivity(new android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName()));
        } catch (RuntimeException ignored) { message.setText("请在系统设置中开启通知"); }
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

    private void render(String ip, String code, int saved, String status, int percent) {
        progress.setVisibility(percent == -1 ? View.GONE : View.VISIBLE);
        progress.setIndeterminate(percent == -2);
        if (percent >= 0) progress.setContentDescription(getString(R.string.batch_progress) + " " + percent + "%");
        else progress.setContentDescription("正在接收照片");
        if (percent >= 0) progress.setProgress(percent);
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
        setIp(ip);
        pending = code == null;
        running = !pending;
        setPin(code);
        state.setText(pending ? "正在启动…" : "●  正在接收");
        state.setTextColor(GREEN);
        switchIp.setVisibility(View.GONE);
        toggle.setText(pending ? "取消" : "停止接收");
        toggle.setTextColor(WHITE);
        toggle.setBackgroundTintList(ColorStateList.valueOf(getColor(R.color.inbox_stop)));
        receiveHint();
        message.setText(status);
    }

    private void idle(String status) {
        pending = running = false;
        state.setText("●  接收已关闭");
        state.setTextColor(MUTED);
        switchIp.setVisibility(View.VISIBLE);
        setIp(selectedAddress);
        setPin(null);
        toggle.setText("开启接收");
        toggle.setTextColor(getColor(R.color.inbox_ink));
        toggle.setBackgroundTintList(ColorStateList.valueOf(getColor(R.color.inbox_accent)));
        notifications.setVisibility(View.GONE);
        progress.setVisibility(View.GONE);
        hint.setText(R.string.address_hint);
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
            "相机收片  v1.4\ncom.gisli.photoinbox\nAndroid 8.0 及以上\n\n"
                + "与 A7R II 机内 FTP Uploader 配套，在局域网接收、浏览和导出 JPG 与 ARW 原片。\n\n"
                + "本应用独立开发，与索尼无隶属关系。应用代码、图标和商标归各自权利人。接收与导出照片不改变照片的权利归属。\n\n"
                + "机内配套应用使用 Noto Sans SC 字体及 Lucide 图标，许可文本随相机安装包提供。"
        };
        new AlertDialog.Builder(this).setTitle("相机收片  v1.4")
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
}
