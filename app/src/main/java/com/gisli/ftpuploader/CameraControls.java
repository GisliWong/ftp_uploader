package com.gisli.ftpuploader;

/** One focus index per page. Key presses, taps and the highlight use the same index. */
final class CameraControls {
    static final int NONE = 0, UP = 1, DOWN = 2, LEFT = 3, RIGHT = 4, OK = 5,
            BACK = 6, ERASE = 7, NEXT = 8, PREV = 9, FN = 10, C1 = 11, C2 = 12, C3 = 13,
            IMAGE_INDEX = 14;
    static final int WIFI = 0, IP = 1, PIN = 2, FORMAT = 3, SCAN = 4, SEND = 5, ROWS = 6;
    static final int NO_ACTION = -1, EXIT = 6, STOP = 7, ACCEPT_IP = 8, ACCEPT_PIN = 9;
    static final int HOME = 0, MODES = 1, PICK = 2, QUIT = 3, INTERRUPT = 4, REVIEW = 5;
    static final int UPLOAD = 10, STOP_AND_EXIT = 11;
    static final int PAGE_SIZE = 6, MAX_TILES = 12, FOLDERS = 6, GUIDE = 7, FOLDER_ROWS = 5;
    static final int GUIDE_PAGES = 8;
    int tiles = PAGE_SIZE;
    enum Conflict { COPY, REPLACE, SKIP }
    Conflict policy = Conflict.COPY;
    private int gridTiles = PAGE_SIZE;

    int firstPhoto() { return photo / tiles * tiles; }
    int folder, guide;
    boolean byFolder;
    final java.util.BitSet chosen = new java.util.BitSet();
    private int[] group = new int[0];
    final java.util.ArrayList<Folder> folders = new java.util.ArrayList<Folder>();

    static final class Folder {
        final String label;
        int count;
        Folder(java.io.File parent) {
            String raw = parent.getName();
            // Sony uses only the last year digit. Never infer a decade from the phone clock.
            label = raw.matches("[0-9]{8}") ? raw + "    " + raw.substring(4,6) + "月"
                    + raw.substring(6) + "日" : raw;
        }
    }

    void openModes(java.util.List<java.io.File> scanned) {
        openModes(scanned.size());
        java.util.LinkedHashMap<java.io.File,Integer> keys = new java.util.LinkedHashMap<java.io.File,Integer>();
        group = new int[available];
        for (int i=0; i<available; i++) {
            java.io.File parent = scanned.get(i).getParentFile();
            Integer index = keys.get(parent);
            if (index == null) {
                index = folders.size();
                keys.put(parent,index);
                folders.add(new Folder(parent));
            }
            group[i] = index;
            folders.get(index).count++;
        }
    }

    boolean includes(int index) {
        return byFolder ? chosen.get(group[index]) : !subset || marked.get(index);
    }
    int page, choice, photo, available;
    boolean subset;
    final java.util.BitSet marked = new java.util.BitSet();

    void openModes(int size) {
        reset();
        available = size;
        page = MODES;
        choice = photo = 0;
        marked.clear();
    }

    void reset() {
        page = HOME;
        choice = photo = available = folder = 0;
        byFolder = subset = false;
        policy = Conflict.COPY;
        group = new int[0];
        folders.clear();
        chosen.clear();
        marked.clear();
    }

    int quantity() {
        if (!byFolder) return subset ? marked.cardinality() : available;
        int files = 0;
        for (int i=chosen.nextSetBit(0); i>=0; i=chosen.nextSetBit(i+1)) files += folders.get(i).count;
        return files;
    }

    private void prompt(int next) { page = next; choice = 0; }

