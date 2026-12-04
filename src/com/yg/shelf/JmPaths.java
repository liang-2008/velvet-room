package com.yg.shelf;

import java.io.File;

/** JM 本地目录约定：/sdcard/天鹅绒房间/jm/<id>-<标题>/ 章节_页码.webp */
public final class JmPaths {

    public static final String ROOT = "/sdcard/天鹅绒房间/jm";

    private JmPaths() {
    }

    public static String safeName(String title) {
        String safe = (title == null ? "" : title).replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        if (safe.length() > 50) {
            safe = safe.substring(0, 50);
        }
        return safe;
    }

    /** 按 id 找已存在的目录（标题可能改过，所以按前缀匹配） */
    public static File dirOf(String id) {
        File base = new File(ROOT);
        String[] names = base.list();
        if (names == null || id == null || id.length() == 0) {
            return null;
        }
        for (String n : names) {
            if (n.startsWith(id + "-")) {
                return new File(base, n);
            }
        }
        return null;
    }

    public static int countIn(File dir) {
        if (dir == null || !dir.isDirectory()) {
            return 0;
        }
        String[] fs = dir.list(new java.io.FilenameFilter() {
            public boolean accept(File d, String name) {
                return name.endsWith(".webp") || name.endsWith(".jpg")
                        || name.endsWith(".png") || name.endsWith(".jpeg");
            }
        });
        return fs == null ? 0 : fs.length;
    }
}
