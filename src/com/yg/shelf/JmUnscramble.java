package com.yg.shelf;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;

import java.io.File;
import java.io.FileOutputStream;
import java.security.MessageDigest;
import java.util.Locale;

/**
 * JM 图片「切割」还原。
 *
 * 站点对较新的作品把整页图横向切成 num 条后上下颠倒重排（防抓取），网页端由 JS 还原。
 * 规则（与 JMComic-Crawler-Python 的 JmImageTool 一致）：
 *   aid <  220980            → 未打乱
 *   aid <  268850            → num = 10
 *   aid >= 268850            → x = aid < 421926 ? 10 : 8
 *                              num = (ord(md5(aid + 5位页码)[末位]) % x) * 2 + 2
 * 注意：md5 里的文件名要用**去掉扩展名**的 5 位页码（00001），带 .webp 会算错。
 */
public final class JmUnscramble {

    public static final int SCRAMBLE_ID = 220980;
    public static final int SCRAMBLE_268850 = 268850;
    public static final int SCRAMBLE_421926 = 421926;
    private static final String MARK = ".fixed";

    private JmUnscramble() {
    }

    /** 分割数；0 表示这张不需要还原 */
    public static int num(int aid, int page) {
        if (aid <= 0 || page <= 0) {
            return 0;
        }
        if (aid < SCRAMBLE_ID) {
            return 0;
        }
        if (aid < SCRAMBLE_268850) {
            return 10;
        }
        int x = aid < SCRAMBLE_421926 ? 10 : 8;
        String md5 = md5Hex(aid + String.format(Locale.ROOT, "%05d", page));
        if (md5.length() == 0) {
            return 0;
        }
        int last = md5.charAt(md5.length() - 1);
        return (last % x) * 2 + 2;
    }

    /** 按官方算法把条带还原：第 i 条从底部取，顺序反过来贴到顶部 */
    public static Bitmap decode(Bitmap src, int num) {
        if (src == null || num <= 1) {
            return src;
        }
        int w = src.getWidth();
        int h = src.getHeight();
        if (w <= 0 || h <= num) {
            return src;
        }
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        Paint pt = new Paint();
        pt.setFilterBitmap(false);
        int move = h / num;
        int over = h % num;
        for (int i = 0; i < num; i++) {
            int ySrc = h - (move * (i + 1)) - over;
            int yDst = move * i;
            int m = move;
            if (i == 0) {
                m += over;
            } else {
                yDst += over;
            }
            if (ySrc < 0) {
                m += ySrc;
                ySrc = 0;
            }
            if (ySrc + m > h) {
                m = h - ySrc;
            }
            if (m <= 0) {
                continue;
            }
            cv.drawBitmap(src, new Rect(0, ySrc, w, ySrc + m), new Rect(0, yDst, w, yDst + m), pt);
        }
        return out;
    }

    public static File markerOf(File img) {
        return new File(img.getParentFile(), img.getName() + MARK);
    }

    /** 已下好的文件就地还原（带回滚保护：先写临时文件再替换） */
    public static boolean fixFile(File img, int aid, int page) {
        if (img == null || !img.isFile() || img.length() == 0) {
            return false;
        }
        File mark = markerOf(img);
        if (mark.isFile()) {
            return false;      // 已经处理过，绝不重复还原（会再次切碎）
        }
        int num = num(aid, page);
        if (num <= 1) {
            writeMark(mark);
            return false;
        }
        Bitmap src = null;
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            src = BitmapFactory.decodeFile(img.getAbsolutePath(), o);
            if (src == null) {
                return false;
            }
            Bitmap fixed = decode(src, num);
            String name = img.getName().toLowerCase(Locale.ROOT);
            Bitmap.CompressFormat fmt = name.endsWith(".png") ? Bitmap.CompressFormat.PNG
                    : name.endsWith(".webp") ? Bitmap.CompressFormat.WEBP
                    : Bitmap.CompressFormat.JPEG;
            File tmp = new File(img.getParentFile(), img.getName() + ".tmp");
            FileOutputStream fo = new FileOutputStream(tmp);
            fixed.compress(fmt, 95, fo);
            fo.flush();
            fo.close();
            if (fixed != src) {
                fixed.recycle();
            }
            if (tmp.length() > 0) {
                if (!tmp.renameTo(img)) {
                    img.delete();
                    tmp.renameTo(img);
                }
                writeMark(mark);
                Dbg.log("unscramble " + img.getName() + " num=" + num + " aid=" + aid);
                return true;
            }
            tmp.delete();
        } catch (Throwable t) {
            Dbg.ex("unscramble " + img.getName(), t);
        } finally {
            if (src != null && !src.isRecycled()) {
                src.recycle();
            }
        }
        return false;
    }

    private static void writeMark(File mark) {
        try {
            FileOutputStream fo = new FileOutputStream(mark);
            fo.write(new byte[0]);
            fo.close();
        } catch (Throwable ignored) {
        }
    }

    /**
     * 从文件名猜页码：兼容 001_0005.webp / 0005.webp / 00005.webp 三种命名。
     */
    public static int pageOf(String name) {
        if (name == null) {
            return 0;
        }
        String base = name;
        int dot = base.lastIndexOf('.');
        if (dot > 0) {
            base = base.substring(0, dot);
        }
        int us = base.lastIndexOf('_');
        if (us >= 0) {
            base = base.substring(us + 1);
        }
        try {
            return Integer.parseInt(base.replaceAll("[^0-9]", ""));
        } catch (Exception e) {
            return 0;
        }
    }

    public static int aidOf(File dir) {
        if (dir == null || dir.getName() == null) {
            return 0;
        }
        String n = dir.getName();
        int dash = n.indexOf('-');
        String head = dash > 0 ? n.substring(0, dash) : n;
        try {
            return Integer.parseInt(head.replaceAll("[^0-9]", ""));
        } catch (Exception e) {
            return 0;
        }
    }

    private static String md5Hex(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] d = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) {
                sb.append(String.format(Locale.ROOT, "%02x", b & 0xff));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }
}
