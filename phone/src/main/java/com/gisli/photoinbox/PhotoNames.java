package com.gisli.photoinbox;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Preserve the original DCF directory if it already encodes the shooting date. */
final class PhotoNames {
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

    private static LocalDate date(String value) {
        try {
            LocalDate d = LocalDate.parse(value, DateTimeFormatter.BASIC_ISO_DATE);
            return d.getYear() > 0 ? d : null;
        } catch (DateTimeException e) { return null; }
    }
}
