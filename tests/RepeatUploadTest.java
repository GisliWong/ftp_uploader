package com.gisli.photoinbox;

import com.gisli.ftpuploader.FtpSession;
import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

/** Exercise receiver commits on disk and document-provider failures without an Android device. */
public class RepeatUploadTest {
    private static final String NAME = "10061228_DSC00001.JPG";
    private static final String NEXT = "10061228_DSC00002.ARW";
    private static final String COPY = "10061228_DSC00001_1.JPG";
    private static final String COPY2 = "10061228_DSC00001_2.JPG";

    private static void check(boolean value,String label) {
        if (!value) throw new AssertionError(label);
    }

    private static FtpSession open(int port) throws IOException {
        FtpSession session = new FtpSession();
        session.connect("127.0.0.1",port,"camera","012345","/");
        return session;
    }

    private static void same(Path file,byte[] bytes) throws IOException {
        check(Arrays.equals(Files.readAllBytes(file),bytes),file.getFileName().toString());
    }

    private static void exercise(Path base) throws Exception {
        Path inbox=Files.createDirectory(base.resolve("inbox"));
        byte[] old={7,8,9};
        byte[] fresh=new byte[1024*1024+77];
        new java.util.Random(473).nextBytes(fresh);
        File source=Files.write(base.resolve("incoming.JPG"),fresh).toFile();
        Files.write(inbox.resolve(NAME),old);
        AtomicInteger commits=new AtomicInteger(),copies=new AtomicInteger(),stops=new AtomicInteger();
        AtomicInteger rejected=new AtomicInteger(),finished=new AtomicInteger();
        PhotoServer server=new PhotoServer(inbox.toFile(),"camera","012345",new PhotoServer.Listener() {
            public void onReceived(File file) { commits.incrementAndGet(); }
            public void onCopy() { copies.incrementAndGet(); }
            public void onBatchStopped() { stops.incrementAndGet(); }
            public void onBatchEnd(boolean ok) { (ok ? finished : rejected).incrementAndGet(); }
            public void onStatus(String message) {}
        });
        int port=server.start(InetAddress.getByName("127.0.0.1"),0);
        FtpSession client=open(port);
        try {
            check(client.beginBatch(3,fresh.length*3L,false),"copy metadata");
            client.upload(source,NAME,null);
            client.upload(source,NAME,null);
            client.upload(source,NEXT,null);
            same(inbox.resolve(NAME),old);
            same(inbox.resolve(COPY),fresh);
            same(inbox.resolve(COPY2),fresh);
            same(inbox.resolve(NEXT),fresh);
            check(copies.get()==2 && commits.get()==3 && finished.get()==1,"duplicate must not stop batch");
            check(client.beginBatch(1,fresh.length,true),"replace metadata");
            client.upload(source,NAME,null);
            same(inbox.resolve(NAME),fresh);
            check(client.beginBatch(1,fresh.length),"replacement scope");
            client.upload(source,NAME,null);
            same(inbox.resolve("10061228_DSC00001_3.JPG"),fresh);
            check(copies.get()==3 && commits.get()==5 && finished.get()==3,"replacement leaked");
            client.close();
            final FtpSession stop=open(port);
            try {
                String finalName="10061228_DSC00003.ARW";
                stop.beginBatch(2,2L*fresh.length);
                check(stop.uploadNext(source,finalName,bytes->{
                    if (!stop.stopping()) {
                        check(bytes>0 && bytes<fresh.length,"request while first photo is incomplete");
                        stop.requestStop();
                        stop.requestStop();
                    }
                }),"active transfer should finish");
                check(!stop.uploadNext(source,"next.JPG",null),"next file should never start");
                stop.finishStoppedBatch();
                same(inbox.resolve(finalName),fresh);
                check(!Files.exists(inbox.resolve("next.JPG")) && stops.get()==1 && commits.get()==6,
                        "graceful stop or acknowledgement failure");
            } finally {stop.close();}
            FtpSession subsequent=open(port);
            try {
                subsequent.beginBatch(1,fresh.length);
                subsequent.upload(source,"resume.ARW",null);
                same(inbox.resolve("resume.ARW"),fresh);
                check(rejected.get()==0 && finished.get()==4 && commits.get()==7,"pairing should survive stop");
            } finally {subsequent.close();}
            try (Stream<Path> files=Files.list(inbox)) {
                check(files.noneMatch(p->p.toString().endsWith(".part")),"staging files remain");
            }
        } finally {client.close();server.stop();}
    }

