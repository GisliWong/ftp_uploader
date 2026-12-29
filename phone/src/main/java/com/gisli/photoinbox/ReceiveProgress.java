package com.gisli.photoinbox;

import java.util.Locale;

/** Independent counters for the open receiver and the currently announced camera batch. */
final class ReceiveProgress {
    private int total, done, copies, skipped;
    private long totalBytes, saved, skippedBytes, size, current, rate;
    private boolean saving;
    private String file, state;
    int sessionCount;

    ReceiveProgress() { state = "正在开启接收"; }

    void batch(int files,long bytes) {
        clearFile();
        total = files;
        totalBytes = bytes;
        done = copies = skipped = 0;
        saved = skippedBytes = 0;
        state = "已收到本批信息";
    }

    private void clearFile() {
        size = current = rate = 0;
        saving = false;
        file = null;
    }

    void file(String name,long expected) {
        clearFile();
        file = name == null ? "照片" : name;
        size = expected;
    }

    void bytes(long received,long speed) {
        current = received;
        rate = speed;
    }

    void saving() { saving = true; }

    void saved() {
        sessionCount++;
        if (total > 0) {
            saved += current;
            done++;
        }
        clearFile();
        state = "照片已保存";
    }

    void skipped(long bytes) {
        done++;
        skipped++;
        skippedBytes += bytes;
        clearFile();
        state = "已跳过同名照片";
    }

    void copy() { copies++; }

    void stopped() {
        clearFile();
        state = "本批已停止，等待下一批";
    }

    void end(boolean complete) {
        clearFile();
        if (!complete && (state.startsWith("保存失败") || state.contains("空间不足") || state.contains("不完整"))) return;
        state = complete ? "本批完成，等待下一批" : "本批中断，等待下一批";
    }

    void status(String text) {
        if (text.startsWith("连接中断") && (state.startsWith("本批中断")
                || state.startsWith("保存失败") || state.contains("空间不足") || state.contains("不完整"))) return;
        clearFile();
        if ("相机已连接".equals(text)) {
            total = done = copies = skipped = 0;
            saved = skippedBytes = totalBytes = 0;
        }
        state = text;
    }

    void disconnected() {
        if (file != null) end(false);
        else if ("相机已连接".equals(state) || "照片已保存".equals(state)) state = "等待下一批";
    }

    private static String amount(long bytes) {
        if (bytes >= 1073741824L) return String.format(Locale.US,"%.2f GB",bytes/1073741824.0);
        if (bytes >= 1048576) return String.format(Locale.US,"%.1f MB",bytes/1048576.0);
        if (bytes >= 1024) return String.format(Locale.US,"%.0f KB",bytes/1024.0);
        return bytes+" B";
    }

    boolean active() { return file != null; }
    boolean unknown() { return active() && size == 0; }
    int percent() {
        if (totalBytes == 0) return 0;
        return done == total ? 100 : (int)Math.min(99,(saved+skippedBytes+current)*100L/totalBytes);
    }

    String title() {
        if (!active()) return copies > 0 ? state + " · 另存 " + copies + " 张" : state;
        String position = total == 0 ? "" : " " + (done+1) + "/" + total;
        return (saving ? "保存中" : "接收中") + position + "  " + file;
    }

    String summary() {
        if (!active() && skipped > 0) return "本批已处理 " + done + "/" + total + " 张  ·  已保存 "
                + (done-skipped) + " 张  ·  跳过 " + skipped + " 张";
        if (!active()) return total > 0 ? "本批已存 " + done + "/" + total + " 张  ·  "
                + amount(saved) + " / " + amount(totalBytes) : "本次已保存 " + sessionCount + " 张";
        if (saving) return "正在写入相册  ·  " + amount(current);
        return (size > 0 ? Math.min(100,current*100L/size) + "%  " : "") + amount(current)
                + (size > 0 ? " / " + amount(size) : "") + (rate > 0 ? "  ·  " + amount(rate) + "/s" : "");
    }

    // The transfer page already displays the session count above this text.
    String activityStatus() {
        return active() || total > 0 ? title() + "\n" + summary() : title();
    }

    String expanded() {
        String result = summary();
        if (active() && totalBytes != 0) result += "\n整批 " + percent() + "%  ·  "
                + (skipped > 0 ? "已保存 " + (done-skipped) + " 张  ·  跳过 " + skipped + " 张"
                : amount(saved+current) + " / " + amount(totalBytes));
        if (total != 0 || active()) result += "\n本次接收已保存 " + sessionCount + " 张";
        return result;
    }
}
