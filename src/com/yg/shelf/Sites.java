package com.yg.shelf;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 自定义站点：把任意漫画站的主页 / 搜索页地址放进来，就能用 App 内置的浏览器壳去看。
 *
 * 数据落 /sdcard/天鹅绒房间/sites.json，字段都做了缺省兼容（旧文件少字段不会崩）：
 * { "active": "<id>", "last": { "<id>": "<url>" }, "sites": [ {…} ] }
 */
public final class Sites {

    public static class Site {
        public String id = "";
        public String name = "";
        public String home = "";
        /** 站内搜索地址，用 %s 代表关键词；留空表示该站不支持自动搜索 */
        public String search = "";
        public String note = "";

        public String host() {
            String u = home == null ? "" : home.trim();
            u = u.replaceFirst("^[a-zA-Z]+://", "");
            int slash = u.indexOf('/');
            if (slash >= 0) {
                u = u.substring(0, slash);
            }
            return u;
        }

        public String homeUrl() {
            String u = home == null ? "" : home.trim();
            if (u.length() == 0) {
                return "";
            }
            if (!u.matches("^[a-zA-Z]+://.*")) {
                u = "https://" + u;
            }
            return u;
        }

        public String searchUrl(String kw) {
            String k = kw == null ? "" : kw.trim();
            String t = search == null ? "" : search.trim();
            String enc = enc(k);
            if (t.length() > 0) {
                if (t.contains("%s")) {
                    return t.replace("%s", enc);
                }
                if (t.contains("{q}")) {
                    return t.replace("{q}", enc);
                }
                if (t.contains("%d")) {
                    return t.replace("%d", enc);
                }
                // 只给了搜索页地址：拼 ?keyword=
                return t + (t.contains("?") ? "&" : "?") + "keyword=" + enc;
            }
            return homeUrl();
        }

        public String label() {
            return name != null && name.length() > 0 ? name : host();
        }
    }

    private static final String FILE = "/sdcard/天鹅绒房间/sites.json";
    private static final List<Site> LIST = new ArrayList<Site>();
    private static final Map<String, String> LAST = new LinkedHashMap<String, String>();
    private static String active = "";
    private static boolean loaded;

    private Sites() {
    }

    private static File file() {
        File f = new File(FILE);
        File dir = f.getParentFile();
        if (dir != null && !dir.isDirectory()) {
            dir.mkdirs();
        }
        return f;
    }

    public static synchronized void load(Context c) {
        if (loaded) {
            return;
        }
        loaded = true;
        try {
            File f = file();
            if (!f.isFile() || f.length() == 0) {
                return;
            }
            StringBuilder sb = new StringBuilder();
            BufferedReader r = new BufferedReader(
                    new InputStreamReader(new FileInputStream(f), "UTF-8"));
            String line;
            while ((line = r.readLine()) != null) {
                sb.append(line);
            }
            r.close();
            JSONObject o = new JSONObject(sb.toString());
            active = o.optString("active", "");
            JSONObject last = o.optJSONObject("last");
            if (last != null) {
                java.util.Iterator<String> it = last.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    LAST.put(k, last.optString(k, ""));
                }
            }
            JSONArray arr = o.optJSONArray("sites");
            LIST.clear();
            for (int i = 0; arr != null && i < arr.length(); i++) {
                JSONObject s = arr.optJSONObject(i);
                if (s == null) {
                    continue;
                }
                Site g = new Site();
                g.id = s.optString("id", "s" + i);
                g.name = s.optString("name", "");
                g.home = s.optString("home", "");
                g.search = s.optString("search", "");
                g.note = s.optString("note", "");
                if (g.home.length() > 0) {
                    LIST.add(g);
                }
            }
        } catch (Throwable t) {
            Dbg.ex("sites load", t);
        }
    }

    public static synchronized void save(Context c) {
        try {
            JSONObject o = new JSONObject();
            o.put("active", active);
            JSONObject last = new JSONObject();
            for (Map.Entry<String, String> e : LAST.entrySet()) {
                last.put(e.getKey(), e.getValue() == null ? "" : e.getValue());
            }
            o.put("last", last);
            JSONArray arr = new JSONArray();
            for (Site s : LIST) {
                JSONObject j = new JSONObject();
                j.put("id", s.id);
                j.put("name", s.name);
                j.put("home", s.home);
                j.put("search", s.search);
                j.put("note", s.note);
                arr.put(j);
            }
            o.put("sites", arr);
            File f = file();
            File tmp = new File(f.getAbsolutePath() + ".tmp");
            FileOutputStream fo = new FileOutputStream(tmp);
            fo.write(o.toString(2).getBytes("UTF-8"));
            fo.close();
            tmp.renameTo(f);
        } catch (Throwable t) {
            Dbg.ex("sites save", t);
        }
    }

    public static synchronized List<Site> list(Context c) {
        load(c);
        return new ArrayList<Site>(LIST);
    }

    public static synchronized Site byId(Context c, String id) {
        load(c);
        for (Site s : LIST) {
            if (s.id.equals(id)) {
                return s;
            }
        }
        return null;
    }

    public static synchronized Site activeSite(Context c) {
        load(c);
        for (Site s : LIST) {
            if (s.id.equals(active)) {
                return s;
            }
        }
        return LIST.isEmpty() ? null : LIST.get(0);
    }

    public static synchronized String activeId() {
        return active;
    }

    public static synchronized void setActive(Context c, String id) {
        load(c);
        active = id == null ? "" : id;
        save(c);
    }

    public static synchronized String lastUrl(String id) {
        String u = LAST.get(id);
        return u == null ? "" : u;
    }

    public static synchronized void setLastUrl(Context c, String id, String url) {
        if (id == null || id.length() == 0 || url == null || url.length() == 0) {
            return;
        }
        LAST.put(id, url);
        save(c);
    }

    /** 新增或更新；返回落库后的站点（新建时已分配 id） */
    public static synchronized Site upsert(Context c, Site s) {
        load(c);
        if (s.id == null || s.id.length() == 0) {
            s.id = "s" + System.currentTimeMillis();
        }
        for (int i = 0; i < LIST.size(); i++) {
            if (LIST.get(i).id.equals(s.id)) {
                LIST.set(i, s);
                save(c);
                return s;
            }
        }
        LIST.add(s);
        if (active.length() == 0) {
            active = s.id;
        }
        save(c);
        return s;
    }

    public static synchronized void remove(Context c, String id) {
        load(c);
        for (int i = LIST.size() - 1; i >= 0; i--) {
            if (LIST.get(i).id.equals(id)) {
                LIST.remove(i);
            }
        }
        LAST.remove(id);
        if (id != null && id.equals(active)) {
            active = LIST.isEmpty() ? "" : LIST.get(0).id;
        }
        save(c);
    }

    public static synchronized int count(Context c) {
        load(c);
        return LIST.size();
    }

    /** 关键词做 URL 编码（空格用 %20，避免部分站点把 + 当字面量） */
    public static String enc(String s) {
        try {
            return java.net.URLEncoder.encode(s == null ? "" : s, "UTF-8").replace("+", "%20");
        } catch (Throwable t) {
            return s == null ? "" : s;
        }
    }
}