    private static final class Documents extends PhotoPublisher<String> {
        final Map<String,String> items=new HashMap<>();
        boolean reject, failVerify, noBackup, race;
        Documents() {items.put("DSC.JPG","old"); items.put("tmp","new");}
        Set<String> names() {
            Set<String> result=new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            result.addAll(items.keySet());
            return result;
        }
        String original(String name) {return name;}
        String rename(String file,String to) throws IOException {
            if (race && file.equals("tmp")) {items.put(to,"other");race=false;}
            if (items.containsKey(to) || (reject && file.equals("tmp")) || (noBackup && to.startsWith("backup-")))
                throw new IOException("provider rejected rename");
            items.put(to,items.remove(file));
            return to;
        }
        void verify(String doc,String to) throws IOException {
            if (failVerify || !doc.equals(to)) throw new IOException("verification failed");
        }
        void remove(String name) {items.remove(name);}
    }

    private static void documents() throws Exception {
        Documents d=new Documents();
        d.items.put("dsc_1.jpg","another");
        check(d.publish("tmp","DSC.JPG",PhotoNames.Policy.COPY,()->true)==PhotoNames.Result.COPY,"suffix expected");
        check("new".equals(d.items.get("DSC_2.JPG")) && "old".equals(d.items.get("DSC.JPG")),"copy failed");
        d=new Documents();
        check(d.publish("tmp","DSC.JPG",PhotoNames.Policy.REPLACE,()->true)==PhotoNames.Result.SAVED,"should replace");
        check(Collections.singletonMap("DSC.JPG","new").equals(d.items),"old backup was not retired");
        for (int mode=0; mode<2; mode++) {
            d=new Documents();
            d.reject=mode==0; d.failVerify=mode==1;
            try {
                d.publish("tmp","DSC.JPG",PhotoNames.Policy.REPLACE,()->true);
                throw new AssertionError("failure not detected");
            } catch (IOException expected) {
                check("old".equals(d.items.get("DSC.JPG")),"failed to restore original");
            }
        }
        d=new Documents();
        check(d.publish("tmp","DSC.JPG",PhotoNames.Policy.SKIP,()->true)==PhotoNames.Result.SKIPPED
                && "old".equals(d.items.get("DSC.JPG")) && d.items.size()==2,"skip existing document");
        d=new Documents();
        d.items.remove("DSC.JPG");
        d.race=true;
        check(d.publish("tmp","DSC.JPG",PhotoNames.Policy.SKIP,()->true)==PhotoNames.Result.SKIPPED
                && "other".equals(d.items.get("DSC.JPG")) && d.items.size()==2,"skip raced document");
        d=new Documents();
        d.noBackup=true;
        check(d.publish("tmp","DSC.JPG",PhotoNames.Policy.REPLACE,()->true)==PhotoNames.Result.COPY && "old".equals(d.items.get("DSC.JPG")),
                "keep both on unsafe replace");
        d=new Documents();
        d.race=true;
        check(d.publish("tmp","DSC.JPG",PhotoNames.Policy.COPY,()->true)==PhotoNames.Result.COPY && "other".equals(d.items.get("DSC_1.JPG"))
                && "new".equals(d.items.get("DSC_2.JPG")),"concurrent creation");
    }

    public static void main(String[] args) throws Exception {
        Path temp=Files.createTempDirectory("inbox-repeat-");
        try {
            exercise(temp);
            documents();
        } finally {
            Path[] entries;
            try (Stream<Path> files=Files.walk(temp)) {
                entries=files.sorted(Comparator.reverseOrder()).toArray(Path[]::new);
            }
            for (Path file : entries) Files.deleteIfExists(file);
        }
        System.out.println("PASS: duplicate copies, scoped replace, mid-file stop, next login, document rollback and races");
    }
}
