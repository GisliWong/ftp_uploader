package com.gisli.photoinbox;

import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Locale;
import java.util.regex.Pattern;

/** Single-client, upload-only FTP for the camera's STOR, SIZE, RNFR, RNTO sequence. */
public final class PhotoServer {
    public interface Listener {
        void onStatus(String message);
        void onReceived(File file);
        default void onConnection(boolean connected) {}
        default void onBatch(int count, long bytes) {}
        default void onFile(String name, long bytes) {}
        default void onProgress(long bytes, long bytesPerSecond) {}
        default void onSaving() {}
        default void onBatchEnd(boolean complete) {}
        default void onBatchStopped() {}
        default void onCopy() {}
        // Runs on the worker before RNTO succeeds. Default behavior preserves the local inbox.
        default PhotoNames.Result save(File pending, File finalFile, String alias, PhotoNames.Policy policy) throws IOException {
            return PhotoNames.publishPrivate(pending, finalFile, policy);
        }
        default boolean exists(File target, String exif, String alias) throws IOException {
            return Files.isRegularFile(target.toPath(), LinkOption.NOFOLLOW_LINKS);
        }
        default void onSkipped(long bytes) {}
        default boolean external() { return false; }
        default void onFailure() { onStatus("接收已中断，请重新开启"); }
    }

    private static final Pattern PHOTO =
            Pattern.compile("[A-Za-z0-9_-][A-Za-z0-9_.-]{0,190}\\.(?i:jpe?g|arw)");
    private static final Pattern PART = Pattern.compile("[A-Za-z0-9_.-]{1,200}\\.part");
    private static final long MIB = 1024 * 1024;
    private final File root;
    private final String user, password;
    private final Listener listener;
    // The worker publishes sockets before blocking so stop() can interrupt all I/O.
    private volatile boolean stopped;
    private ServerSocket server;
    private volatile ServerSocket passive;
    private volatile Socket control, data;

    public PhotoServer(File root, String user, String password, Listener listener) {
        this.root = root;
        this.user = user;
        this.password = password;
        this.listener = listener;
    }

    /** Call off the UI thread. Each instance may be started only once. */
    public synchronized int start(InetAddress bindAddress, int port) throws IOException {
        if (stopped || server != null) throw new IOException("请重新启动接收服务");
        if (!(bindAddress instanceof Inet4Address) ||
                !(bindAddress.isSiteLocalAddress() || bindAddress.isLoopbackAddress())) {
            throw new IOException("请选择局域网 IPv4 地址");
        }
        if (user == null || password == null || user.trim().isEmpty() || password.trim().isEmpty()
                || "anonymous".equalsIgnoreCase(user)) throw new IOException("需要专用账号和密码");
        if (!root.isDirectory() && !root.mkdirs()) throw new IOException("无法创建照片目录");
        server = new ServerSocket();
        try {
            server.setReuseAddress(true);
            server.bind(new InetSocketAddress(bindAddress, port), 1);
            // Only remove our own incomplete files left by an earlier process death.
            try (DirectoryStream<Path> paths = Files.newDirectoryStream(
                    root.toPath(), ".pmca-recv-*.part")) {
                for (Path path : paths) Files.deleteIfExists(path);
            }
            Thread worker = new Thread(new Runnable() {
                @Override public void run() { listen(); }
            }, "PhotoServer");
            worker.start();
            return server.getLocalPort();
        } catch (IOException | RuntimeException e) {
            stop();
            throw e;
        }
    }

    public synchronized void stop() {
        stopped = true;
        close(server);
        close(control);
        close(passive);
        close(data);
    }

    private static void close(Closeable socket) {
        if (socket != null) {
            try { socket.close(); } catch (IOException ignored) {}
        }
    }

    private void listen() {
        try {
            while (!stopped) {
                control = server.accept();
                try (Socket client = control) {
                    if (stopped) return;
                    client.setSoTimeout(10000);
                    client.setTcpNoDelay(true);
                    new Session(client).run();
                } catch (IOException e) {
                    if (!stopped) listener.onStatus("连接中断，等待相机重连");
                } finally {
                    close(passive);
                    passive = null;
                    control = null;
                    listener.onConnection(false);
                }
            }
        } catch (IOException e) {
            if (!stopped) listener.onFailure();
        } finally {
            stop();
        }
    }