    private int secondary(int action) {
        int direction = action == PREV || action == LEFT || action == UP ? -1 :
                action == NEXT || action == RIGHT || action == DOWN ? 1 : 0;
        if (page == GUIDE) {
            if (action == BACK) prompt(HOME);
            else guide = (guide + GUIDE_PAGES + (action == OK ? 1 : direction)) % GUIDE_PAGES;
            return NO_ACTION;
        }
        if (page == FOLDERS) {
            int total = folders.size();
            if (action == BACK) { prompt(MODES); choice = 1; }
            else if (total > 0) {
                if (action == LEFT || action == RIGHT)
                    folder = Math.max(0,Math.min(total-1,folder+direction*FOLDER_ROWS));
                else if (direction != 0) folder = (folder + total + direction) % total;
                else if (action == OK) chosen.flip(folder);
                else if (action == FN && chosen.cardinality() > 0) prompt(REVIEW);
            }
            return NO_ACTION;
        }
        if (page == PICK) {
            if (action == C3) {
                if (tiles == 1) tiles = gridTiles;
                else { gridTiles = tiles; tiles = 1; }
            } else if (action == IMAGE_INDEX || action == C1) {
                if (tiles != 1) gridTiles = tiles;
                tiles = tiles == PAGE_SIZE ? 1 : tiles == 1 ? MAX_TILES : PAGE_SIZE;
            } else if (direction != 0) {
                if (action == UP || action == DOWN)
                    photo = Math.max(0, Math.min(available - 1, photo + direction * tiles));
                else photo = (photo + available + direction) % available;
            } else if (action == OK) marked.flip(photo);
            else if (action == FN && marked.cardinality() > 0) { subset = true; prompt(REVIEW); }
            else if (action == BACK) prompt(MODES);
            return NO_ACTION;
        }
        if (page == REVIEW && (action == C3 || action == LEFT || action == RIGHT)) {
            Conflict[] modes = Conflict.values();
            int step = action == LEFT ? -1 : 1;
            policy = modes[(policy.ordinal() + step + modes.length) % modes.length];
            choice = 0;
            return NO_ACTION;
        }
        if (action == BACK) {
            if (page == REVIEW) {
                policy = Conflict.COPY;
                page = byFolder ? FOLDERS : subset ? PICK : MODES;
                choice = byFolder ? 1 : subset ? 0 : 2;
            }
            else if (page == MODES) reset();
            else prompt(HOME);
            return NO_ACTION;
        }
        if (direction != 0) {
            int size = page == INTERRUPT || page == MODES ? 3 : 2;
            choice = (choice + size + direction) % size;
            return NO_ACTION;
        }
        if (action != OK) return NO_ACTION;
        if (page == MODES) {
            subset = choice == 0;
            byFolder = choice == 1;
            prompt(byFolder ? FOLDERS : subset ? PICK : REVIEW);
        } else if (choice == 0) return secondary(BACK);
        else if (page == QUIT) { prompt(HOME); return EXIT; }
        else if (page == INTERRUPT) {
            int result = choice == 2 ? STOP_AND_EXIT : STOP;
            prompt(HOME);
            return result;
        } else if (page == REVIEW && quantity() > 0) return UPLOAD;
        return NO_ACTION;
    }

    static final String[] KEYS = {"1","2","3","退格", "4","5","6","清空",
            "7","8","9","左移", ".", "0", "右移","保存"};
    int row = IP, key, cursor;
    boolean editing, address;
    String value = "", error = "", host = "", pin = "";

    // OpenMemories ScalarInput.j. Ungrouped Android key codes are fallbacks for a D-pad.
    static int decode(int scan, int android) {
        switch (scan) {
            case 103: case 608: return UP;
            case 108: return DOWN;
            case 105: return LEFT;
            case 106: return RIGHT;
            case 232: return OK;
            case 514: case 229: return BACK;
            case 595: case 513: return ERASE;
            case 522: case 525: case 528: case 635: return NEXT;
            case 523: case 526: case 529: case 634: return PREV;
            case 520: return FN;
            // ILCE-7RM2 rear control 10. Some bodies report the individual button function.
            case 638: // ISV_KEY_AEL_AFMF
            case 532: // ISV_KEY_AEL
            case 533: // ISV_KEY_AFMF
                return IMAGE_INDEX;
            case 589: // ISV_KEY_SLI_AF_MF_AEL is the lever itself (control 8).
                return NONE;
            case 207: // ISV_KEY_PLAY. Playback belongs to the camera, not this app.
            case 515: // ISV_KEY_STASTOP. Do not start movie recording from this app.
                return NONE;
            case 622: return C1;
            case 623: return C2;
            case 659: // ISV_KEY_CUSTOM3
            case 607: // ISV_KEY_EXPAND_FOCUS (magnifier)
            case 588: // ISV_KEY_CUSTOM
            case 662: // ISV_KEY_VGRIP_CUSTOM3
                return C3;
        }
        switch (android) {
            case 19: return UP;
            case 20: return DOWN;
            case 21: return LEFT;
            case 22: return RIGHT;
            case 23: case 66: return OK;
            case 4: case 82: return BACK;
            case 67: return ERASE;
            case 168: return scan == 0 ? C3 : NONE; // Android KEYCODE_ZOOM_IN
            default: return NONE;
        }
    }

