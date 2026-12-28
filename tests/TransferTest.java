import com.gisli.ftpuploader.FtpSession;
import com.gisli.photoinbox.PhotoServer;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

/** Run against the real camera client and phone receiver on loopback, without Android. */
public final class TransferTest {
    private static final String HOST = "127.0.0.1";
    private static final String USER = "camera";
    private static final String PASSWORD = "test only";
    private static final String JPG = "100MSDCF_DSC00001.JPG";
    private static final String RAW = "100MSDCF_DSC00001.ARW";
    private static final String RETRY = "100MSDCF_DSC00002.ARW";

    private static final class Events implements PhotoServer.Listener {
        final List<String> received = new CopyOnWriteArrayList<>();
        volatile Thread worker;
        int batches, completed, aborted, files, commits;
        long expected, bytes, batchBytes, total;
        String announced;
        public void onBatch(int n,long size) {
            batches++; files=n; commits=0; batchBytes=0; total=size;
        }
        public void onFile(String name,long size) { announced=name; expected=size; bytes=0; }
        public void onProgress(long size,long speed) {
            check(size >= bytes && (expected == 0 || size <= expected),"actual progress");
            bytes=size;
        }
        public void onBatchEnd(boolean ok) {
            if (ok) {
                check(files == commits && batchBytes == total,"batch counters");
                completed++;
            } else aborted++;
        }

        public void onStatus(String message) {
            worker = Thread.currentThread();
        }

        public void onReceived(File file) {
            if (expected > 0) {
                check(file.getName().equals(announced) && expected == bytes,"metadata");
                commits++;
                batchBytes+=bytes;
            }
            received.add(file.getName());
        }
    }

    public static void main(String[] args) throws Exception {
        Path work = Files.createTempDirectory("pmca-transfer-");
        try {
            run(work);
        } finally {
            Path[] entries;
            try (Stream<Path> files = Files.walk(work)) {
                entries = files.sorted(Comparator.reverseOrder()).toArray(Path[]::new);
            }
            for (Path entry : entries) Files.delete(entry);
        }
        System.out.println("PASS: pairing without submission, JPG/ARW, receipts, independent tasks, conflict, cancel, retry and cleanup");
    }

    private static void run(Path work) throws Exception {
        Path inbox = Files.createDirectory(work.resolve("inbox"));
        byte[] jpg = new byte[131073];
        byte[] raw = new byte[2 * 1024 * 1024 + 7];
        Random random = new Random(123);
        random.nextBytes(jpg);
        random.nextBytes(raw);
        File jpegFile = Files.write(work.resolve(JPG), jpg).toFile();
        File rawFile = Files.write(work.resolve(RAW), raw).toFile();

        Events events = new Events();
        PhotoServer server = new PhotoServer(inbox.toFile(), USER, PASSWORD, events);
        InetAddress local = InetAddress.getByName(HOST);
        int port = server.start(local, 0);
        try {
            FtpSession denied = new FtpSession();
            try {
                denied.connect(HOST, port, USER, "wrong", "/");
                throw new AssertionError("Accepted incorrect password");
            } catch (IOException expected) {
                check(expected.getMessage().contains("530"), "Expected FTP login denial");
            } finally {
                denied.close();
            }

            FtpSession batch = connect(port);
            try {
                check(events.batches == 0,"pairing must not submit a task");
                check(batch.beginBatch(2,jpg.length+raw.length),"protocol missing");
                batch.upload(jpegFile, JPG, null);
                long[] sent = { 0 };
                batch.upload(rawFile, RAW, bytes -> {
                    check(bytes > sent[0] && bytes <= raw.length, "Non-monotonic progress");
                    sent[0] = bytes;
                });
                check(sent[0] == raw.length, "Final progress does not match ARW size");
                sameBytes(inbox.resolve(JPG), jpg);
                sameBytes(inbox.resolve(RAW), raw);
                check(events.completed == 1,"first batch fully saved");
                try {
                    batch.upload(rawFile, JPG, null);
                    throw new AssertionError("Existing destination accepted");
                } catch (FtpSession.NameConflictException expected) {
                    sameBytes(inbox.resolve(JPG), jpg);
                }
            } finally {
                batch.close();
            }

            FtpSession cancelled = connect(port);
            try {
                check(cancelled.beginBatch(1,raw.length),"second task");
                interruptTransfer(cancelled, rawFile, RETRY, cancelled::close);
            } finally {
                cancelled.close();
            }

            // The single-client server cleans up the previous session before the next login.
            FtpSession retry = connect(port);
            try {
                check(!Files.exists(inbox.resolve(RETRY)), "Cancellation published a partial file");
                checkInbox(inbox, events, JPG, RAW);
                check(events.aborted == 1,"aborted batch reported");
                check(retry.beginBatch(1,raw.length),"retry task");
                retry.upload(rawFile, RETRY, null);
                check(events.completed == 2 && events.batches == 3,"independent tasks");
                // No metadata on this file, exercising the original client protocol.
                sameBytes(inbox.resolve(RETRY), raw);
                interruptTransfer(retry, rawFile, "interrupted.ARW", server::stop);
            } finally {
                retry.close();
            }
        } finally {
            server.stop();
            if (events.worker != null) {
                events.worker.join(5000);
                check(!events.worker.isAlive(), "Receiver thread survived stop()");
            }
        }

        checkInbox(inbox, events, JPG, RAW, RETRY);
        sameBytes(jpegFile.toPath(), jpg);
        sameBytes(rawFile.toPath(), raw);
        try (ServerSocket probe = new ServerSocket()) {
            probe.setReuseAddress(true);
            probe.bind(new InetSocketAddress(local, port));
        }
    }

    private static FtpSession connect(int port) throws IOException {
        FtpSession session = new FtpSession();
        session.connect(HOST, port, USER, PASSWORD, "/");
        return session;
    }

    private static void interruptTransfer(FtpSession client, File source, String name,
                                          Runnable stop) {
        boolean[] interrupted = { false };
        try {
            client.upload(source, name, bytes -> {
                if (interrupted[0]) return;
                check(bytes > 0 && bytes < source.length(), "Expected a partial write");
                interrupted[0] = true;
                stop.run();
            });
            throw new AssertionError("Interrupted transfer reported success");
        } catch (IOException expected) {
            check(interrupted[0], "Upload failed before interruption: " + expected);
        }
    }

    private static void checkInbox(Path inbox, Events events, String... names) throws IOException {
        check(events.received.equals(Arrays.asList(names)), "Unexpected callbacks: " + events.received);
        try (Stream<Path> files = Files.list(inbox)) {
            check(files.count() == names.length, "Unexpected file or leftover .part");
        }
        for (String name : names) {
            check(Files.isRegularFile(inbox.resolve(name)), "Missing " + name);
        }
    }

    private static void sameBytes(Path path, byte[] expected) throws IOException {
        check(Arrays.equals(Files.readAllBytes(path), expected), "Bytes differ: " + path);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