    private final class Session {
        private final Socket client;
        private final InputStream input;
        private final OutputStream output;
        private File pending;
        private String pendingName;
        private boolean checked, renaming;
        // Login lasts for this socket. A batch begins only with XBATCH and ends on its last commit.
        private String task, announced, sizeHint;
        private int files, processed;
        private boolean policySet;
        private PhotoNames.Policy policy = PhotoNames.Policy.COPY;
        private String expectedAlias;
        private long total, processedBytes, expected;

        Session(Socket client) throws IOException {
            this.client = client;
            input = new BufferedInputStream(client.getInputStream());
            output = client.getOutputStream();
        }

        void run() throws IOException {
            boolean userOk = false, loggedIn = false;
            reply("220 Photo Inbox BATCH/1");
            try {
                for (int count = 0; count < 1000000 && !stopped; count++) {
                    String line = readLine();
                    if (line == null || stopped) break;
                    int split = line.indexOf(' ');
                    String verb = (split < 0 ? line : line.substring(0, split)).toUpperCase(Locale.US);
                    String arg = split < 0 ? "" : line.substring(split + 1);
                    if ("QUIT".equals(verb)) {
                        reply("221 Bye");
                        break;
                    }
                    if (!loggedIn) {
                        if (count >= 6) break;
                        if ("USER".equals(verb)) {
                            userOk = user.equals(arg);
                            reply("331 Password required");
                        } else if ("PASS".equals(verb)) {
                            if (!userOk || !password.equals(arg)) {
                                reply("530 Login failed");
                                listener.onStatus("登录失败，请检查相机的账号和密码");
                                try { Thread.sleep(750); } catch (InterruptedException ignored) {}
                                return;
                            }
                            client.setSoTimeout(60000);
                            loggedIn = true;
                            reply("230 Logged in");
                            listener.onConnection(true);
                            listener.onStatus("相机已连接");
                        } else {
                            reply("530 Login required");
                        }
                    } else {
                        command(verb, arg);
                    }
                }

            } finally {
                if (task != null) listener.onBatchEnd(false);
                discard();
            }
        }

        private long positive(String field) {
            if (field.length() > 15 || !field.matches("[1-9][0-9]*")) return -1;
            return Long.parseLong(field);
        }

        private void beginBatch(String arg) throws IOException {
            String[] f = arg.split(" ",-1);
            if (task != null || pending != null || f.length != 3 || !f[0].matches("[a-f0-9-]{36}")) {
                reply("503 Bad batch state");
                return;
            }
            long n = positive(f[1]), bytes = positive(f[2]);
            if (n < 1 || n > 100000 || bytes < n || bytes > n * 512 * MIB) {
                reply("501 Invalid batch size");
                return;
            }
            task = f[0];
            resetPolicy();
            files = (int)n;
            total = bytes;
            processedBytes = expected = processed = 0;
            sizeHint = announced = null;
            listener.onBatch(files,total);
            reply("200 READY " + task);
        }

        private void fileInfo(String arg) throws IOException {
            boolean dateRequired = policy == PhotoNames.Policy.SKIP && listener.external();
            String[] f = arg.split(" ",-1);
            if (task == null || pending != null || announced != null || f.length != (dateRequired ? 6 : 4)
                    || !task.equals(f[0]) || positive(f[1]) != processed+1 || !PHOTO.matcher(f[3]).matches()) {
                reply("503 Bad file state");
                return;
            }
            long bytes = positive(f[2]);
            long remaining = total - processedBytes - bytes;
            long later = files - processed - 1;
            if (bytes <= 0 || bytes > 512 * MIB || remaining < later || remaining > later * 512 * MIB) {
                reply("501 Invalid file size");
                return;
            }
            String alias = dateRequired ? f[5] : null;
            String day = dateRequired && !"-".equals(f[4]) ? f[4] : null;
            if (dateRequired && (!PART.matcher(alias).matches() ||
                    (day != null && !day.matches("[0-9]{4}:[0-9]{2}:[0-9]{2}")))) {
                reply("501 Invalid date metadata");
                return;
            }
            if (policy == PhotoNames.Policy.SKIP) {
                boolean present;
                try {
                    present = listener.exists(new File(root, f[3]), day, alias);
                } catch (IOException | RuntimeException unavailable) {
                    listener.onStatus("保存失败，无法检查目标文件夹");
                    reply("553 Destination unavailable");
                    return;
                }
                if (present) {
                    expected = bytes;
                    acknowledge(null, true);
                    return;
                }
            }
            if (root.getUsableSpace() < bytes + 32*MIB) {
                listener.onStatus("手机临时空间不足");
                reply("552 Insufficient storage");
                return;
            }
            expectedAlias = alias;
            announced = f[3];
            expected = bytes;
            reply("200 File ready");
        }

