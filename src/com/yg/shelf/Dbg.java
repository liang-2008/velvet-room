package com.yg.shelf;

import java.io.File;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 把运行过程写到 /sdcard/天鹅绒房间/debug.log，方便排查（我这边能直接读） */
public final class Dbg {

    private static final String DIR = "/sdcard/天鹅绒房间";
    private static final String FILE = "debug.log";
    private static final long MAX = 256 * 1024;
    private static boolean on = true;

    private Dbg() {
    }

    public static void log(String msg) {
        if (!on) {
            return;
        }
        try {
            File dir = new File(DIR);
            if (!dir.isDirectory() && !dir.mkdirs()) {
                on = false;
                return;
            }
            File f = new File(dir, FILE);
            if (f.length() > MAX) {
                File old = new File(dir, FILE + ".old");
                old.delete();
                f.renameTo(old);
            }
            FileWriter w = new FileWriter(f, true);
            String ts = new SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT).format(new Date());
            w.write(ts + " " + msg + "\n");
            w.close();
        } catch (Throwable ignored) {
            on = false;
        }
    }

    public static void ex(String where, Throwable t) {
        if (t == null) {
            return;
        }
        StringBuilder sb = new StringBuilder("EX ").append(where).append(": ");
        sb.append(t.getClass().getName()).append(": ").append(t.getMessage());
        StackTraceElement[] st = t.getStackTrace();
        for (int i = 0; i < st.length && i < 6; i++) {
            sb.append("\n    at ").append(st[i].toString());
        }
        log(sb.toString());
    }
}
