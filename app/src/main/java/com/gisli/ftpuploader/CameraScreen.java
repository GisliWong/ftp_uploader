package com.gisli.ftpuploader;

import android.graphics.Canvas;
import android.graphics.Bitmap;
import android.graphics.RectF;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;

import static com.gisli.ftpuploader.CameraControls.*;
import static com.gisli.ftpuploader.CameraGlyphs.*;

/** A single full-screen surface. Fractions use the measured viewport, never the phone density. */
final class CameraScreen extends View {
    private static final int DARK = 0xff0b0f13, TILE = 0xff202831, OFF = 0xffc4d0db,
            WHITE = 0xfff9fcff, SELECTED = 0xffffb642, BLACK = 0xff111318, ALERT = 0xffffaa8d;
    private static final String[] LABEL = {"Wi-Fi", "手机 IP", "配对码", "照片格式", "刷新照片", "开始上传"};
    private static final String[] SHORTCUT = {"", "C1", "C2", "C3", "Fn", ""};
    private final MainActivity activity;
    private final CameraControls focus;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final CameraInk ink;
    private static final int[] ROW_ICONS = {ICON_WIFI, ICON_SMARTPHONE, ICON_KEY_ROUND,
            ICON_IMAGES, ICON_REFRESH_CW, ICON_UPLOAD};
    private float w, h, scale;
    String wifi = "设置网络", format = "JPEG + RAW", summary = "扫描中", status = "";
    String filename = "", counter = "";
    boolean sending, cancelling, exiting, failed;
    int percent, batchPercent;
    String link = "", stats = "";
    String photoName = "", photoInfo = "", review = "";
    final Bitmap[] images = new Bitmap[MAX_TILES];
    final boolean[] loaded = new boolean[MAX_TILES];
    private int pressed = -1;

