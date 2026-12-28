package com.gisli.photoinbox;

public final class PhotoNamesTest {
    static void expect(String wire, String exif, String alias, String folder, String name) {
        PhotoNames target = new PhotoNames(wire, exif, alias);
        if (!folder.equals(target.folder) || !name.equals(target.name)) throw new AssertionError(target.folder + "/" + target.name);
    }
    public static void main(String[] args) {
        expect("10161228_DSC01234.JPG","2020:01:01 10:30:10","pmca-20220202-x.part","10161228","DSC01234.JPG");
        expect("100MSDCF__DSC0123.ARW","2024:02:29 23:59:01","pmca-20261228-x.part","10040229","_DSC0123.ARW");
        expect("100MSDCF_DSC00023.JPG","2026:02:30 09:22:00","pmca-20251224-y.part","10051224","DSC00023.JPG");
        expect("DSC00023.JPG",null,"pmca-20261228-y.part","10061228","DSC00023.JPG");
        System.out.println("PASS: Sony folders, EXIF priority, leap day, fallback, original names");
    }
}
