package com.gisli.photoinbox;

import com.gisli.ftpuploader.FtpSession;
import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

/** Localhost checks for skip receipts, storage races, and batch accounting, without Android. */
public final class SkipTest {
    private static final String OLD = "10061228_DSC00001.JPG";
    private static final String NEW = "10061228_DSC00002.ARW";
    private static final byte[] ORIGINAL = {1, 4, 9};
    private static final byte[] INCOMING = {9, 4, 1};
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static class Events implements PhotoServer.Listener {
        final ReceiveProgress meter = new ReceiveProgress();
        final AtomicInteger starts = new AtomicInteger(), writes = new AtomicInteger();
        final AtomicInteger skipped = new AtomicInteger(), completed = new AtomicInteger();
        final AtomicInteger stopped = new AtomicInteger();
        volatile boolean race;
        volatile String failure;

        public void onStatus(String status) { meter.status(status); }
        public void onBatch(int count, long bytes) { meter.batch(count,bytes); }
        public void onFile(String name, long length) { starts.incrementAndGet(); meter.file(name,length); }
        public void onProgress(long bytes,long speed) { meter.bytes(bytes,speed); }
        public void onReceived(File file) { meter.saved(); writes.incrementAndGet(); }
        public void onSkipped(long bytes) { meter.skipped(bytes); skipped.incrementAndGet(); }
        public void onBatchStopped() { meter.stopped(); stopped.incrementAndGet(); }
        public void onBatchEnd(boolean complete) {
            meter.end(complete);
            if (!complete || meter.percent() != 100 || meter.active()) failure = "bad batch end";
            completed.incrementAndGet();
        }
        public PhotoNames.Result save(File pending, File destination, String alias, PhotoNames.Policy policy)
                throws IOException {
            if (race) {
                race = false;
                Files.write(destination.toPath(), ORIGINAL);
            }
            return PhotoServer.Listener.super.save(pending, destination, alias, policy);
        }
    }

    private static void skip(FtpSession ftp, File file, String name) throws Exception {
        int before = ftp.skippedFiles();
        ftp.upload(file, name, bytes -> { throw new AssertionError("duplicate sent bytes"); });
        require(ftp.skippedFiles() == before + 1, "missing skip receipt");
    }

    private static void privateInbox(Path root, File file) throws Exception {
        Files.write(root.resolve(OLD), ORIGINAL);
        Events events = new Events();
        PhotoServer server = new PhotoServer(root.toFile(), "camera", "001234", events);
        FtpSession ftp = new FtpSession();
        try {
            int port = server.start(InetAddress.getByName("127.0.0.1"), 0);
            ftp.connect("127.0.0.1", port, "camera", "001234", "/");
            require(ftp.beginBatch(3, 9, "SKIP") && !ftp.needsCaptureDate(), "private negotiation");
            skip(ftp,file,OLD);
            require(events.starts.get() == 0 && events.meter.percent() == 33, "preflight must precede STOR");
            ftp.upload(file, NEW, null);
            skip(ftp,file, NEW);
            require(events.completed.get()==1 && events.writes.get()==1 && events.starts.get()==1, "mixed batch");
            require(events.meter.sessionCount==1 && events.meter.summary().contains("跳过 2 张"), "separate counts");
            require(Arrays.equals(Files.readAllBytes(root.resolve(OLD)), ORIGINAL), "overwrote old file");
            require(Arrays.equals(Files.readAllBytes(root.resolve(NEW)), INCOMING), "missing new photo");

            Files.write(root.resolve(OLD), new byte[]{42});
            ftp.beginBatch(2,6,"SKIP");
            skip(ftp,file,OLD);
            skip(ftp,file,NEW);
            require(events.completed.get()==2 && events.starts.get()==1 && events.meter.sessionCount==1,
                    "all skipped, including a different size");
            require(Files.size(root.resolve(OLD))==1, "skip depends on size");
            ftp.beginBatch(1,3);
            require(ftp.skippedFiles()==0,"per-batch skip reset");
            ftp.upload(file, OLD, null);
            require(Files.exists(root.resolve("10061228_DSC00001_1.JPG")), "copy must remain default");
            ftp.beginBatch(1,3,"REPLACE");
            ftp.upload(file, OLD, null);
            require(Arrays.equals(Files.readAllBytes(root.resolve(OLD)),INCOMING), "replace after skip");
            events.race = true;
            ftp.beginBatch(1,3,"SKIP");
            ftp.upload(file,"raced.JPG",null);
            require(ftp.skippedFiles()==1 && Arrays.equals(Files.readAllBytes(root.resolve("raced.JPG")),ORIGINAL),
                    "keep file created during transfer");
            require(!Files.exists(root.resolve("raced_1.JPG")) && events.meter.sessionCount==3, "late skip");
            ftp.beginBatch(2,6,"SKIP");
            skip(ftp,file,NEW);
            ftp.requestStop();
            require(!ftp.uploadNext(file, "never.JPG", null), "started file after stop");
            ftp.finishStoppedBatch();
            require(events.stopped.get()==1 && events.completed.get()==5 && events.failure==null,"stop after skip");
            try (Stream<Path> entries = Files.list(root)) {
                require(entries.noneMatch(p -> p.toString().endsWith(".part")), "abandoned temporary file");
            }
        } finally {
            ftp.close();
            server.stop();
        }
    }

    private static void externalInbox(Path root, File file) throws Exception {
        Events events = new Events() {
            public boolean external() { return true; }
            public boolean exists(File dest, String exif, String alias) {
                PhotoNames target = new PhotoNames(dest.getName(), exif, alias);
                return "10040229".equals(target.folder) && "DSC00001.JPG".equals(target.name);
            }
        };
        PhotoServer server = new PhotoServer(root.toFile(),"camera","001234",events);
        FtpSession ftp = new FtpSession();
        try {
            int port = server.start(InetAddress.getByName("127.0.0.1"),0);
            ftp.connect("127.0.0.1", port, "camera", "001234", "/");
            ftp.beginBatch(3,9,"SKIP");
            require(ftp.needsCaptureDate(),"EXIF preflight negotiation");
            ftp.uploadNext(file,"100MSDCF_DSC00001.JPG","2024:02:29",null);
            skip(ftp,file,"10040229_DSC00001.JPG");
            require(events.starts.get()==0 && events.skipped.get()==2,"date routing must precede transfer");
            ftp.uploadNext(file,"100MSDCF_DSC00001.JPG","2024:03:01",null);
            require(events.starts.get()==1 && events.writes.get()==1 && events.completed.get()==1
                    && events.failure==null && !ftp.needsCaptureDate(),"different destination folder");
        } finally {
            ftp.close();
            server.stop();
        }
    }

    public static void main(String[] args) throws Exception {
        Path base = Files.createTempDirectory("phone-preflight-");
        try {
            File source = Files.write(base.resolve("photo.JPG"),INCOMING).toFile();
            privateInbox(Files.createDirectory(base.resolve("app")),source);
            externalInbox(Files.createDirectory(base.resolve("tree")),source);
        } finally {
            Path[] paths;
            try (Stream<Path> entries=Files.walk(base)) {
                paths=entries.sorted(Comparator.reverseOrder()).toArray(Path[]::new);
            }
            for (Path path : paths) Files.deleteIfExists(path);
        }
        System.out.println("PASS: skip before data, mixed/all skipped, same name different sizes, race, stop, date routing");
    }
}
