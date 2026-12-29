package com.gisli.ftpuploader;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Timer;
import java.util.TimerTask;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One plain FTP connection for a foreground batch. Only close() may run concurrently. */
public final class FtpSession {
    public interface Progress {
        void onBytes(long totalBytesSentForThisFile);
    }

    public static final class NameConflictException extends IOException {
        private static final long serialVersionUID = 1L;

        NameConflictException() {
            super("File already exists");
        }
    }

    private static final int CONNECT_MS = 10000;
    private static final int STALL_MS = 30000;
    private static final Pattern PASV = Pattern.compile(
            "(?:^|[^0-9,])(?:[0-9]{1,3},){4}([0-9]{1,3}),([0-9]{1,3})(?![0-9,])");
    private static final Pattern EPSV = Pattern.compile(
            "\\(([!-~])\\1\\1([0-9]{1,5})\\1\\)");

    private final Socket control = new Socket();
    private Socket data;
    private Timer watchdog;
    private boolean closed;
    private volatile long lastActivity;
    private volatile boolean timedOut;
    private InputStream input;
    private OutputStream output;
    private String reply;
    private boolean supportsBatches, managed, skip, needsDate;
    private int skipped;
    public int skippedFiles() { return skipped; }
    public boolean needsCaptureDate() { return needsDate; }
    private volatile boolean stopRequested;

    /** A request closes the gate for the next file, never the socket of the current one. */
    public void requestStop() { stopRequested = true; }
    public boolean stopping() { return stopRequested; }

    public boolean uploadNext(File file, String remoteName, Progress progress) throws IOException {
        return uploadNext(file, remoteName, null, progress);
    }

    public boolean uploadNext(File file, String remoteName, String captureDate, Progress progress) throws IOException {
        if (stopRequested) return false;
        upload(file, remoteName, captureDate, progress);
        return true;
    }

    public void finishStoppedBatch() throws IOException {
        if (stopRequested && task != null && managed) {
            expect("Stop batch",send("XSTOP " + task),200);
            clearBatch();
        }
    }

    private void clearBatch() {
        task = null;
        managed = skip = needsDate = false;
    }
    private String task;
    private int totalFiles, processedFiles;
    private long totalBytes, processedBytes;

    public FtpSession() {}

    public void connect(String host, int port, String user, String password, String directory)
            throws IOException {
        boolean connected = false;
        try {
            validate(host);
            validate(user);
            validate(password);
            validate(directory);
            if (host.length() == 0 || user.length() == 0 || port < 1 || port > 65535) {
                throw new IOException("Invalid FTP settings");
            }
            startWatchdog();
            control.connect(new InetSocketAddress(host, port), CONNECT_MS);
            control.setSoTimeout(STALL_MS);
            input = new BufferedInputStream(control.getInputStream());
            output = control.getOutputStream();
            int welcome = readReply();
            expect("Welcome", welcome == 120 ? readReply() : welcome, 220);
            supportsBatches = "220 Photo Inbox BATCH/1".equals(reply);
            int login = send("USER " + user);
            expect("Login", login == 331 ? send("PASS " + password) : login, 230);
            expect("Binary mode", send("TYPE I"), 200);
            if (directory.trim().length() != 0 && !".".equals(directory)) {
                expect("Directory", send("CWD " + directory), 250);
            }
            connected = true;
        } catch (IOException error) {
            throw timedOut ? new IOException("FTP timed out") : error;
        } finally {
            if (!connected) close();
        }
    }

    /** Called for a confirmed selection, never as part of pairing. */
    public boolean beginBatch(int count, long bytes) throws IOException {
        return beginBatch(count, bytes, false);
    }

    public boolean beginBatch(int count, long bytes, boolean replace) throws IOException {
        return beginBatch(count, bytes, replace ? "REPLACE" : "COPY");
    }

    public boolean beginBatch(int count, long bytes, String policy) throws IOException {
        if (!"COPY".equals(policy) && !"REPLACE".equals(policy) && !"SKIP".equals(policy))
            throw new IOException("Invalid conflict policy");
        if (output == null || task != null || count < 1 || bytes < count)
            throw new IOException("Invalid batch");
        clearBatch();
        skipped = 0;
        if (!supportsBatches) {
            if (!"COPY".equals(policy)) throw new IOException("Update receiver");
            return false;
        }
        String id = UUID.randomUUID().toString();
        expect("Batch",send("XBATCH " + id + " " + count + " " + bytes),200);
        if (!("200 READY " + id).equals(reply)) throw new IOException("Batch not acknowledged");
        totalFiles = count;
        totalBytes = bytes;
        processedFiles = 0;
        processedBytes = 0;
        task = id;
        int response = send("XPOLICY " + id + " " + policy);
        skip = "SKIP".equals(policy);
        if (skip) {
            // Require explicit agreement. Older phones cannot make a pre-transfer decision.
            String ready = "200 POLICY " + id + " SKIP";
            needsDate = (ready + " DATE").equals(reply);
            if (!needsDate && !ready.equals(reply)) {
                close();
                throw new IOException("Update receiver");
            }
            managed = true;
        } else {
            if (response == 200 && ("200 POLICY " + id).equals(reply)) managed = true;
            else if (response != 502 && response != 500) throw new IOException("Policy rejected");
            if (!"COPY".equals(policy) && !managed) throw new IOException("Update receiver");
        }
        return true;
    }