    static boolean repeatable(int action) {
        return action == UP || action == DOWN || action == LEFT || action == RIGHT
                || action == PREV || action == NEXT;
    }

    void edit(boolean ip) {
        address = ip;
        row = ip ? IP : PIN;
        editing = true;
        value = ip ? host : pin;
        cursor = value.length();
        key = 0;
        error = "";
    }

    int press(int action, boolean sending) {
        if (page != HOME) return secondary(action);
        if (sending) {
            if (action == BACK || action == OK) prompt(INTERRUPT);
            return NO_ACTION;
        }
        if (editing) return keyboard(action);
        switch (action) {
            case BACK: prompt(QUIT); break;
            case C1: edit(true); break;
            case C2: edit(false); break;
            case C3: row = FORMAT; return FORMAT;
            case FN: row = SCAN; return SCAN;
            case PREV: case UP: row = (row + ROWS - 1) % ROWS; break;
            case NEXT: case DOWN: row = (row + 1) % ROWS; break;
            case LEFT: case RIGHT:
                if (row == FORMAT) return FORMAT;
                row = (row + (action == LEFT ? ROWS - 1 : 1)) % ROWS;
                break;
            case OK:
                if (row == IP || row == PIN) edit(row == IP);
                else return row;
                break;
            case ERASE: guide = 0; prompt(GUIDE); break;
        }
        return NO_ACTION;
    }

    String caption(int i) { return !address && i == 12 ? "末尾" : KEYS[i]; }

    private int keyboard(int action) {
        int index = key;
        switch (action) {
            case BACK: editing = false; error = ""; value = ""; return NO_ACTION;
            case LEFT: key = key / 4 * 4 + (key + 3) % 4; return NO_ACTION;
            case RIGHT: key = key / 4 * 4 + (key + 1) % 4; return NO_ACTION;
            case UP: key = (key + 12) % 16; return NO_ACTION;
            case DOWN: key = (key + 4) % 16; return NO_ACTION;
            case PREV: key = (key + 15) % 16; return NO_ACTION;
            case NEXT: key = (key + 1) % 16; return NO_ACTION;
            case ERASE: index = 3; break;
            case FN: index = 15; break;
            case C1: index = 11; break;
            case C2: index = 14; break;
            case C3: index = 12; break;
            case OK: break;
            default: return NO_ACTION;
        }
        error = "";
        switch (index) {
            case 3:
                if (cursor > 0) {
                    value = value.substring(0, cursor - 1) + value.substring(cursor);
                    cursor--;
                }
                break;
            case 7: value = ""; cursor = 0; break;
            case 11: cursor = Math.max(0, cursor - 1); break;
            case 14: cursor = Math.min(value.length(), cursor + 1); break;
            case 15:
                if (address) {
                    String ip = normalize(value);
                    if (ip == null) { error = "请输入四段 IP，每段 0 到 255"; break; }
                    host = ip;
                } else {
                    if (!value.matches("[0-9]{6}")) { error = "请输入六位配对码"; break; }
                    pin = value;
                }
                editing = false;
                value = "";
                row = address ? PIN : SEND;
                return address ? ACCEPT_IP : ACCEPT_PIN;
            default:
                if (index == 12 && !address) { cursor = value.length(); break; }
                if (value.length() == (address ? 15 : 6)) { error = "已满，请先用 C4 退格"; break; }
                value = value.substring(0, cursor) + KEYS[index] + value.substring(cursor);
                cursor++;
        }
        return NO_ACTION;
    }

    static String normalize(String s) {
        String[] parts = s.split("\\.", -1);
        if (parts.length != 4) return null;
        StringBuilder result = new StringBuilder();
        for (String part : parts) {
            if (!part.matches("[0-9]{1,3}")) return null;
            int n = Integer.parseInt(part);
            if (n > 255) return null;
            if (result.length() > 0) result.append('.');
            result.append(n);
        }
        return result.toString();
    }
}