    CameraScreen(MainActivity activity, CameraControls focus) {
        super(activity);
        this.activity = activity;
        ink = new CameraInk(getResources());
        this.focus = focus;
        setFocusable(true);
        setFocusableInTouchMode(true);

        setBackgroundColor(DARK);
    }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        w = getWidth();
        h = getHeight();
        if (w <= 0 || h <= 0) return;
        scale = Math.min(w / 640f, h / 400f);
        if (focus.page == GUIDE) { guide(c); return; }
        if (focus.page == FOLDERS || (focus.page == REVIEW && focus.byFolder)) {
            folders(c);
            if (focus.page == REVIEW) overlay(c);
            return;
        }
        if (sending) transfer(c);
        else if (focus.editing) keypad(c);
        else if (focus.page == PICK || (focus.page == REVIEW && focus.subset)) picker(c);
        else home(c);
        if (focus.page != HOME && focus.page != PICK) overlay(c);
    }

    private void text(Canvas c, String s, float left, float right, float y, float size,
                      int color, Paint.Align alignment) {
        ink.line(c, s, left, right, y, size * scale, color, alignment, -1);
    }

    private void center(Canvas c, String s, float y, float size, int color) {
        text(c, s, .04f*w, .96f*w, y*h, size, color, Paint.Align.CENTER);
    }

    private void block(Canvas c, float x, float y, float r, float b, int color) {
        paint.setColor(color);
        c.drawRect(x, y, r, b, paint);
    }

    private void home(Canvas c) {
        text(c, "FTP Uploader", .036f*w, .55f*w, .065f*h, 31, WHITE, Paint.Align.LEFT);
        text(c, "2.4 GHz   /   v1.7", .56f*w, .964f*w, .065f*h, 21, OFF, Paint.Align.RIGHT);
        for (int i = 0; i < ROWS; i++) {
            float y = (.13f + i * .115f) * h;
            boolean selected = focus.row == i;
            int fg = selected ? BLACK : WHITE;
            block(c, .03f*w, y, .97f*w, y + .105f*h, selected ? SELECTED : TILE);
            String value;
            switch (i) {
                case WIFI: value = wifi; break;
                case IP: value = focus.host.length() == 0 ? "未设置" : focus.host; break;
                case PIN: value = focus.pin.length() == 0 ? "未设置" : focus.pin; break;
                case FORMAT: value = format; break;
                case SCAN: value = "扫描存储卡"; break;
                default: value = summary;
            }
            float mid = y + .0525f*h;
            ink.icon(c, ROW_ICONS[i], .068f*w, mid, 28*scale, fg);
            text(c, LABEL[i], .114f*w, .312f*w, mid, 26, fg, Paint.Align.LEFT);
            text(c, SHORTCUT[i], .318f*w, .38f*w, mid, 20, selected ? BLACK : OFF, Paint.Align.LEFT);
            text(c, value, .39f*w, .945f*w, mid, 26, fg, Paint.Align.RIGHT);
        }
        center(c, status, .862f, 22, failed ? ALERT : WHITE);
        center(c, "拨轮选择   中央键确认   C4 帮助与关于   MENU 返回", .951f, 20, OFF);
    }

    private void keypad(Canvas c) {
        text(c, focus.address ? "手机 IP 地址" : "六位配对码", .035f*w, .59f*w, .067f*h, 28, WHITE, Paint.Align.LEFT);
        text(c, "MENU 返回", .61f*w, .965f*w, .067f*h, 22, OFF, Paint.Align.RIGHT);
        block(c, .03f*w, .132f*h, .97f*w, .27f*h, 0xff151c24);
        String s = focus.value;
        float cut = ink.line(c, s, .05f*w, .95f*w, .198f*h, 37*scale, WHITE,
                Paint.Align.CENTER, focus.cursor);
        block(c, cut - 1.5f*scale, .15f*h, cut + 1.5f*scale, .249f*h, SELECTED);
        for (int i = 0; i < KEYS.length; i++) {
            float x = (.03f + (i % 4) * .237f)*w, y = (.295f + (i / 4) * .145f)*h;
            boolean selected = focus.key == i;
            float right = x + .228f*w;
            block(c, x, y, right, y + .132f*h, selected ? SELECTED : TILE);
            String label = focus.caption(i);
            int icon = i == 3 ? ICON_DELETE : i == 7 ? ICON_ERASER :
                    i == 11 ? ICON_CHEVRON_LEFT : i == 14 ? ICON_CHEVRON_RIGHT :
                    i == 15 ? ICON_CHECK : -1;
            int color = selected ? BLACK : WHITE;
            float mid = y + .066f*h;
            if (icon >= 0) {
                ink.icon(c, icon, x + .055f*w, mid, 27*scale, color);
                text(c, label, x + .086f*w, right - .018f*w, mid, 25, color, Paint.Align.CENTER);
            } else if (i == 12 && focus.address) {
                // The punctuation key needs a dot big enough to see on the rear LCD.
                paint.setColor(color);
                c.drawCircle((x + right)/2, mid + 5*scale, 4*scale, paint);
            } else {
                text(c, label, x + .008f*w, right - .008f*w, mid,
                        label.length() == 1 ? 34 : 26, color, Paint.Align.CENTER);
            }
        }
        if (focus.error.length() > 0) center(c, focus.error, .933f, 23, ALERT);
        else center(c, "C1 左移    C2 右移    C4 退格    Fn 保存", .933f, 21, OFF);
    }

    private void picker(Canvas c) {
        text(c, "选图上传   " + (focus.photo + 1) + "/" + focus.available, .03f*w, .63f*w,
                .064f*h, 25, WHITE, Paint.Align.LEFT);
        text(c, "已选 " + focus.marked.cardinality() + " 张", .64f*w, .97f*w,
                .064f*h, 24, SELECTED, Paint.Align.RIGHT);
        int first = focus.firstPhoto();
        boolean single = focus.tiles == 1;
        int cols = single ? 1 : focus.tiles == PAGE_SIZE ? 3 : 4;
        int rows = focus.tiles / cols;
        float gap = 6*scale, tw = (.96f*w + gap)/cols, th = ((single ? .68f : .60f)*h + gap)/rows;
        for (int i = 0; i < focus.tiles && first + i < focus.available; i++) {
            float l = .02f*w + tw*(i%cols), t = (single ? .116f : .125f)*h + th*(i/cols);
            float r = l + tw - gap, b = t + th - gap;
            boolean selected = focus.photo == first + i;
            int fg = selected ? SELECTED : TILE;
            block(c,l,t,r,b,fg);
            float edge = Math.max(2, 4*scale);
            block(c,l+edge,t+edge,r-edge,b-edge,DARK);
            Bitmap image = images[i];
            if (image != null && !image.isRecycled()) {
                float ratio = Math.min((r-l-2*edge)/image.getWidth(),(b-t-2*edge)/image.getHeight());
                float dx = image.getWidth()*ratio*.5f, dy = image.getHeight()*ratio*.5f;
                float x = (l+r)/2, y = (t+b)/2;
                paint.setFilterBitmap(true);
                paint.setColor(WHITE);
                c.drawBitmap(image, null, new RectF(x-dx,y-dy,x+dx,y+dy), paint);
            } else {
                text(c, loaded[i] ? "无预览" : "...", l+edge,r-edge,(t+b)/2,20,OFF,Paint.Align.CENTER);
            }
            float side = (cols == 4 ? 21 : 28)*scale;
            boolean checked = focus.marked.get(first+i);
            block(c,l+edge,t+edge,l+edge+side,t+edge+side,checked ? SELECTED : 0xbb202831);
            if (checked) ink.icon(c, ICON_CHECK,l+edge+side/2,t+edge+side/2,side,BLACK);
            else text(c,""+(first+i+1),l+edge+1,l+edge+side-1,t+edge+side/2,16,WHITE,Paint.Align.CENTER);
        }
        center(c,photoName + "   " + photoInfo,single ? .842f : .773f,21,WHITE);
        if (!single) center(c,"左右或拨轮选图   上下翻页   C3 放大",.859f,20,OFF);
        String next = single ? "十二图" : cols == 4 ? "六图" : "大图";
        // Draw the index grid directly so it also works without a system symbol font.
        float left = .05f*w, mid = .95f*h;
        for (int i = 0; i < 9; i++) {
            float x = left + (i % 3) * 10 * scale;
            float y = mid + ((i / 3 - 1) * 7 - 2.5f) * scale;
            block(c, x, y, x + 8*scale, y + 5*scale, SELECTED);
        }
        text(c, "索引键 " + next, left + 36*scale, .38f*w, mid, 20, SELECTED, Paint.Align.LEFT);
        text(c, "中央键勾选   Fn 确认   MENU 返回", .39f*w, .95f*w, mid, 20, SELECTED, Paint.Align.RIGHT);
    }

    private void folders(Canvas c) {
        int n = focus.folders.size();
        text(c,"按文件夹上传",.03f*w,.49f*w,.068f*h,27,WHITE,Paint.Align.LEFT);
        text(c,(focus.folder+1) + " / " + n + "    " + format,.50f*w,.97f*w,.068f*h,21,OFF,Paint.Align.RIGHT);
        int first = (focus.folder/FOLDER_ROWS)*FOLDER_ROWS;
        for (int i=0; i<FOLDER_ROWS && first+i<n; i++) {
            int index = first+i;
            Folder item = focus.folders.get(index);
            float y = (.145f+i*.122f)*h;
            boolean selected = index == focus.folder;
            int fg = selected ? BLACK : WHITE;
            block(c,.03f*w,y,.97f*w,y+.11f*h,selected ? SELECTED : TILE);
            float mid = y + .055f*h, x = .078f*w, edge = 13*scale;
            boolean checked = focus.chosen.get(index);
            block(c,x-edge,mid-edge,x+edge,mid+edge,fg);
            if (checked) ink.icon(c,ICON_CHECK,x,mid,24*scale,selected ? SELECTED : BLACK);
            else {
                edge -= 2*scale;
                block(c,x-edge,mid-edge,x+edge,mid+edge,selected ? SELECTED : TILE);
            }
            text(c,item.label,.13f*w,.70f*w,mid,24,fg,Paint.Align.LEFT);
            text(c,item.count+" 张",.72f*w,.94f*w,mid,23,fg,Paint.Align.RIGHT);
        }
        center(c,"已选 "+focus.chosen.cardinality()+" 个文件夹    共 "+focus.quantity()+" 张",.798f,22,SELECTED);
        center(c,"上下选择    左右翻页    中央键勾选",.872f,20,WHITE);
        center(c,"Fn 确认上传    MENU 返回",.949f,20,OFF);
    }

    private static final String[][] HELP = {
        {"连接手机","打开手机上的相机收片，选择保存位置","手机开启接收，记下 IP 和六位配对码",
         "相机连同一网络或手机 2.4 GHz 热点","用 C1 输入手机 IP，C2 输入配对码","每次重新开启接收都要更新配对码"},
        {"按键说明","主页拨轮选择，中央键确认，MENU 返回","C3 切换照片格式，Fn 刷新存储卡",
         "输入时用方向键选择数字，中央键输入","C1 左移，C2 右移，C4 退格，Fn 保存","按 MENU 放弃当前输入"},
        {"选择上传内容","左右换图，上下翻页，索引键或 C1 换视图","索引键在 AF/MF/AEL 拨杆中央",
         "选文件夹时上下移动，左右翻页","中央键勾选或取消，Fn 查看上传数量","选择开始上传并按中央键确认"},
        {"传输与原片","可重复选择当前格式的全部有效照片","JPEG 和 ARW 分开计数，卡上原片保留",
         "无预览也可按文件名选择原片","按 MENU 确认停止后，传完本张再停","FTP 明文传输，请使用可信网络"},
        {"重复上传","确认页按 C3 放大键或左右键切换",
         "保留副本  同名自动加编号，默认使用","覆盖  校验成功后替换同名原片",
         "跳过  发送前查同一目录，同名就跳过","请同时更新手机端，选择仅对本批有效"},
        {"关于与版权","FTP Uploader  v1.7    A7R II / PMCA","独立开发，非索尼官方应用",
         "应用与照片版权归各自权利人","Noto Sans SC   SIL OFL 1.1","Lucide / Feather   ISC / MIT"},
        {"项目说明","项目负责人  Gisli","github.com/GisliWong",
         "本项目开源，免费使用","负责人不收取费用，也不从中获利","若您付费获取本应用，请联系卖方"},
        {"连续上传","同一次接收可上传多批照片","确认上传后，手机先接收本批信息",
         "手机确认后开始传图，保存后计数","传完一批可继续选图，无需重新配对","使用旧版手机时自动切换为普通 FTP"}
    };

    private void guide(Canvas c) {
        String[] lines = HELP[focus.guide];
        text(c,lines[0],.05f*w,.78f*w,.097f*h,29,SELECTED,Paint.Align.LEFT);
        text(c,(focus.guide+1)+" / "+HELP.length,.78f*w,.95f*w,.097f*h,22,OFF,Paint.Align.RIGHT);
        for (int i=1;i<lines.length;i++) {
            float y = (.185f+(i-1)*.132f)*h;
            block(c,.03f*w,y,.97f*w,y+.119f*h,TILE);
            text(c,lines[i],.059f*w,.941f*w,y+.059f*h,23,WHITE,Paint.Align.LEFT);
        }
        center(c,"左右键或拨轮翻页    MENU 返回",.925f,21,OFF);
    }

    private void overlay(Canvas c) {
        String title, tip;
        String[] options;
        switch (focus.page) {
            case MODES:
                title = "开始上传";
                tip = format + "    共 " + focus.available + " 张";
                options = new String[] {"选图上传", "按文件夹上传", "全部上传"};
                break;
            case REVIEW:
                title = focus.byFolder ? "上传已选文件夹？" : focus.subset ? "上传已选照片？" : "上传全部照片？";
                tip = review;
                options = new String[] {"返回", "开始上传"};
                break;
            case QUIT:
                title = "退出程序？";
                tip = "原片保留在卡中";
                options = new String[] {"继续使用", "退出程序"};
                break;
            default:
                title = "停止上传？";
                tip = "本张保存完成后停止，不再发送下一张";
                options = new String[] {"继续上传", "停止并返回", "停止并退出"};
        }
        block(c,0,0,w,h,0xc0000000);
        block(c,.10f*w,.095f*h,.90f*w,.91f*h,TILE);
        center(c,title,.20f,29,WHITE);
        center(c,tip,.31f,21,OFF);
        if (focus.page == REVIEW) {
            String policy = focus.policy == Conflict.REPLACE ? "覆盖，替换原文件" :
                    focus.policy == Conflict.SKIP ? "跳过，同名不发送" : "保留副本，自动编号";
            center(c,"C3 放大键或左右键    " + policy, .395f,20,
                    focus.policy == Conflict.REPLACE ? ALERT : SELECTED);
        }
        for (int i=0; i<options.length; i++) {
            float y = (options.length == 3 ? .387f : .478f) + .136f*i;
            block(c,.16f*w,y*h,.84f*w,(y+.116f)*h,i==focus.choice?SELECTED:DARK);
            center(c,options[i],y+.058f,25,i==focus.choice?BLACK:WHITE);
        }
        center(c, focus.page == REVIEW ? "上下或拨轮选择    中央键确认    MENU 返回" :
                "拨轮选择    中央键确认    MENU 返回",.848f,19,OFF);
    }

    private void transfer(Canvas c) {
        center(c, cancelling ? (exiting ? "已确认退出，正在收尾" : "已确认停止，正在收尾") : link, .082f, 25, WHITE);
        center(c, filename, .214f, 26, WHITE);
        center(c, "本张   " + counter + "     " + percent + "%", .333f, 23, SELECTED);
        block(c,.07f*w,.391f*h,.93f*w,.427f*h,TILE);
        block(c,.07f*w,.391f*h,(.07f+.86f*percent/100f)*w,.427f*h,SELECTED);
        center(c,stats,.51f,21,OFF);
        center(c,"整批进度    " + batchPercent + "%",.644f,25,WHITE);
        block(c,.07f*w,.708f*h,.93f*w,.753f*h,TILE);
        block(c,.07f*w,.708f*h,(.07f+.86f*batchPercent/100f)*w,.753f*h,WHITE);
        center(c,cancelling ? "传完本张即停止，请勿关机或断网" : "MENU 选择停止或退出    原片保留在卡中",.90f,20,cancelling ? SELECTED : OFF);
    }

    private int hit(float x, float y) {
        if (sending || focus.page != HOME || w <= 0 || h <= 0) return -1;
        x /= w;
        y /= h;
        if (x < .03f || x >= .97f) return -1;
        if (focus.editing) {
            if (y < .295f || y >= .875f) return -1;
            return 4 * (int)((y - .295f) / .145f) + (int)((x - .03f) / .237f);
        }
        return y < .13f || y >= .82f ? -1 : (int)((y - .13f) / .115f);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        int index = hit(e.getX(), e.getY());
        if (e.getAction() == MotionEvent.ACTION_DOWN) pressed = index;
        if (e.getAction() == MotionEvent.ACTION_CANCEL) pressed = -1;
        if (e.getAction() == MotionEvent.ACTION_UP && pressed == index && index >= 0) {
            if (focus.editing && index < KEYS.length) focus.key = index;
            else if (!focus.editing && index < ROWS) focus.row = index;
            else return true;
            activity.handle(OK);
            pressed = -1;
        }
        return true;
    }
}
