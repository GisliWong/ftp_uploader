package com.gisli.photoinbox;

import com.gisli.ftpuploader.FtpSession;
import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Several independent batches share a single pairing. Exercise the real receiver and UI counters. */
public final class BatchTest {
    private static void check(boolean ok,String message) {
        if (!ok) throw new AssertionError(message);
    }

    public static void main(String[] args) throws Exception {
        Path root=Files.createTempDirectory("inbox-batches");
        File source=Files.createTempFile("camera-sample",".JPG").toFile();
        byte[] payload=new byte[300001];
        Arrays.fill(payload,(byte)37);
        Files.write(source.toPath(),payload);
        ReceiveProgress view=new ReceiveProgress();
        CountDownLatch legacy=new CountDownLatch(1);
        AtomicReference<String> failure=new AtomicReference<>();
        int[] tasks={0}, finished={0};
        PhotoServer receiver=new PhotoServer(root.toFile(),"camera","012345",new PhotoServer.Listener() {
            public void onStatus(String text) { view.status(text); }
            public void onBatch(int count,long bytes) {
                tasks[0]++;
                view.batch(count,bytes);
                if (view.percent()!=0 || view.sessionCount!=tasks[0]-1)
                    failure.set("batch and session counters crossed");
            }
            public void onFile(String name,long size) {
                view.file(name,size);
                if (size==0 && !view.unknown()) failure.set("legacy progress must be indeterminate");
            }
            public void onProgress(long bytes,long speed) {
                view.bytes(bytes,speed);
                if (view.percent()>=100) failure.set("premature success");
            }
            public void onSaving() { view.saving(); }
            public void onReceived(File file) {
                view.saved();
                if (file.getName().equals("legacy.JPG")) legacy.countDown();
            }
            public void onBatchEnd(boolean ok) {
                view.end(ok);
                if (ok) {
                    finished[0]++;
                    if (view.percent()!=100 || view.active()) failure.set("missing completed batch");
                }
            }
        });
        FtpSession client=new FtpSession();
        FtpSession old=new FtpSession();
        try {
            int port=receiver.start(InetAddress.getByName("127.0.0.1"),0);
            client.connect("127.0.0.1",port,"camera","012345","/");
            check(tasks[0]==0,"login submitted a batch");
            for (int batch=1; batch<=2; batch++) {
                check(client.beginBatch(1,payload.length),"metadata unsupported");
                String name="photo"+batch+".JPG";
                client.upload(source,name,null);
                check(Arrays.equals(payload,Files.readAllBytes(root.resolve(name))),"wrong photo");
            }
            client.close();
            old.connect("127.0.0.1",port,"camera","012345","/");
            old.upload(source,"legacy.JPG",null);
            check(legacy.await(5,TimeUnit.SECONDS),"legacy upload");
            check(tasks[0]==2 && finished[0]==2 && view.sessionCount==3,"wrong task counts");
            check(failure.get()==null,failure.get());
            System.out.println("PASS: two tasks on one login, fresh percentages, cumulative count, legacy upload");
        } finally {
            client.close();
            old.close();
            receiver.stop();
            Files.deleteIfExists(source.toPath());
            for(String name : new String[]{"photo1.JPG","photo2.JPG","legacy.JPG"})
                Files.deleteIfExists(root.resolve(name));
            Files.deleteIfExists(root);
        }
    }
}
