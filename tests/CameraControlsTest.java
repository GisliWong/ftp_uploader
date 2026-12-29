package com.gisli.ftpuploader;

import static com.gisli.ftpuploader.CameraControls.*;

public class CameraControlsTest {
    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }

    private static void type(CameraControls c, String s) {
        for (char ch : s.toCharArray()) {
            int n = 0;
            while (n++ < 16 && !c.caption(c.key).equals(String.valueOf(ch))) c.press(NEXT, false);
            check(c.caption(c.key).equals(String.valueOf(ch)), "missing key");
            c.press(OK, false);
        }
    }

    public static void main(String[] args) {
        CameraControls c = new CameraControls();
        int[] codes = {103,108,105,106,232,514,229,513,595,520,622,623,659};
        int[] actions = {UP,DOWN,LEFT,RIGHT,OK,BACK,BACK,ERASE,ERASE,FN,C1,C2,C3};
        for (int i = 0; i < codes.length; i++)
            check(decode(codes[i], 4) == actions[i], "Sony scan " + codes[i]);
        for (int x : new int[] {522,525,528,635}) check(decode(x, 0) == NEXT, "clockwise");
        for (int x : new int[] {523,526,529,634}) check(decode(x, 0) == PREV, "counterclockwise");
        check(decode(0,23) == OK && decode(0,67) == ERASE && decode(0,82) == BACK, "Android fallback");
        check(!repeatable(BACK) && !repeatable(ERASE) && !repeatable(OK), "no double presses");
        for (int scan : new int[] {638, 532, 533})
            check(decode(scan, 23) == IMAGE_INDEX, "index button takes precedence over D-pad " + scan);
        check(!repeatable(IMAGE_INDEX), "holding the index button must not cycle repeatedly");
        check(decode(589, 23) == NONE, "lever movement must not select or switch views");
        check(decode(575, 0) == NONE, "infrared index is not the body button");
        check(decode(207, 23) == NONE, "playback button is ignored");
        check(decode(515, 23) == NONE, "movie recording button is ignored");
        check(decode(207, 0) == NONE && decode(515, 0) == NONE,
                "playback and movie button scans are unbound");
        check(c.press(decode(638, 0), false) == NO_ACTION && c.page == HOME && c.tiles == 6,
                "index shortcut is inactive at home");
        check(c.press(ERASE, false) == NO_ACTION && c.row == IP, "C4 at home");
        check(c.page == GUIDE, "home help opens");
        c.press(BACK, false);
        for (int i = 0; i < ROWS; i++) c.press(NEXT, false);
        check(c.row == IP, "menu wrap");
        c.press(OK, false);
        check(c.editing && c.address && c.key == 0, "IP keyboard focus");
        for (int i = 0; i < 16; i++) {
            check(c.key == i, "keyboard focus " + i);
            c.press(RIGHT, false); c.press(LEFT, false);
            c.press(UP, false); c.press(DOWN, false);
            check(c.key == i, "inverse movement");
            c.press(NEXT, false);
        }
        check(c.key == 0, "dial wrap");
        type(c, "192.168.43.21");
        c.press(C1, false); c.press(ERASE, false);
        check(c.value.equals("192.168.43.1") && c.cursor == 11, "delete before cursor");
        c.press(C2, false);
        check(c.press(FN, false) == ACCEPT_IP && c.host.equals("192.168.43.1") && c.row == PIN, "save IP");
        c.press(OK, false);
        c.press(ERASE, false);
        type(c, "001234");
        c.press(C1, false); c.press(ERASE, false);
        check(c.value.equals("00124") && c.press(FN, false) == NO_ACTION && c.editing, "short PIN");
        type(c, "3");
        check(c.press(FN, false) == ACCEPT_PIN && c.pin.equals("001234") && c.row == SEND, "leading zeros");
        check(c.press(OK, false) == SEND, "explicit upload");
        c.press(C2, false); c.press(ERASE, false); c.press(BACK, false);
        check(!c.editing && c.row == PIN && c.pin.equals("001234"), "MENU discards edit");
        c.press(C1, false); c.press(BACK, false);
        check(c.row == IP && c.press(BACK, false) == NO_ACTION && c.page == QUIT, "confirm exit");
        check(c.press(OK, false) == NO_ACTION && c.page == HOME, "default stays");
        c.press(BACK, false); c.press(RIGHT, false);
        check(c.press(OK, false) == EXIT, "confirm exit option");
        check(c.press(FN, false) == SCAN && c.press(C3, false) == FORMAT, "shortcuts");
        check(c.press(LEFT, false) == FORMAT && c.press(RIGHT, false) == FORMAT, "format direction");
        check(c.press(ERASE, true) == NO_ACTION && c.press(BACK, true) == NO_ACTION && c.page == INTERRUPT, "safe transfer controls");
        c.press(BACK, true);
        check(c.page == HOME, "continue");
        c.press(OK,true); c.press(DOWN,true);
        check(c.press(OK,true) == STOP, "cancel only");
        c.press(BACK,true); c.press(LEFT,true);
        check(c.press(OK,true) == STOP_AND_EXIT, "cancel and exit");
        c.openModes(14);
        c.press(OK,false);
        check(c.page == PICK && c.press(FN,false) == NO_ACTION && c.page == PICK, "empty selection");
        c.press(OK,false); c.press(DOWN,false); c.press(RIGHT,false); c.press(OK,false);
        c.press(FN,false);
        check(c.page == REVIEW && c.quantity() == 2 && c.marked.get(7) && c.marked.get(0), "two pages");
        c.press(BACK,false);
        check(c.photo == 7 && c.page == PICK && c.quantity() == 2, "return to selection");
        c.press(decode(589,23),false);
        check(c.tiles == 6 && c.photo == 7 && c.marked.get(7), "ignore the outer lever");
        c.press(decode(638,23),false);
        check(c.tiles==1 && c.firstPhoto()==7 && c.marked.get(7),"focus large");
        c.press(DOWN,false);
        check(c.photo==8,"large navigation");
        c.press(decode(638,0),false);
        check(c.tiles==12 && c.firstPhoto()==0,"multi index");
        c.press(decode(607,0),false);
        check(c.tiles==1 && c.photo==8,"C3 opens large preview");
        c.press(decode(659,0),false);
        check(c.tiles==12 && c.photo==8 && c.quantity()==2,"C3 restores previous grid");
        c.press(DOWN,false);
        check(c.photo==13 && c.firstPhoto()==12,"partial last page");
        c.press(decode(638,0),false);
        check(c.tiles==6 && c.marked.get(7) && c.quantity()==2,"preserve marks");
        c.press(decode(532,0),false);
        check(c.tiles == 1 && c.photo == 13, "separate AEL scan");
        c.press(decode(533,0),false);
        check(c.tiles == 12 && c.photo == 13, "separate AF/MF scan");
        c.press(C1,false);
        check(c.tiles == 6 && c.photo == 13 && c.quantity() == 2, "C1 fallback keeps selection");
        c.press(FN,false);
        c.press(decode(638,0),false);
        check(c.page == REVIEW && c.tiles == 6 && c.choice == 0, "index is inactive during review");
        check(c.policy == Conflict.COPY,"keep both by default");
        for (int scan : new int[] {659,607,588,662})
            check(decode(scan, 23) == C3 && !repeatable(C3),"C3 magnifier scan " + scan);
        check(decode(0,168) == C3 && decode(638,168) == IMAGE_INDEX, "zoom fallback");
        c.press(NEXT,false); c.press(decode(607,0),false);
        check(c.policy == Conflict.REPLACE && c.choice==0,"replace needs confirmation");
        c.press(C3,false);
        check(c.policy == Conflict.SKIP && c.choice==0,"skip");
        c.press(C3,false);
        check(c.policy == Conflict.COPY,"C3 cycle");
        c.press(LEFT,false);
        check(c.policy == Conflict.SKIP,"left fallback");
        c.press(RIGHT,false);
        check(c.policy == Conflict.COPY,"right fallback");
        c.press(C3,false);
        c.press(BACK,false); c.press(FN,false);
        check(c.policy == Conflict.COPY,"back clears replacement");
        c.press(NEXT,false);
        check(c.press(OK,false) == UPLOAD, "selected upload");
        c.reset(); c.openModes(32); c.press(PREV,false); c.press(OK,false);
        check(c.page == REVIEW && c.quantity() == 32, "all scanned");
        c.press(NEXT,false);
        check(c.press(OK,false) == UPLOAD, "confirm all");
        c.reset();
        java.util.List<java.io.File> files = java.util.Arrays.asList(
                new java.io.File("DCIM/10061228/a.JPG"),new java.io.File("DCIM/10161227/b.JPG"),
                new java.io.File("DCIM/10061228/c.ARW"),new java.io.File("DCIM/102MSDCF/d.JPG"));
        c.openModes(files);
        c.press(NEXT,false); c.press(OK,false); c.press(FN,false);
        check(c.page == FOLDERS && c.quantity() == 0, "no implicit selection");
        c.press(OK,false);
        check(c.quantity() == 2 && c.includes(0) && !c.includes(1) && c.includes(2), "exact parent match");
        c.press(NEXT,false); c.press(OK,false); c.press(FN,false);
        check(c.page == REVIEW && c.quantity() == 3 && !c.includes(3), "multiple folders");
        c.press(BACK,false);
        check(c.page == FOLDERS && c.folder == 1, "preserve group choice");
        c.press(BACK,false); c.press(NEXT,false); c.press(OK,false);
        check(c.quantity() == 4 && c.includes(3), "all ignores prior marks");
        c.reset();
        c.press(ERASE,false);
        check(c.page == GUIDE, "C4 help");
        c.press(PREV,false); c.press(BACK,false);
        check(c.page == HOME, "close guide");
        for (String invalid : new String[] {"256.1.1.1", "1..3.4", "192.0.1.", "1111.2.3.4", "1.2.3"})
            check(normalize(invalid) == null, invalid);
        System.out.println("PASS: PMCA keys, Android fallback, navigation, C4, cursor, validation, MENU, upload");
    }
}