        private void resetPolicy() {
            policy = PhotoNames.Policy.COPY;
            policySet = false;
            expectedAlias = null;
        }

        // A skip closes exactly one batch position, without a new photo or any saved bytes.
        private void acknowledge(File target, boolean skipped) throws IOException {
            String ack = "250 Saved";
            boolean finished = false;
            if (task != null) {
                processedBytes += expected;
                processed++;
                ack = (skipped ? "250 SKIPPED " : "250 SAVED ") + task + " " + processed + " " + processedBytes;
                finished = processed == files;
                if (finished) {
                    task = null;
                    resetPolicy();
                }
            }
            if (skipped) listener.onSkipped(expected);
            else listener.onReceived(target);
            expectedAlias = sizeHint = announced = null;
            expected = 0;
            if (finished) listener.onBatchEnd(true);
            reply(ack);
        }

        private void command(String verb, String arg) throws IOException {
            boolean canRename = renaming;
            renaming = false;
            switch (verb) {
                case "XBATCH": beginBatch(arg); break;
                case "XPOLICY":
                    if (task == null || processed != 0 || policySet || announced != null || pending != null
                            || !(arg.equals(task + " COPY") || arg.equals(task + " REPLACE")
                            || arg.equals(task + " SKIP"))) {
                        reply("503 Invalid batch policy");
                        break;
                    }
                    policySet = true;
                    policy = PhotoNames.Policy.valueOf(arg.substring(task.length()+1));
                    String options = policy == PhotoNames.Policy.SKIP
                            ? (listener.external() ? " SKIP DATE" : " SKIP") : "";
                    reply("200 POLICY " + task + options);
                    break;
                case "XSTOP":
                    if (task == null || !task.equals(arg) || pending != null || announced != null) {
                        reply("503 File not committed");
                        break;
                    }
                    task = null;
                    resetPolicy();
                    listener.onBatchStopped();
                    reply("200 Stopped");
                    break;
                case "XFILE": fileInfo(arg); break;
                case "NOOP": reply("200 OK"); break;
                case "SYST": reply("215 UNIX Type: L8"); break;
                case "PWD": reply("257 \"/\""); break;
                case "CWD":
                    reply("/".equals(arg) || ".".equals(arg) || "./".equals(arg)
                            ? "250 Directory changed" : "550 Root only");
                    break;
                case "TYPE":
                    reply("I".equalsIgnoreCase(arg) ? "200 Binary" : "504 Use binary mode");
                    break;
                case "PASV": case "EPSV": openPassive("EPSV".equals(verb)); break;
                case "STOR": store(arg); break;
                case "SIZE":
                    if (task == null && pending == null && PHOTO.matcher(arg).matches()) sizeHint = arg;
                    if (arg.equals(pendingName)) {
                        checked = true;
                        reply("213 " + pending.length());
                    } else if (!listener.external() && PHOTO.matcher(arg).matches() && Files.isRegularFile(
                            new File(root, arg).toPath(), LinkOption.NOFOLLOW_LINKS)) {
                        reply("213 " + new File(root, arg).length());
                    } else {
                        reply("550 Unavailable");
                    }
                    break;
                case "RNFR":
                    renaming = checked && arg.equals(pendingName);
                    reply(renaming ? "350 Ready" : "550 Check temporary file size first");
                    break;
                case "RNTO":
                    if (!canRename || !PHOTO.matcher(arg).matches()
                            || (task != null && (!arg.equals(announced) || pending.length() != expected))) {
                        reply("550 Invalid photo destination");
                        break;
                    }
                    File target = new File(root, arg);
                    PhotoNames.Result result;
                    try {
                        listener.onSaving();
                        result = listener.save(pending, target, pendingName, policy);
                        if (result == PhotoNames.Result.COPY) listener.onCopy();
                        if (result == PhotoNames.Result.SKIPPED) discard();
                    } catch (IOException | RuntimeException e) {
                        listener.onStatus("保存失败，请检查文件夹权限和剩余空间");
                        reply(listener.external() ? "553 Destination unavailable" : "550 Destination unavailable");
                        break;
                    }
                    pending = null;
                    pendingName = null;
                    checked = false;
                    acknowledge(target, result == PhotoNames.Result.SKIPPED);
                    break;
                default: reply("502 Unsupported command");
            }
        }