    /** Require SIZE so a server without size verification cannot silently overwrite a photo. */
    public void upload(File file, String remoteName, Progress progress) throws IOException {
        upload(file, remoteName, null, progress);
    }

    private void upload(File file, String remoteName, String captureDate, Progress progress) throws IOException {
        boolean complete = false;
        try {
            validate(remoteName);
            if (remoteName.length() == 0 || remoteName.indexOf('/') >= 0
                    || remoteName.indexOf('\\') >= 0 || ".".equals(remoteName)
                    || "..".equals(remoteName)) {
                throw new IOException("Invalid photo name");
            }
            if (output == null) throw new IOException("FTP not connected");
            long length = file.length();
            long modified = file.lastModified();
            if (length <= 0 || !file.isFile()) throw new IOException("Photo unavailable");
            boolean receiverNames = task != null && managed;
            if (!receiverNames) remoteName = availableName(remoteName);
            // Preserve the camera's local file day as a fallback for images without EXIF.
            String shot = modified > 0 ? new java.text.SimpleDateFormat("yyyyMMdd",
                    java.util.Locale.US).format(new java.util.Date(modified)) + "-" : "";
            String temp = "pmca-" + shot + UUID.randomUUID().toString() + ".part";
            if (task != null) {
                String metadata = "XFILE " + task + " " + (processedFiles+1) + " " + length + " " + remoteName;
                if (needsDate) {
                    if (captureDate != null && !captureDate.matches("[0-9]{4}:[0-9]{2}:[0-9]{2}"))
                        throw new IOException("Invalid photo date");
                    metadata += " " + (captureDate == null ? "-" : captureDate) + " " + temp;
                }
                int answer = send(metadata);
                if (skip && answer == 250) {
                    receipt(length, true);
                    complete = true;
                    return;
                }
                expect("File metadata", answer, 200);
            }
            FileInputStream photo = new FileInputStream(file);
            try {
                transfer(photo, temp, length, progress);
            } finally {
                photo.close();
            }
            expect("Check size", send("SIZE " + temp), 213);
            if (!Long.toString(length).equals(reply.substring(3).trim())) {
                throw new IOException("Remote size mismatch");
            }
            if (file.length() != length || file.lastModified() != modified) {
                throw new IOException("Photo changed during upload");
            }
            // FTP has no portable atomic rename-if-absent. Use a dedicated server directory.
            if (!receiverNames) requireAbsent(remoteName);
            expect("Rename source", send("RNFR " + temp), 350);
            expect("Rename target", send("RNTO " + remoteName), 250);
            if (task != null) receipt(length, skip && reply.startsWith("250 SKIPPED "));
            complete = true;
        } catch (IOException error) {
            throw timedOut ? new IOException("FTP timed out") : error;
        } finally {
            // A failed STOR can leave unread completion replies on the control connection.
            if (!complete) close();
        }
    }

    // Receipts advance by logical batch position, even without a data socket.
    private void receipt(long length, boolean omitted) throws IOException {
        int next = processedFiles + 1;
        long bytes = processedBytes + length;
        String ack = (omitted ? "250 SKIPPED " : "250 SAVED ") + task + " " + next + " " + bytes;
        if (!ack.equals(reply)) throw new IOException("Missing save receipt");
        if (next == totalFiles && bytes != totalBytes) throw new IOException("Invalid batch total");
        processedFiles = next;
        processedBytes = bytes;
        if (omitted) skipped++;
        if (next == totalFiles) clearBatch();
    }

    private String availableName(String requested) throws IOException {
        int dot = requested.lastIndexOf('.');
        if (dot < 1) dot = requested.length();
        for (int i=0; i<10000; i++) {
            String name = i == 0 ? requested : requested.substring(0,dot) + "_" + i + requested.substring(dot);
            int code = send("SIZE " + name);
            if (code == 550) return name;
            expect("Check destination",code,213);
        }
        throw new NameConflictException();
    }

