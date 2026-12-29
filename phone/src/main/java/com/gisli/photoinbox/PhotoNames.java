package com.gisli.photoinbox;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.StandardCopyOption;
import java.util.Set;
import java.util.TreeSet;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Preserve the original DCF directory if it already encodes the shooting date. */
final class PhotoNames {
    enum Policy { COPY, REPLACE, SKIP }
    enum Result { SAVED, COPY, SKIPPED }
    private static final Pattern DCF = Pattern.compile("([1-9][0-9]{2}[A-Za-z0-9_]{5})_([A-Za-z0-9_-][A-Za-z0-9_.-]*\\.(?i:jpe?g|arw))");
    private static final Pattern TEMP = Pattern.compile("pmca-([0-9]{8})-.*\\.part");
    final String folder, name;

    PhotoNames(String wire, String exif, String alias) {
        Matcher source = DCF.matcher(wire);
        boolean camera = source.matches();
        String original = camera ? source.group(1) : "";
        name = camera ? source.group(2) : wire;
        if (original.matches("[0-9]{8}") && date("200" + original.substring(3)) != null) {
            folder = original;
            return;
        }
        LocalDate day = null;
        if (exif != null && exif.matches("[0-9]{4}:[0-9]{2}:[0-9]{2}.*"))
            day = date(exif.substring(0,10).replace(":", ""));
        Matcher stamp = TEMP.matcher(alias);
        if (day == null && stamp.matches()) day = date(stamp.group(1));
        if (day == null) day = LocalDate.now();
        String ymd = day.format(DateTimeFormatter.BASIC_ISO_DATE);
        folder = (camera ? original.substring(0,3) : "100") + ymd.substring(3);
    }

    /** For a conflict keep the extension, DCF prefix and the first free suffix. */
    static String available(String name, Set<String> existing) {
        if (!existing.contains(name)) return name;
        int dot = name.lastIndexOf('.');
        String stem = name.substring(0,dot), ext = name.substring(dot);
        for (int i=1; ; i++) {
            String candidate = stem + "_" + i + ext;
            if (!existing.contains(candidate)) return candidate;
        }
    }

    static Result publishPrivate(File temp, File requested, Policy policy) throws IOException {
        if (policy == Policy.REPLACE && Files.isRegularFile(requested.toPath(),LinkOption.NOFOLLOW_LINKS)) {
            try {
                Files.move(temp.toPath(), requested.toPath(),
                        StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                return Result.SAVED;
            } catch (AtomicMoveNotSupportedException | FileAlreadyExistsException unavailable) {
                // A provider without atomic replacement can still keep both originals.
            }
        }
        File parent = requested.getParentFile();
        File candidate = requested;
        for (int attempt=0; attempt<4; attempt++) {
            try {
                Files.move(temp.toPath(),candidate.toPath());
                return candidate.equals(requested) ? Result.SAVED : Result.COPY;
            } catch (FileAlreadyExistsException conflict) {
                if (policy == Policy.SKIP) {
                    if (Files.isRegularFile(requested.toPath(), LinkOption.NOFOLLOW_LINKS)) return Result.SKIPPED;
                    throw conflict;
                }
                String[] files = parent.list();
                if (files == null) throw new IOException("Cannot read inbox");
                Set<String> taken = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
                java.util.Collections.addAll(taken,files);
                candidate = new File(parent,available(requested.getName(),taken));
            }
        }
        throw new IOException("Directory is changing");
    }

    private static LocalDate date(String value) {
        try {
            LocalDate d = LocalDate.parse(value, DateTimeFormatter.BASIC_ISO_DATE);
            return d.getYear() > 0 ? d : null;
        } catch (DateTimeException e) { return null; }
    }
}
