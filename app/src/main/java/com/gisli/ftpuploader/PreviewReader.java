package com.gisli.ftpuploader;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.HashSet;

/** Reads EXIF IFD1 and Sony TIFF preview ranges. All offsets are relative to their TIFF header. */
final class PreviewReader implements Closeable {
    static final class Image {
        final long start, length;
        Image(long start, long length) { this.start = start; this.length = length; }
    }

    final ArrayList<Image> images = new ArrayList<Image>();
    private final RandomAccessFile input;
    private final HashSet<Long> visited = new HashSet<Long>();
    private long end;
    private boolean little;
    int orientation = 1;

    // Read only the Exif date tags needed to predict the receiver's date directory.
    private long exifOffset, tiffBase, tiffLimit;

    static String captureDate(File file) throws IOException {
        PreviewReader source = new PreviewReader(file);
        try {
            return source.readDate();
        } finally {
            source.close();
        }
    }

    private String readDate() throws IOException {
        if (exifOffset < 8 || tiffBase + exifOffset + 2 > tiffLimit) return null;
        long pos = tiffBase + exifOffset;
        input.seek(pos);
        int fields = word();
        if (fields > 512 || pos + 2 + 12L * fields > tiffLimit) return null;
        String fallback = null;
        for (int i = 0; i < fields; i++) {
            input.seek(pos + 2 + 12L * i);
            int tag = word();
            if ((tag != 0x9003 && tag != 0x9004) || word() != 2 || number() < 10) continue;
            long start = tiffBase + number();
            if (start + 10 > tiffLimit) continue;
            input.seek(start);
            byte[] date = new byte[10];
            input.readFully(date);
            String day = new String(date, "US-ASCII");
            if (!day.matches("[0-9]{4}:[0-9]{2}:[0-9]{2}")) continue;
            if (tag == 0x9003) return day;
            fallback = day;
        }
        return fallback;
    }

    PreviewReader(File file) throws IOException {
        input = new RandomAccessFile(file, "r");
        try {
            end = input.length();
            if (end < 8) return;
            if (input.readUnsignedShort() == 0xffd8) {
                try { exif(); } catch (IOException malformed) { /* main JPEG is still useful */ }
                add(0, end);
            } else {
                try { tiff(0, end); } catch (IOException malformed) { /* allow marker fallback */ }
            }
        } catch (IOException error) {
            input.close();
            throw error;
        }
    }

    @Override public void close() throws IOException { input.close(); }

    private void exif() throws IOException {
        long pos = 2;
        for (int i = 0; i < 64 && pos + 4 <= end; i++) {
            input.seek(pos);
            if (input.readUnsignedByte() != 255) return;
            int marker = input.readUnsignedByte();
            while (marker == 255) marker = input.readUnsignedByte();
            if (marker == 0xda || marker == 0xd9) return;
            int length = input.readUnsignedShort();
            pos = input.getFilePointer() + length - 2L;
            if (length < 2 || pos > end) return;
            if (marker == 0xe1 && length >= 16 && input.readInt() == 0x45786966
                    && input.readUnsignedShort() == 0) {
                tiff(input.getFilePointer(), pos);
                return;
            }
        }
    }

    private int word() throws IOException {
        int u = input.readUnsignedShort();
        return little ? ((u & 255) << 8) | (u >>> 8) : u;
    }

    private long number() throws IOException {
        int v = input.readInt();
        return (little ? Integer.reverseBytes(v) : v) & 0xffffffffL;
    }

    private void tiff(long base, long limit) throws IOException {
        if (base + 8 > limit) return;
        input.seek(base);
        int order = input.readUnsignedShort();
        if (order != 0x4949 && order != 0x4d4d) return;
        little = order == 0x4949;
        if (word() != 42) return;
        directory(base, limit, number(), 0);
    }

    private void directory(long base, long limit, long offset, int depth) throws IOException {
        long pos = base + offset;
        if (offset < 8 || pos + 2 > limit || depth > 5 || visited.size() >= 12
                || !visited.add(Long.valueOf(pos))) return;
        input.seek(pos);
        int count = word();
        long tail = pos + 2 + 12L*count;
        if (count > 512 || tail + 4 > limit) return;
        long jpeg = 0, bytes = 0, strip = 0, stripBytes = 0;
        ArrayList<Long> children = new ArrayList<Long>();
        for (int i = 0; i < count; i++) {
            input.seek(pos + 2 + i*12L);
            int tag = word(), type = word();
            if (depth == 0 && tag == 0x8769 && type == 4 && number() == 1) {
                exifOffset = number();
                tiffBase = base;
                tiffLimit = limit;
                continue;
            }
            if (tag != 0x201 && tag != 0x202 && tag != 0x111 && tag != 0x117
                    && tag != 0x112 && tag != 0x14a) continue;
            long n = number();
            if (type != 3 && type != 4 && type != 13) continue;
            long value = type == 3 ? word() : number();
            if (tag == 0x14a && type != 3) {
                if (n == 1) children.add(value);
                else if (n > 1 && n <= 8 && base + value + 4*n <= limit) {
                    input.seek(base + value);
                    for (int j=0; j<n; j++) children.add(number());
                }
            } else if (n == 1) {
                if (tag == 0x201) jpeg = value;
                if (tag == 0x202) bytes = value;
                if (tag == 0x111) strip = value;
                if (tag == 0x117) stripBytes = value;
                if (tag == 0x112 && depth == 0 && value >= 1 && value <= 8) orientation = (int)value;
            }
        }
        if (jpeg > 0 && base + jpeg + bytes <= limit) add(base + jpeg, bytes);
        if (strip > 0 && base + strip + stripBytes <= limit) add(base + strip, stripBytes);
        input.seek(tail);
        long next = number();
        if (next != 0) directory(base, limit, next, depth+1);
        for (Long child : children) directory(base,limit,child.longValue(),depth+1);
    }

    private void add(long start, long bytes) throws IOException {
        if (bytes < 32 || start < 0 || start > end - bytes || images.size() >= 12) return;
        for (Image other : images) if (other.start == start) return;
        input.seek(start);
        if (input.readUnsignedShort() != 0xffd8 || input.readUnsignedByte() != 255) return;
        int index = 0;
        while (index < images.size() && images.get(index).length <= bytes) index++;
        images.add(index,new Image(start,bytes));
    }

    byte[] read(Image jpeg) throws IOException {
        if (jpeg.length > 384 * 1024) return null;
        byte[] bytes = new byte[(int)jpeg.length];
        input.seek(jpeg.start);
        input.readFully(bytes);
        return bytes;
    }

    // For nonstandard RAW layouts and malformed EXIF, search in small blocks only as a last resort.
    void findExtra() throws IOException {
        byte[] block = new byte[16384];
        long bound = Math.min(4L*1024*1024,end);
        int a = 0, b = 0;
        for (long pos = 0; pos < bound && images.size()<8; ) {
            input.seek(pos);
            int n = input.read(block,0,(int)Math.min(block.length,bound-pos));
            if (n <= 0) break;
            for (int i=0; i<n; i++) {
                int value = block[i] & 255;
                if (a == 255 && b == 216 && value == 255) {
                    long start = pos + i - 2;
                    if (start > 0) add(start,Math.min(end-start,8L*1024*1024));
                }
                a=b;
                b=value;
            }
            pos += n;
        }
    }
}