    private void requireAbsent(String name) throws IOException {
        int code = send("SIZE " + name);
        if (code == 213) throw new NameConflictException();
        expect("SIZE required", code, 550);
    }

    private void transfer(InputStream photo, String temp, long length, Progress progress)
            throws IOException {
        int port = passivePort();
        Socket socket = newDataSocket();
        try {
            // Never connect to an unrelated address returned in a PASV reply.
            socket.connect(new InetSocketAddress(control.getInetAddress(), port), CONNECT_MS);
            int code = send("STOR " + temp);
            if (code != 125) expect("Upload", code, 150);
            OutputStream stream = socket.getOutputStream();
            byte[] buffer = new byte[32768];
            long sent = 0;
            int count;
            while ((count = photo.read(buffer)) != -1) {
                if (sent + count > length) throw new IOException("Photo grew during upload");
                stream.write(buffer, 0, count);
                lastActivity = System.nanoTime();
                sent += count;
                if (progress != null) progress.onBytes(sent);
            }
            if (sent != length) throw new IOException("Incomplete photo");
        } finally {
            socket.close();
        }
        int code = readReply();
        if (code != 250) expect("Transfer", code, 226);
    }

    private int passivePort() throws IOException {
        if (control.getInetAddress() instanceof Inet4Address) {
            int code = send("PASV");
            if (code == 227) {
                Matcher m = PASV.matcher(reply);
                if (m.find()) {
                    int high = Integer.parseInt(m.group(1));
                    int low = Integer.parseInt(m.group(2));
                    if (high <= 255 && low <= 255 && high + low != 0) return high * 256 + low;
                }
                throw new IOException("Invalid PASV port");
            }
            if (code != 500 && code != 502 && code != 504) expect("PASV", code, 227);
        }
        expect("EPSV", send("EPSV"), 229);
        Matcher m = EPSV.matcher(reply);
        if (m.find()) {
            int port = Integer.parseInt(m.group(2));
            if (port >= 1 && port <= 65535) return port;
        }
        throw new IOException("Invalid EPSV port");
    }

    private static void validate(String value) throws IOException {
        if (value == null) throw new IOException("Missing FTP field");
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 32 || c > 126) throw new IOException("Use printable ASCII only");
        }
    }

    private int send(String command) throws IOException {
        output.write((command + "\r\n").getBytes("US-ASCII"));
        output.flush();
        return readReply();
    }

    private static void expect(String operation, int code, int expected) throws IOException {
        // Do not surface a server's arbitrary text: it could echo login fields.
        if (code != expected) throw new IOException(operation + " (FTP " + code + ")");
    }

    private int readReply() throws IOException {
        reply = readLine();
        if (!reply.matches("[1-5][0-9][0-9]([ -].*)?")) {
            throw new IOException("Invalid FTP reply");
        }
        String code = reply.substring(0, 3);
        if (reply.startsWith(code + "-")) {
            int lines = 0;
            do {
                if (++lines > 128) throw new IOException("Long FTP reply");
                reply = readLine();
            } while (!reply.startsWith(code + " "));
        }
        lastActivity = System.nanoTime();
        return Integer.parseInt(code);
    }

    private String readLine() throws IOException {
        StringBuilder line = new StringBuilder();
        while (line.length() < 4096) {
            int c = input.read();
            if (c < 0) throw new IOException("FTP disconnected");
            if (c == '\n') {
                int end = line.length();
                if (end > 0 && line.charAt(end - 1) == '\r') line.setLength(end - 1);
                return line.toString();
            }
            line.append((char) c);
        }
        throw new IOException("Long FTP reply line");
    }

    private synchronized Socket newDataSocket() throws IOException {
        if (closed) throw new IOException("FTP closed");
        data = new Socket();
        return data;
    }

    private synchronized void startWatchdog() throws IOException {
        if (closed || watchdog != null) throw new IOException("Use a new FTP session");
        // Socket read timeouts do not cover blocked writes.
        lastActivity = System.nanoTime();
        watchdog = new Timer(true);
        watchdog.schedule(new TimerTask() {
            public void run() {
                if (System.nanoTime() - lastActivity > STALL_MS * 1000000L) {
                    timedOut = true;
                    FtpSession.this.close();
                }
            }
        }, 1000, 1000);
    }

    /** Interrupt a transfer without waiting for further network replies. */
    public synchronized void close() {
        if (closed) return;
        closed = true;
        if (watchdog != null) watchdog.cancel();
        if (data != null) {
            try { data.close(); } catch (IOException ignored) {}
        }
        try { control.close(); } catch (IOException ignored) {}
    }
}
