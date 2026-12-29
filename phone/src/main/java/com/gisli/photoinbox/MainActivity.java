package com.gisli.photoinbox;

import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import androidx.activity.ComponentActivity;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The activity owns service binding, system pickers and the first-run guide across both tabs. */
public final class MainActivity extends ComponentActivity {
    private static final int PICK_ALBUM = 74;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final InboxUi ui = new InboxUi();
    private final ReceiveService.Observer observer = this::render;
    private FirstRun guide;
    private boolean running, pending;
    private String selectedAddress;
    private int generation, received;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        guide = new FirstRun(this, saved);
        if (saved != null) selectedAddress = saved.getString("address");
        ui.install(this);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        ui.showTransfer();
    }

    @Override protected void onStart() {
        super.onStart();
        ReceiveService.attach(observer);
    }

    @Override protected void onResume() {
        super.onResume();
        folderLabel();
        ui.refresh();
        ui.notifications(FirstRun.notifications(this));
        if (!running && !pending) discover(false, false);
        guide.resume();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        guide.save(out);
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
        io.shutdownNow();
        super.onDestroy();
    }

    void toggle() {
        if (running || pending) {
            generation++;
            ReceiveService.stop(this);
        } else choose(true);
    }

    void switchNetwork() { choose(false); }

    private void folderLabel() { ui.folder(AlbumStorage.label(this)); }

    private void idle(String status) {
        pending = running = false;
        ui.update(selectedAddress, null, false, 0, status, -1);
    }

    private void render(String ip, String code, int saved, String status, int percent) {
        generation++;
        if (ip == null) {
            received = 0;
            idle(status);
            ui.refresh();
            return;
        }
        if (received != saved) ui.refresh();
        received = saved;
        selectedAddress = ip;
        pending = code == null;
        running = !pending;
        ui.update(ip, code, pending, saved, status, percent);
    }

    void chooseAlbum() {
        if (running || pending) {
            ui.notice("更改目录前请先停止接收");
            return;
        }
        new AlertDialog.Builder(this).setTitle("保存位置")
                .setMessage("当前目录为 " + AlbumStorage.label(this)
                        + "。自选目录按相机日期建子文件夹并保留原文件名。仅影响新照片，建议选择本机文件夹。")
                .setPositiveButton("选择文件夹", (dialog, which) -> pickAlbum())
                .setNeutralButton("应用内相册", (dialog, which) -> {
                    AlbumStorage.internal(this);
                    folderLabel();
                    ui.refresh();
                    ui.notice("新照片将保存到应用内相册");
                })
                .setNegativeButton("取消", null).show();
    }

    boolean pickAlbum() {
        if (running || pending) {
            ui.notice("请先停止接收，再更改保存位置");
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
            ui.notice("无法打开文件夹选择器");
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
            ui.refresh();
            ui.notice("保存位置已更新，按拍摄日期建目录");
            guide.storageResult(true,"");
        } catch (java.io.IOException | RuntimeException error) {
            ui.notice("未取得读写权限，原保存位置不变");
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
                ui.address(selectedAddress);
                if (!interact) return;
                if (start) {
                    begin(options.get(active));
                } else {
                    new AlertDialog.Builder(this).setTitle("选择相机可访问的地址")
                            .setSingleChoiceItems(labels, active, (dialog, index) -> {
                                selectedAddress = labels[index];
                                ui.address(selectedAddress);
                                dialog.dismiss();
                            }).setNegativeButton("取消", null).show();
                }
            });
        });
    }

    private void begin(InetAddress ip) {
        generation++;
        pending = true;
        ui.update(ip.getHostAddress(), null, true, 0, "正在启动接收服务", -1);
        try {
            ReceiveService.start(this, ip.getHostAddress());
        } catch (RuntimeException error) {
            idle("系统未允许后台接收，请回到前台重试");
        }
    }

    void openNotifications() {
        try {
            startActivity(new android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName()));
        } catch (RuntimeException ignored) { ui.notice("请在系统设置中开启通知"); }
    }

    @Override public void onRequestPermissionsResult(int request, String[] names, int[] grants) {
        super.onRequestPermissionsResult(request,names,grants);
        guide.permissionResult(request);
        ui.notifications(FirstRun.notifications(this));
    }

    void help() {
        String[] sections = {"连接相机", "选图和按文件夹上传", "保存位置与相册", "后台接收与故障排查", "应用信息与版权"};
        String[] details = {
            "让相机连接手机的 2.4 GHz 热点，或让两台设备加入同一可信 Wi-Fi。\n\n"
                + "选择保存位置，点开启接收。在相机端 FTP Uploader 用 C1 填手机 IP，C2 填六位配对码，Fn 保存。手机有多个地址时先点切换网络。\n\n"
                + "FTP 使用被动模式，端口 2121，账号 camera，根目录 /。配对码就是密码，同一次接收可连续传多批，只有重新开启接收时才会更新。照片和配对码明文传输，请只使用可信局域网。",
            "相机按 C3（放大键）选 JPEG、RAW 或两者，Fn 刷新，在开始上传中选择上传方式。\n\n"
                + "选图时左右换图，上下翻页。按 AF/MF/AEL 拨杆中央带方格标志的影像索引键，循环切换六图、大图和十二图，也可按 C1。按 C3 可在大图和原网格之间切换。按文件夹上传时上下移动，左右翻页。中央键可跨页勾选多项，Fn 查看数量，再确认开始。全部上传会发送当前格式下扫描到的所有照片，包括已传的照片。最终确认后才提交本批信息。相机 1.6 起可在通知中查看单张和整批进度。\n\n"
                + "相机 1.7 按 MENU 确认停止后，会等本张保存再停止或退出。已完成的文件会保留，卡上原片不会被删除。相机主页按 C4 可查看说明。",
            "停止接收后，点保存位置可指定本机文件夹。选择只影响新照片。默认应用内相册会随卸载或清除数据而删除，重要照片请先导出原图。\n\n"
                + "自选目录会保留相机日期目录和原文件名。例如 10061228 表示编号 100、年份末位 6、12 月 28 日。普通目录先读拍摄日期，再用相机文件日期，最后用接收日期。\n\n"
                + "点底部「相册」查看应用内照片和当前授权目录的照片，可筛选 JPEG 或 RAW。点开可滑动、缩放或导出原图。部分 ARW 无内嵌预览，原片仍可导出。",
            "开启接收后可切换应用。建议允许通知，完成后在通知栏或接收页停止接收。若锁屏断线，请检查后台耗电限制和热点自动关闭设置。\n\n"
                + "网络变化或服务被系统停止时，重新开启接收并在相机更新 IP 和配对码。在相机上传确认页按 C3（放大键）或左右键切换本批同名处理。默认保留副本，重名时自动加编号。覆盖会在校验后替换旧文件。跳过会在发送前检查目标目录，已有同名文件就不传，即使内容不同也会跳过。若保存失败，请检查权限和空间。",
            "相机收片  v1.5\ncom.gisli.photoinbox\nAndroid 8.0 及以上\n\n"
                + "与 A7R II 机内 FTP Uploader 配套，在局域网接收、浏览和导出 JPG 与 ARW 原片。\n\n"
                + "本应用独立开发，与索尼无隶属关系。应用代码、图标和商标归各自权利人。接收与导出照片不改变照片的权利归属。\n\n"
                + "机内配套应用使用 Noto Sans SC 字体及 Lucide 图标，许可文本随相机安装包提供。"
        };
        new AlertDialog.Builder(this).setTitle("相机收片  v1.5")
                .setItems(sections, (dialog, i) -> {
                    boolean about = i == sections.length-1;
                    AlertDialog page = new AlertDialog.Builder(this).setTitle(sections[i])
                            .setMessage(about ? FirstRun.project("\n\n" + details[i]) : details[i])
                            .setNegativeButton("返回目录", (d, which) -> help())
                            .setPositiveButton("关闭", null).show();
                    if (about) FirstRun.links(page);
                })
                .setNeutralButton("重新设置", (dialog, which) -> {
                    if (running || pending) android.widget.Toast.makeText(this,
                            "请先停止接收，再重新设置", android.widget.Toast.LENGTH_SHORT).show();
                    else guide.restart();
                })
                .setNegativeButton("关闭", null).show();
    }
}
