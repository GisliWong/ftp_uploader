package com.gisli.ftpuploader;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.Arrays;
import javax.imageio.ImageIO;

public final class PreviewReaderTest {
    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    private static byte[] jpeg(int width, int height) throws Exception {
        BufferedImage picture = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y=0;y<height;y++) for (int x=0;x<width;x++)
            picture.setRGB(x,y,((x*220/width)<<16) + ((y*220/height)<<8) + 56);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(picture,"jpeg",out);
        return out.toByteArray();
    }

    private static byte[] tiff(ByteOrder order, int start, byte[] image, int tag, boolean sub) {
        ByteBuffer b = ByteBuffer.allocate(start+image.length).order(order);
        b.putShort((short)(order == ByteOrder.LITTLE_ENDIAN ? 0x4949 : 0x4d4d));
        b.putShort((short)42).putInt(8).putShort((short)(sub ? 2 : 1));
        b.putShort((short)0x112).putShort((short)3).putInt(1).putShort((short)6).putShort((short)0);
        if (sub) b.putShort((short)0x14a).putShort((short)4).putInt(1).putInt(44);
        b.putInt(sub ? 0 : 44);
        b.position(44);
        b.putShort((short)2);
        b.putShort((short)tag).putShort((short)4).putInt(1).putInt(start);
        b.putShort((short)(tag == 0x201 ? 0x202 : 0x117)).putShort((short)4).putInt(1).putInt(image.length);
        b.putInt(44); // a cycle must not loop
        b.position(start);
        b.put(image);
        return b.array();
    }

    private static void expect(File temp, byte[] contents, byte[] jpg, int orientation, long offset,
                               boolean fallback) throws Exception {
        Files.write(temp.toPath(),contents);
        try (PreviewReader p = new PreviewReader(temp)) {
            if (fallback) p.findExtra();
            check(p.orientation == orientation, "orientation");
            check(!p.images.isEmpty() && p.images.get(0).start == offset,"offset " + offset);
            byte[] found = p.read(p.images.get(0));
            check(Arrays.equals(found,jpg), "extracted bytes " + offset);
            check(ImageIO.read(new ByteArrayInputStream(found)).getWidth()==160,"invalid JPEG");
        }
    }

    public static void main(String[] args) throws Exception {
        File temp = File.createTempFile("pmca-preview-",".bin");
        try {
            for (ByteOrder order : new ByteOrder[]{ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN}) {
                ByteBuffer t = ByteBuffer.allocate(100).order(order);
                t.putShort((short)(order==ByteOrder.LITTLE_ENDIAN ? 0x4949 : 0x4d4d));
                t.putShort((short)42).putInt(8).putShort((short)1);
                t.putShort((short)0x8769).putShort((short)4).putInt(1).putInt(26).putInt(0);
                t.putShort((short)2);
                t.putShort((short)0x9004).putShort((short)2).putInt(20).putInt(60);
                t.putShort((short)0x9003).putShort((short)2).putInt(20).putInt(80).putInt(0);
                t.position(60);
                t.put("2022:01:01 08:09:10".getBytes("US-ASCII")).put((byte)0);
                t.put("2024:02:29 05:06:07".getBytes("US-ASCII")).put((byte)0);
                Files.write(temp.toPath(), t.array());
                check("2024:02:29".equals(PreviewReader.captureDate(temp)), "TIFF original date");
                ByteBuffer wrapped = ByteBuffer.allocate(114);
                wrapped.putShort((short)0xffd8).putShort((short)0xffe1).putShort((short)108);
                wrapped.putInt(0x45786966).putShort((short)0).put(t.array()).putShort((short)0xffd9);
                Files.write(temp.toPath(), wrapped.array());
                check("2024:02:29".equals(PreviewReader.captureDate(temp)), "JPEG original date");
                t.putInt(48, Integer.MAX_VALUE);
                Files.write(temp.toPath(),t.array());
                check("2022:01:01".equals(PreviewReader.captureDate(temp)), "fallback to digitized date");
            }
            byte[] jpg = jpeg(160,120);
            expect(temp,jpg,jpg,1,0,false);
            byte[] full = jpeg(640,480);
            byte[] exif = tiff(ByteOrder.BIG_ENDIAN,128,jpg,0x201,false);
            ByteBuffer b = ByteBuffer.allocate(10+exif.length+full.length);
            b.putShort((short)0xffd8).putShort((short)0xffe1).putShort((short)(exif.length+8));
            b.putInt(0x45786966).putShort((short)0).put(exif).put(full,2,full.length-2);
            expect(temp,b.array(),jpg,6,140,false);
            expect(temp,tiff(ByteOrder.LITTLE_ENDIAN,540000,jpg,0x201,false),jpg,6,540000,false);
            expect(temp,tiff(ByteOrder.BIG_ENDIAN,4400000,jpg,0x111,true),jpg,6,4400000,false);
            byte[] prefix=new byte[16383+jpg.length];
            System.arraycopy(jpg,0,prefix,16383,jpg.length);
            expect(temp,prefix,jpg,1,16383,true);
            byte[] truncated = Arrays.copyOf(exif,150);
            Files.write(temp.toPath(),truncated);
            try (PreviewReader p = new PreviewReader(temp)) {
                check(p.images.isEmpty(),"truncated range");
            }
            System.out.println("PASS: JPEG, EXIF, TIFF IFD1, sub-IFD strips, long offsets, bad input, marker boundary");
        } finally { Files.deleteIfExists(temp.toPath()); }
    }
}