        private void openPassive(boolean extended) throws IOException {
            close(passive);
            passive = new ServerSocket();
            if (stopped) throw new IOException("Stopped");
            InetAddress local = client.getLocalAddress();
            passive.bind(new InetSocketAddress(local, 0), 1);
            passive.setSoTimeout(12000);
            int port = passive.getLocalPort();
            if (extended) {
                reply("229 Entering Extended Passive Mode (|||" + port + "|)");
            } else {
                reply("227 Entering Passive Mode (" + local.getHostAddress().replace('.', ',')
                        + "," + (port / 256) + "," + (port % 256) + ")");
            }
        }

        private void store(String name) throws IOException {
            if (passive == null) {
                reply("425 Use PASV first");
                return;
            }
            // The client-supplied temporary filename is only an alias, never a local path.
            try (ServerSocket port = passive) {
                if (!PART.matcher(name).matches() || pending != null || (task != null && announced == null)
                        || (expectedAlias != null && !expectedAlias.equals(name))) {
                    reply("550 Use one temporary .part file at a time");
                    return;
                }
                reply("150 Opening binary data connection");
                data = port.accept();
                try (Socket transfer = data) {
                    if (stopped || !transfer.getInetAddress().equals(client.getInetAddress())) {
                        reply("425 Data connection unavailable");
                        return;
                    }
                    transfer.setSoTimeout(30000);
                    pending = File.createTempFile(".pmca-recv-", ".part", root);
                    listener.onFile(announced != null ? announced : sizeHint,expected);
                    if (!receive(transfer.getInputStream())) {
                        discard();
                        listener.onStatus("文件过大或存储空间不足");
                        reply("552 File or storage limit");
                        return;
                    }
                    if (task != null && pending.length() != expected) {
                        discard();
                        listener.onStatus("文件接收不完整");
                        reply("426 Size mismatch");
                        return;
                    }
                }
            } finally {
                passive = null;
                data = null;
            }
            pendingName = name;
            reply("226 Transfer complete");
        }

        private boolean receive(InputStream stream) throws IOException {
            byte[] buffer = new byte[65536];
            long limit = Math.min(512 * MIB, root.getUsableSpace() - 32 * MIB);
            long size = 0, started = System.nanoTime(), last = started, previous = 0;
            long speed = 0;
            try (FileOutputStream file = new FileOutputStream(pending)) {
                int count;
                while ((count = stream.read(buffer)) != -1) {
                    size += count;
                    if (size > limit || stopped || System.nanoTime() - started > 900_000_000_000L) {
                        return false;
                    }
                    file.write(buffer, 0, count);
                    long now = System.nanoTime();
                    if (now - last >= 450000000L) {
                        speed = (size - previous) * 1000000000L / (now-last);
                        listener.onProgress(size,speed);
                        last = now;
                        previous = size;
                    }
                }
                file.getFD().sync();
                if (speed == 0) speed = size * 1000000000L / Math.max(1000000L,System.nanoTime()-started);
                listener.onProgress(size,speed);
            }
            return size > 0;
        }

        private void discard() throws IOException {
            if (pending != null) Files.deleteIfExists(pending.toPath());
            pending = null;
            pendingName = null;
            checked = false;
        }

        private void reply(String line) throws IOException {
            output.write((line + "\r\n").getBytes(StandardCharsets.US_ASCII));
            output.flush();
        }

        private String readLine() throws IOException {
            StringBuilder line = new StringBuilder();
            long started = System.nanoTime();
            while (line.length() < 512 && System.nanoTime() - started < 60_000_000_000L) {
                int c = input.read();
                if (c < 0) return null;
                if (c == '\r' && input.read() == '\n') return line.toString();
                if (c == '\n') return line.toString();
                if (c < 32 || c > 126) break;
                line.append((char) c);
            }
            throw new IOException("Invalid FTP command");
        }
    }
}
