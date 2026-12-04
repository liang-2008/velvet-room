package com.yg.shelf;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 全部数据都在这里：索引、页序、标签、书架顺序、扫描与缩略图。 */
public class Store {

    private static final String[] IMG_EXT = {".jpg", ".jpeg", ".png", ".webp"};
    private static final Pattern NUM_RE = Pattern.compile("^\\s*(\\d{5,})(?![0-9])");
    private static final Pattern SQ_RE = Pattern.compile("^[\\[［]([^\\[\\]［］]{1,60})[\\]］]");
    private static final Pattern PT_RE = Pattern.compile("^[\\(（]([^\\(\\)（）]{1,60})[\\)）]");
    /** 括号里所有的组 */
    private static final Pattern GROUP_RE = Pattern.compile("[\\[［\\(（]([^\\[\\]［］\\(\\)（）]{1,60})[\\]］\\)）]");
    /** 活动名：C91 / C102 / CP30 / FF22 / COMIC1☆5 / 例大祭 / コミケ 这类不是作者 */
    private static final Pattern EVENT_RE = Pattern.compile(
            "^(?i)(c|ct|cp|cpz|cwt|ff|cg|m3|akb|comic1|comic\\s*city|コミケ|コミティア|例大祭|"
            + "winter|summer|comic\\s*market)\\d{0,4}$");

    private static Store inst;

    public static synchronized Store get(Context c) {
        if (inst == null) {
            inst = new Store(c.getApplicationContext());
        }
        return inst;
    }

    private final Context ctx;
    public final List<Book> books = new ArrayList<Book>();
    public static final String LOOSE = "散人";
    /** 导入区：外部文件移动到这里，和图片文件夹一起参与分组/标签 */
    public static final String IMPORT_DIR = "/sdcard/天鹅绒房间/导入";
    private final Set<String> bigAuthors = new HashSet<String>();
    private final Map<String, String> authorLabel = new HashMap<String, String>();
    private final Map<String, String> authorAlias = new HashMap<String, String>();
    private final Map<String, Integer> pdfPages = new HashMap<String, Integer>();
    private final Map<String, String> noteCache = new HashMap<String, String>();
    /** gid -> {artist, parody, language}，来自抓取的 eh_tags.json */
    private final Map<String, String[]> ehTags = new HashMap<String, String[]>();
    private final Map<String, List<String>> ehAllTags = new HashMap<String, List<String>>();
    /** gid -> {uploader, language}，来自 EhViewer 的 eh.db */
    private final Map<String, String[]> ehMeta = new HashMap<String, String[]>();
    private final Map<Integer, List<String>> filesCache = new HashMap<Integer, List<String>>();
    private final Map<Integer, List<String>> seqCache = new HashMap<Integer, List<String>>();

    private JSONObject order = new JSONObject();
    private JSONObject pref = new JSONObject();

    private final File shelfDir;
    private final File libFile;
    private final File orderFile;
    private final File prefFile;
    private final File metaFile;
    private JSONObject meta = new JSONObject();
    private final File thumbDir;
    private final File miniDir;

    private volatile boolean scanning;
    private volatile String scanNote = "";

    private Store(Context c) {
        ctx = c;
        File sd = new File("/sdcard/天鹅绒房间");
        if (sd.isDirectory() || sd.mkdirs()) {
            shelfDir = sd;
        } else {
            shelfDir = c.getFilesDir();
        }
        migrateOld();
        libFile = new File(shelfDir, "library.json");
        orderFile = new File(shelfDir, "order.json");
        prefFile = new File(shelfDir, "pref.json");
        metaFile = new File(shelfDir, "jm_meta.json");
        meta = readJsonFile(metaFile);
        thumbDir = new File(c.getCacheDir(), "thumbs");
        miniDir = new File(c.getCacheDir(), "mini");
        if (!thumbDir.isDirectory()) {
            thumbDir.mkdirs();
        }
        if (!miniDir.isDirectory()) {
            miniDir.mkdirs();
        }
        readPref();
        loadEhMeta();
        loadEhTags();
        readOrder();
        loadLibrary();
    }

    /** 旧版本数据在 /sdcard/Shelf，第一次运行新版本时自动搬过来（旧文件保留） */
    private void migrateOld() {
        File old = new File("/sdcard/Shelf");
        if (!old.isDirectory()) {
            return;
        }
        String[] names = {"library.json", "pref.json", "order.json"};
        for (String name : names) {
            File src = new File(old, name);
            File dst = new File(shelfDir, name);
            if (!src.isFile() || dst.exists()) {
                continue;
            }
            try {
                byte[] data = readAll(src);
                FileOutputStream fos = new FileOutputStream(dst);
                fos.write(data);
                fos.close();
            } catch (Exception ignored) {
            }
        }
    }

    // ---------------- 基础 ----------------

    public boolean isScanning() {
        return scanning;
    }

    public String scanNote() {
        return scanNote;
    }

    public File indexFile() {
        return libFile;
    }

    private static byte[] readAll(File f) throws IOException {
        FileInputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    private String readText(File f) {
        try {
            return new String(readAll(f), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    private void writeJson(File f, JSONObject obj) {
        File tmp = new File(f.getPath() + ".tmp");
        try {
            FileOutputStream fos = new FileOutputStream(tmp);
            fos.write(obj.toString().getBytes(StandardCharsets.UTF_8));
            fos.close();
            if (!tmp.renameTo(f)) {
                tmp.delete();
            }
        } catch (Exception e) {
            try {
                FileOutputStream out = new FileOutputStream(f);
                out.write(obj.toString().getBytes(StandardCharsets.UTF_8));
                out.close();
            } catch (IOException ignored) {
            }
        }
    }

    private String readAsset(String name) {
        try {
            InputStream in = ctx.getAssets().open(name);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            in.close();
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    public void loadEhTags() {
        ehTags.clear();
        ehAllTags.clear();
        String text = readText(new File(shelfDir, "eh_tags.json"));
        if (text == null) {
            return;
        }
        try {
            JSONObject all = new JSONObject(text);
            java.util.Iterator<String> it = all.keys();
            while (it.hasNext()) {
                String gid = it.next();
                JSONObject o = all.optJSONObject(gid);
                if (o == null) {
                    continue;
                }
                String artist = first(o.optJSONArray("a"));
                String parody = first(o.optJSONArray("p"));
                String lang = first(o.optJSONArray("l"));
                ehTags.put(gid, new String[]{artist, parody, lang});
                JSONArray allArr = o.optJSONArray("all");
                List<String> tags = new ArrayList<String>();
                if (allArr != null) {
                    for (int k = 0; k < allArr.length(); k++) {
                        String t = allArr.optString(k, "").trim();
                        if (t.length() > 0 && !tags.contains(t)) {
                            tags.add(t);
                        }
                    }
                }
                ehAllTags.put(gid, tags);
            }
        } catch (Exception ignored) {
        }
    }

    private static String first(JSONArray arr) {
        if (arr == null || arr.length() == 0) {
            return "";
        }
        return arr.optString(0, "").trim();
    }

    public int ehTagCount() {
        return ehTags.size();
    }

    public void loadEhMeta() {
        ehMeta.clear();
        File f = new File(shelfDir, "eh_meta.json");
        String text = readText(f);
        if (text == null) {
            return;
        }
        try {
            JSONObject all = new JSONObject(text);
            java.util.Iterator<String> it = all.keys();
            while (it.hasNext()) {
                String gid = it.next();
                JSONObject o = all.optJSONObject(gid);
                if (o != null) {
                    ehMeta.put(gid, new String[]{o.optString("u", ""), o.optString("l", "")});
                }
            }
        } catch (Exception ignored) {
        }
    }

    public int ehMetaCount() {
        return ehMeta.size();
    }

    public void saveEhMeta(Map<String, String[]> data) {
        try {
            JSONObject all = new JSONObject();
            for (Map.Entry<String, String[]> e : data.entrySet()) {
                JSONObject o = new JSONObject();
                o.put("u", e.getValue()[0]);
                o.put("l", e.getValue()[1]);
                all.put(e.getKey(), o);
            }
            writeJson(new File(shelfDir, "eh_meta.json"), all);
            ehMeta.clear();
            ehMeta.putAll(data);
            loadLibrary();
        } catch (Exception ignored) {
        }
    }

    private JSONObject readJsonFile(File f) {
        try {
            String t = readText(f);
            return t == null || t.length() == 0 ? new JSONObject() : new JSONObject(t);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private void readPref() {
        noteCache.clear();
        String text = readText(prefFile);
        try {
            pref = text == null ? new JSONObject() : new JSONObject(text);
        } catch (Exception e) {
            pref = new JSONObject();
        }
    }

    private void readOrder() {
        String text = readText(orderFile);
        try {
            order = text == null ? new JSONObject() : new JSONObject(text);
        } catch (Exception e) {
            order = new JSONObject();
        }
    }

    public void loadLibrary() {
        books.clear();
        filesCache.clear();
        seqCache.clear();
        String json = readText(libFile);
        if (json == null) {
            json = readAsset("library.json");
        }
        if (json == null) {
            return;
        }
        try {
            JSONArray arr = new JSONArray(json);
            for (int k = 0; k < arr.length(); k++) {
                JSONObject o = arr.optJSONObject(k);
                if (o == null) {
                    continue;
                }
                Book b = new Book();
                b.i = books.size();
                b.id = o.optString("id", "");
                b.src = o.optString("src", "");
                b.dir = o.optString("dir", "");
                b.author = o.optString("author", "").trim();
                b.pages = o.optInt("pages", 0);
                b.title = o.optString("title", "");
                if (b.title.length() == 0) {
                    b.title = new File(b.dir).getName();
                }
                if (b.dir.length() > 0) {
                    b.mtime = new File(b.dir).lastModified();
                }
                String[] pn = new String[]{"", ""};
                parseName(b.title, pn);
                b.author = pn[1];
                String[] ex = AuthorParser.parseExtra(b.title);
                b.parody = ex[0];
                b.lang = ex[1];
                String gid = b.id;
                if (ehAllTags.containsKey(gid)) {
                    b.autoTags = new ArrayList<String>(ehAllTags.get(gid));
                }
                if (ehTags.containsKey(gid)) {
                    String[] t = ehTags.get(gid);
                    if (t[0].length() > 0) {
                        b.author = t[0];          // 站点标签里的 artist 最准
                    }
                    if (t[1].length() > 0) {
                        b.parody = t[1];
                    }
                    if (t[2].length() > 0) {
                        b.lang = t[2];
                    }
                }
                if (ehMeta.containsKey(gid)) {
                    String[] meta = ehMeta.get(gid);
                    b.uploader = meta[0];
                    if (b.lang.length() == 0) {
                        b.lang = meta[1];
                    }
                }
                b.tags = tagsOf(b.dir);
                books.add(b);
            }
        } catch (Exception e) {
            books.clear();
        }
        scanImports();
        computeAuthors();
    }

    /** 导入区里的 PDF / 单图，每个文件算一套 */
    private void scanImports() {
        File dir = new File(IMPORT_DIR);
        if (!dir.isDirectory()) {
            return;
        }
        File[] fs = dir.listFiles();
        if (fs == null) {
            return;
        }
        Arrays.sort(fs, new Comparator<File>() {
            public int compare(File a, File b) {
                return naturalCompare(a.getName(), b.getName());
            }
        });
        Set<String> known = new HashSet<String>();
        for (Book b : books) {
            known.add(b.dir);
        }
        for (File f : fs) {
            if (f.getName().startsWith(".")) {
                continue;
            }
            if (f.isDirectory()) {
                int cnt = countImages(f, 0);
                if (cnt <= 0) {
                    continue;
                }
                String path = f.getAbsolutePath();
                if (known.contains(path)) {
                    continue;
                }
                Book db = new Book();
                db.i = books.size();
                db.dir = path;
                db.kind = "image";
                db.src = "import";
                db.title = f.getName();
                String[] pn = new String[]{"", ""};
                parseName(f.getName(), pn);
                db.id = pn[0].length() > 0 ? pn[0] : f.getName();
                db.author = pn[1];
                db.pages = cnt;
                db.mtime = f.lastModified();
                db.tags = tagsOf(path);
                books.add(db);
                continue;
            }
            if (!f.isFile()) {
                continue;
            }
            String low = f.getName().toLowerCase(Locale.ROOT);
            boolean pdf = low.endsWith(".pdf");
            boolean img = low.endsWith(".jpg") || low.endsWith(".jpeg")
                    || low.endsWith(".png") || low.endsWith(".webp");
            if (!pdf && !img) {
                continue;
            }
            String path = f.getAbsolutePath();
            if (known.contains(path)) {
                continue;
            }
            Book b = new Book();
            b.i = books.size();
            b.dir = path;
            b.kind = pdf ? "pdf" : "image";
            b.src = "import";
            String name = f.getName();
            String body = name.substring(0, name.lastIndexOf('.'));
            b.title = body;
            String[] parsed = new String[]{"", ""};
            parseName(body, parsed);
            b.id = parsed[0].length() > 0 ? parsed[0] : body;
            b.author = parsed[1];
            b.pages = pdf ? pdfPageCount(f) : 1;
            b.mtime = f.lastModified();
            b.tags = tagsOf(path);
            books.add(b);
        }
    }

    public int pdfPageCount(File f) {
        Integer cached = pdfPages.get(f.getPath());
        if (cached != null) {
            return cached.intValue();
        }
        int n = 0;
        ParcelFileDescriptor pfd = null;
        PdfRenderer r = null;
        try {
            pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
            r = new PdfRenderer(pfd);
            n = r.getPageCount();
        } catch (Throwable ignored) {
        } finally {
            try {
                if (r != null) {
                    r.close();
                }
            } catch (Exception ignored) {
            }
            try {
                if (pfd != null) {
                    pfd.close();
                }
            } catch (Exception ignored) {
            }
        }
        pdfPages.put(f.getPath(), Integer.valueOf(n));
        return n;
    }

    /** 作者名归一化：大小写、空格、连字符、以及「Circle (Artist)」的后缀都算同一人 */
    private static String normalizeAuthor(String a) {
        return AuthorParser.normalize(a);
    }

    /** 作者名下 >=3 本才算一个作者组，其余统一进「散人」 */
    private void computeAuthors() {
        bigAuthors.clear();
        authorLabel.clear();
        Map<String, Integer> counts = new HashMap<String, Integer>();
        Map<String, Map<String, Integer>> variants =
                new HashMap<String, Map<String, Integer>>();
        // 先把「社团 (画师)」这种记录里的社团名映射到画师名
        for (Book b : books) {
            String circle = circleOf(b.title);
            if (circle.length() == 0) {
                continue;
            }
            String artist = b.author.trim();
            if (artist.length() == 0 || artist.equalsIgnoreCase(circle)) {
                continue;
            }
            String ck = normalizeAuthor(circle);
            String ak = normalizeAuthor(artist);
            if (ck.length() > 0 && ak.length() > 0 && !ck.equals(ak)) {
                authorAlias.put(ck, ak);
            }
        }
        for (Book b : books) {
            String a = b.author.trim();
            if (a.length() == 0) {
                continue;
            }
            String k = normalizeAuthor(a);
            String mapped = authorAlias.get(k);
            if (mapped != null) {
                k = mapped;
            }
            if (k.length() == 0) {
                continue;
            }
            Integer n = counts.get(k);
            counts.put(k, Integer.valueOf(n == null ? 1 : n.intValue() + 1));
            Map<String, Integer> vs = variants.get(k);
            if (vs == null) {
                vs = new HashMap<String, Integer>();
                variants.put(k, vs);
            }
            Integer c = vs.get(a);
            vs.put(a, Integer.valueOf(c == null ? 1 : c.intValue() + 1));
        }
        // 长短写法合并：Manatsu 与 Manatsu Roco 算同一人
        authorAlias.clear();
        List<String> keys = new ArrayList<String>(counts.keySet());
        Collections.sort(keys, new Comparator<String>() {
            public int compare(String a, String b) {
                return b.length() - a.length();
            }
        });
        for (String k : keys) {
            for (String p : keys) {
                if (!p.equals(k) && p.length() >= 5 && k.startsWith(p)
                        && counts.get(p).intValue() >= counts.get(k).intValue()) {
                    authorAlias.put(k, p);
                    break;
                }
            }
        }
        Map<String, Integer> merged = new HashMap<String, Integer>();
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            String target = authorAlias.get(e.getKey());
            if (target == null) {
                target = e.getKey();
            }
            Integer old = merged.get(target);
            merged.put(target, Integer.valueOf((old == null ? 0 : old.intValue())
                    + e.getValue().intValue()));
        }
        for (Map.Entry<String, Integer> e : merged.entrySet()) {
            if (e.getValue().intValue() >= 3) {
                bigAuthors.add(e.getKey());
            }
        }
        for (Map.Entry<String, Map<String, Integer>> e : variants.entrySet()) {
            String best = null;
            int bestN = -1;
            for (Map.Entry<String, Integer> v : e.getValue().entrySet()) {
                if (v.getValue().intValue() > bestN) {
                    bestN = v.getValue().intValue();
                    best = v.getKey();
                }
            }
            if (best != null) {
                String target = authorAlias.get(e.getKey());
                if (target == null) {
                    target = e.getKey();
                }
                String prev = authorLabel.get(target);
                if (prev == null || prev.length() < best.length()) {
                    authorLabel.put(target, best);
                }
            }
        }
    }

    /** 取「社团 (画师)」里的社团名 */
    private static String circleOf(String title) {
        String[] r = AuthorParser.parseFacts(title);
        return r[0];
    }

    /** 分组展示名（作者组显示最常见的原写法） */
    /** 一本书的全部标签：用户手动 + 站点抓取 */
    public List<String> tagsAll(Book b) {
        List<String> out = new ArrayList<String>(b.tags);
        for (String t : b.autoTags) {
            if (!out.contains(t)) {
                out.add(t);
            }
        }
        return out;
    }

    public String labelFor(String axis, String key) {
        if ("tag".equals(axis)) {
            return Tr.tag(key);
        }
        if ("parody".equals(axis)) {
            return Tr.value(key);
        }
        if ("author".equals(axis)) {
            String v = authorLabel.get(key);
            return Tr.artist(v == null ? key : v);
        }
        if ("__none__".equals(key)) {
            return "未标签";
        }
        return key;
    }

    // ---------------- 标签 / 偏好 ----------------

    public List<String> tagsOf(String dir) {
        List<String> out = new ArrayList<String>();
        JSONObject all = pref.optJSONObject("tags");
        if (all == null) {
            return out;
        }
        JSONArray arr = all.optJSONArray(dir);
        if (arr == null) {
            return out;
        }
        for (int k = 0; k < arr.length(); k++) {
            String t = arr.optString(k, "").trim();
            if (t.length() > 0 && !out.contains(t)) {
                out.add(t);
            }
        }
        return out;
    }

    public void setTags(Book b, List<String> tags) {
        try {
            JSONObject all = pref.optJSONObject("tags");
            if (all == null) {
                all = new JSONObject();
            }
            all.put(b.dir, new JSONArray(tags));
            pref.put("tags", all);
            writeJson(prefFile, pref);
            b.tags = new ArrayList<String>(tags);
            b.searchHay = null;
        } catch (Exception ignored) {
        }
    }

    /** 全局重命名一个标签 */
    public void renameTag(String from, String to) {
        rewriteTag(from, to, false);
    }

    /** 全局删除一个标签 */
    public void deleteTag(String tag) {
        rewriteTag(tag, null, true);
    }

    private void rewriteTag(String from, String target, boolean remove) {
        try {
            JSONObject all = pref.optJSONObject("tags");
            if (all == null) {
                return;
            }
            List<String> keys = new ArrayList<String>();
            java.util.Iterator<String> it = all.keys();
            while (it.hasNext()) {
                keys.add(it.next());
            }
            for (String dir : keys) {
                JSONArray arr = all.optJSONArray(dir);
                if (arr == null) {
                    continue;
                }
                JSONArray out = new JSONArray();
                boolean changed = false;
                java.util.Set<String> seen = new java.util.HashSet<String>();
                for (int k = 0; k < arr.length(); k++) {
                    String t = arr.optString(k, "");
                    if (t.equals(from)) {
                        changed = true;
                        if (!remove && target != null && target.length() > 0 && seen.add(target)) {
                            out.put(target);
                        }
                    } else if (seen.add(t)) {
                        out.put(t);
                    }
                }
                if (changed) {
                    all.put(dir, out);
                }
            }
            pref.put("tags", all);
            writeJson(prefFile, pref);
            for (Book b : books) {
                b.tags = tagsOf(b.dir);
                b.searchHay = null;
            }
        } catch (Exception ignored) {
        }
    }

    /** 每套的短感想，只显示，不参与作者分类（带内存缓存） */
    public String noteOf(Book b) {
        String cached = noteCache.get(b.dir);
        if (cached != null) {
            return cached;
        }
        JSONObject n = pref.optJSONObject("notes");
        String v = n == null ? "" : n.optString(b.dir, "");
        noteCache.put(b.dir, v);
        return v;
    }

    public void setNote(Book b, String text) {
        try {
            JSONObject n = pref.optJSONObject("notes");
            if (n == null) {
                n = new JSONObject();
            }
            if (text == null || text.trim().length() == 0) {
                n.remove(b.dir);
            } else {
                n.put(b.dir, text.trim());
            }
            pref.put("notes", n);
            writeJson(prefFile, pref);
            noteCache.put(b.dir, text == null ? "" : text.trim());
        } catch (Exception ignored) {
        }
    }

    /** 分组（作者/标签等）的感想 */
    public String groupNote(String axis, String key) {
        JSONObject n = pref.optJSONObject("groupNotes");
        if (n == null) {
            return "";
        }
        JSONObject byAxis = n.optJSONObject(axis);
        return byAxis == null ? "" : byAxis.optString(key, "");
    }

    public void setGroupNote(String axis, String key, String text) {
        try {
            JSONObject n = pref.optJSONObject("groupNotes");
            if (n == null) {
                n = new JSONObject();
            }
            JSONObject byAxis = n.optJSONObject(axis);
            if (byAxis == null) {
                byAxis = new JSONObject();
            }
            if (text == null || text.trim().length() == 0) {
                byAxis.remove(key);
            } else {
                byAxis.put(key, text.trim());
            }
            n.put(axis, byAxis);
            pref.put("groupNotes", n);
            writeJson(prefFile, pref);
        } catch (Exception ignored) {
        }
    }

    // ---------- JM 收藏（未下载也入书柜） ----------

    public void setJmCookie(String cookie) {
        try {
            pref.put("jmCookie", cookie);
            writeJson(prefFile, pref);
        } catch (Exception ignored) {
        }
    }

    public String jmCookie() {
        return pref.optString("jmCookie", "");
    }

    public void setEhCookie(String c) {
        try {
            pref.put("ehCookie", c == null ? "" : c);
            writeJson(prefFile, pref);
        } catch (Exception ignored) {
        }
    }

    // ---------- 浅色主题 / 最近阅读 / 搜索历史 / 限速 ----------

    public boolean lightTheme() {
        return pref.optBoolean("light", false);
    }

    public void setLightTheme(boolean on) {
        try {
            pref.put("light", on);
            writeJson(prefFile, pref);
        } catch (Exception ignored) {
        }
    }

    public void markRead(Book b) {
        if (b == null) {
            return;
        }
        try {
            JSONObject o = pref.optJSONObject("recent");
            if (o == null) {
                o = new JSONObject();
            }
            o.put(b.dir, System.currentTimeMillis());
            pref.put("recent", o);
            writeJson(prefFile, pref);
        } catch (Exception ignored) {
        }
    }

    public void clearRecent() {
        try {
            pref.put("recent", new JSONObject());
            writeJson(prefFile, pref);
        } catch (Exception ignored) {
        }
    }

    public long recentOf(Book b) {
        JSONObject o = pref.optJSONObject("recent");
        return o == null || b == null ? 0L : o.optLong(b.dir, 0L);
    }

    /** 「最近」轴：今天 / 昨天 / 本周 / 更早 / 未读 */
    public String recentBucket(Book b) {
        long t = recentOf(b);
        if (t <= 0) {
            return "未读";
        }
        long days = (System.currentTimeMillis() - t) / (24L * 3600 * 1000);
        if (days <= 0) {
            return "今天";
        }
        if (days == 1) {
            return "昨天";
        }
        if (days <= 7) {
            return "本周";
        }
        return "更早";
    }

    public JSONArray searchHistory() {
        JSONArray a = pref.optJSONArray("history");
        return a == null ? new JSONArray() : a;
    }

    public void addHistory(String q) {
        String k = q == null ? "" : q.trim();
        if (k.length() < 1) {
            return;
        }
        try {
            JSONArray old = searchHistory();
            JSONArray out = new JSONArray();
            out.put(k);
            for (int i = 0; i < old.length() && out.length() < 12; i++) {
                String v = old.optString(i, "");
                if (v.length() > 0 && !v.equals(k)) {
                    out.put(v);
                }
            }
            pref.put("history", out);
            writeJson(prefFile, pref);
        } catch (Exception ignored) {
        }
    }

    public void clearHistory() {
        try {
            pref.put("history", new JSONArray());
            writeJson(prefFile, pref);
        } catch (Exception ignored) {
        }
    }

    public int dlLimitKb() {
        return pref.optInt("dlLimit", 0);
    }

    public void setDlLimitKb(int kb) {
        try {
            pref.put("dlLimit", Math.max(0, kb));
            writeJson(prefFile, pref);
        } catch (Exception ignored) {
        }
    }

    public boolean wifiOnly() {
        return pref.optBoolean("wifiOnly", false);
    }

    public void setWifiOnly(boolean on) {
        try {
            pref.put("wifiOnly", on);
            writeJson(prefFile, pref);
        } catch (Exception ignored) {
        }
    }

    public String ehCookie() {
        return pref.optString("ehCookie", "");
    }

    /** JM 站点域名（默认 jmcomic-zzz.one；换镜像时可改） */
    public void setJmBase(String base) {
        try {
            pref.put("jmBase", base == null ? "" : base.trim());
            writeJson(prefFile, pref);
        } catch (Exception ignored) {
        }
    }

    public String jmBase() {
        return pref.optString("jmBase", "");
    }

    /** 「我的收藏」页路径（登录窗口里开过就会自动记住） */
    public void setJmFavPath(String path) {
        try {
            pref.put("jmFavPath", path == null ? "" : path);
            writeJson(prefFile, pref);
        } catch (Exception ignored) {
        }
    }

    public String jmFavPath() {
        return pref.optString("jmFavPath", "");
    }

    public JSONArray jmFav() {
        JSONArray a = pref.optJSONArray("jmFav");
        return a == null ? new JSONArray() : a;
    }

    public boolean isJmFav(String id) {
        JSONArray a = jmFav();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && id.equals(o.optString("id", ""))) {
                return true;
            }
        }
        return false;
    }

    public void addJmFav(String id, String title, String author, String cover) {
        try {
            JSONArray a = jmFav();
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null || !id.equals(o.optString("id", ""))) {
                    continue;
                }
                // 已有这条：补全之前缺的封面 / 作者 / 标题（同步时首次可能拿不到封面）
                boolean changed = false;
                if (o.optString("cover", "").length() == 0 && cover != null
                        && cover.length() > 0) {
                    o.put("cover", cover);
                    changed = true;
                }
                if (o.optString("author", "").length() == 0 && author != null
                        && author.length() > 0) {
                    o.put("author", author);
                    changed = true;
                }
                if (o.optString("title", "").length() == 0 && title != null
                        && title.length() > 0) {
                    o.put("title", title);
                    changed = true;
                }
                if (changed) {
                    pref.put("jmFav", a);
                    writeJson(prefFile, pref);
                }
                return;
            }
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("title", title);
            o.put("author", author);
            o.put("cover", cover);
            a.put(o);
            pref.put("jmFav", a);
            writeJson(prefFile, pref);
        } catch (Exception ignored) {
        }
    }

    /** 同步后标记：seen 里的标未删，不在 seen 里的标「站点已删」（本地保留，照常可看/可下） */
    public void markJmFavSeen(java.util.Set<String> seen) {
        try {
            JSONArray a = jmFav();
            int gone = 0;
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) {
                    continue;
                }
                boolean has = seen != null && seen.contains(o.optString("id", ""));
                o.put("missing", !has);
                if (!has) {
                    gone++;
                }
            }
            pref.put("jmFav", a);
            writeJson(prefFile, pref);
            Dbg.log("jmFav sync: total=" + a.length() + " missing=" + gone);
        } catch (Exception ignored) {
        }
    }

    public boolean jmFavMissing(String id) {
        JSONArray a = jmFav();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && id.equals(o.optString("id", ""))) {
                return o.optBoolean("missing", false);
            }
        }
        return false;
    }

    public void removeJmFav(String id) {
        try {
            JSONArray a = jmFav();
            JSONArray out = new JSONArray();
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null && !id.equals(o.optString("id", ""))) {
                    out.put(o);
                }
            }
            pref.put("jmFav", out);
            writeJson(prefFile, pref);
        } catch (Exception ignored) {
        }
    }

    /** 该 JM 作品是否已经下载过（本地有目录） */
    public boolean jmDownloaded(String id) {
        File dir = new File("/sdcard/天鹅绒房间/jm");
        String[] names = dir.list();
        if (names == null) {
            return false;
        }
        for (String n : names) {
            if (n.startsWith(id + "-")) {
                return true;
            }
        }
        return false;
    }

    // ---------- 相同漫画合并 ----------

    /** {被并掉的 dir: 保留的 dir} */
    private JSONObject mergedMap() {
        JSONObject o = pref.optJSONObject("merged");
        return o == null ? new JSONObject() : o;
    }

    public boolean isMerged(String dir) {
        return mergedMap().has(dir);
    }

    public int mergedCount() {
        return mergedMap().length();
    }

    /** 标题归一：去掉 [] （） 里的附注、标点和版本词，用来判断「是不是同一本」 */
    public static String sameKey(String title) {
        if (title == null) {
            return "";
        }
        String t = title.toLowerCase(Locale.ROOT);
        // 卷/话/上中下这类标记要保留（否则「其三」和「其二」会被当成同一本）
        t = t.replaceAll("[（(]\\s*(其[一二三四五六七八九十百零0-9]+)\\s*[）)]", " $1 ");
        t = t.replaceAll("[（(]\\s*(第[0-9一二三四五六七八九十百]+[话話卷章回])\\s*[）)]", " $1 ");
        t = t.replaceAll("[（(]\\s*(上|中|下|前篇|后篇|前編|後編|完结|完結|全)\\s*[）)]", " $1 ");
        t = t.replaceAll("\\[[^\\]]{0,40}\\]", " ")
                .replaceAll("［[^］]{0,40}］", " ")
                .replaceAll("\\([^)]{0,40}\\)", " ")
                .replaceAll("（[^）]{0,40}）", " ");
        t = t.replaceAll("(?i)(中国翻訳|中国翻译|中文|汉化|無修正|无修正|dl版|epub|zip|rar|"
                + "ai generated|ai生成|decensored|uncensored|color|全彩|同人志)", " ");
        // 统一去掉所有标点与装饰符（★☆♥ 这类也算），只留文字和数字
        t = t.replaceAll("[^\\p{L}\\p{N}]", "");
        return t.trim();
    }

    /** 归一标题 → 同名的书（只返回多于一本的组） */
    public Map<String, List<Book>> sameGroups() {
        Map<String, List<Book>> all = new LinkedHashMap<String, List<Book>>();
        for (Book b : books) {
            if (isMerged(b.dir)) {
                continue;
            }
            String k = sameKey(b.title);
            if (k.length() == 0) {
                k = "?" + b.dir;
            }
            List<Book> l = all.get(k);
            if (l == null) {
                l = new ArrayList<Book>();
                all.put(k, l);
            }
            l.add(b);
        }
        Map<String, List<Book>> out = new LinkedHashMap<String, List<Book>>();
        for (Map.Entry<String, List<Book>> e : all.entrySet()) {
            if (e.getValue().size() > 1) {
                out.put(e.getKey(), e.getValue());
            }
        }
        return out;
    }

    /** 把 drops 合并进 keep：标签取并集、收藏/进度/感想取非空，并记录合并关系 */
    public int mergeBooks(Book keep, List<Book> drops) {
        int n = 0;
        try {
            JSONObject m = mergedMap();
            List<String> tags = tagsOf(keep.dir);
            boolean fav = isFav(keep);
            int prog = progressOf(keep.i);
            String note = noteOf(keep);
            for (Book d : drops) {
                if (d == null || d.dir.equals(keep.dir)) {
                    continue;
                }
                for (String t : tagsOf(d.dir)) {
                    if (!tags.contains(t)) {
                        tags.add(t);
                    }
                }
                fav = fav || isFav(d);
                prog = Math.max(prog, progressOf(d.i));
                if (note.length() == 0) {
                    note = noteOf(d);
                }
                m.put(d.dir, keep.dir);
                n++;
            }
            setTags(keep, tags);
            if (fav && !isFav(keep)) {
                toggleFav(keep);
            }
            if (note.length() > 0) {
                setNote(keep, note);
            }
            if (prog > 1) {
                setProgress(keep.i, prog);
            }
            pref.put("merged", m);
            writeJson(prefFile, pref);
        } catch (Exception ignored) {
        }
        return n;
    }

    public void unmergeAll() {
        try {
            pref.put("merged", new JSONObject());
            writeJson(prefFile, pref);
        } catch (Exception ignored) {
        }
    }

    /** 按目录片段找已入库的书（如 "/eh/123456-"） */
    public Book bookOfDir(String marker) {
        if (marker == null || marker.length() == 0) {
            return null;
        }
        for (Book b : books) {
            if (b.dir != null && b.dir.contains(marker)) {
                return b;
            }
        }
        return null;
    }

    /** JM 作品 id → 已下载进书架的 Book（目录名形如 jm/<id>-<标题>） */
    public Book bookOfJm(String id) {
        if (id == null || id.length() == 0) {
            return null;
        }
        String key = "/jm/" + id + "-";
        for (Book b : books) {
            if (b.dir != null && b.dir.contains(key)) {
                return b;
            }
        }
        return null;
    }

    // ---------- JM / EH 下载时记下的作者与分类（用于自动分组） ----------

    public void putMeta(String id, String title, String author, String tags) {
        if (id == null || id.length() == 0) {
            return;
        }
        try {
            JSONObject o = new JSONObject();
            o.put("title", title == null ? "" : title);
            o.put("author", author == null ? "" : author);
            o.put("tags", tags == null ? "" : tags);
            meta.put(id, o);
            writeJson(metaFile, meta);
        } catch (Exception ignored) {
        }
    }

    /** 把 jm_meta.json 里的作者/标签灌进对应的书：目录形如 jm/<id>-标题、eh/<gid>-标题 */
    public int applyMeta() {
        if (meta.length() == 0) {
            return 0;
        }
        int n = 0;
        for (Book b : books) {
            if (b.dir == null) {
                continue;
            }
            String id = null;
            int k = b.dir.indexOf("/jm/");
            if (k >= 0) {
                id = b.dir.substring(k + 4);
            }
            int e = b.dir.indexOf("/eh/");
            if (e >= 0) {
                id = b.dir.substring(e + 4);
            }
            if (id == null) {
                continue;
            }
            int dash = id.indexOf('-');
            if (dash > 0) {
                id = id.substring(0, dash);
            }
            if (id.indexOf('/') >= 0) {
                id = id.substring(0, id.indexOf('/'));
            }
            JSONObject m = meta.optJSONObject(id);
            if (m == null) {
                continue;
            }
            String au = m.optString("author", "").trim();
            if (au.length() > 0 && !au.equals(b.author)) {
                b.author = au;
                b.searchHay = null;
                b.searchFlat = null;
                n++;
            }
            String tg = m.optString("tags", "").trim();
            if (tg.length() > 0) {
                for (String t : tg.split("/")) {
                    String tt = t.trim();
                    if (tt.length() > 0 && !b.autoTags.contains(tt)) {
                        b.autoTags.add(tt);
                        b.searchHay = null;
                        b.searchFlat = null;
                    }
                }
            }
        }
        Dbg.log("applyMeta touched=" + n + " books=" + books.size());
        return n;
    }

    /** 删除一本书的本地文件并从书架移除（随后需要重扫） */
    public boolean deleteBook(Book b) {
        if (b == null) {
            return false;
        }
        boolean ok = deleteRecursive(new File(b.dir));
        books.remove(b);
        Dbg.log("delete book " + b.dir + " ok=" + ok);
        return ok;
    }

    /** 删除某个 JM / EH 作品目录（按 id 找） */
    public boolean deleteById(String id, boolean eh) {
        File dir = eh ? bookDir("/eh/" + id + "-") : new File("/sdcard/天鹅绒房间/jm");
        if (eh) {
            return dir != null && deleteRecursive(dir);
        }
        File base = new File("/sdcard/天鹅绒房间/jm");
        String[] names = base.list();
        if (names == null) {
            return false;
        }
        for (String n : names) {
            if (n.startsWith(id + "-")) {
                return deleteRecursive(new File(base, n));
            }
        }
        return false;
    }

    private File bookDir(String marker) {
        for (Book b : books) {
            if (b.dir != null && b.dir.contains(marker)) {
                return new File(b.dir);
            }
        }
        return null;
    }

    private boolean deleteRecursive(File f) {
        if (f == null || !f.exists()) {
            return false;
        }
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) {
                    deleteRecursive(k);
                }
            }
        }
        return f.delete();
    }

    public boolean hasMeta(String id) {
        return id != null && meta.has(id);
    }

    public int metaCount() {
        return meta.length();
    }

    public boolean isFav(Book b) {
        JSONArray arr = pref.optJSONArray("fav");
        if (arr == null) {
            return false;
        }
        for (int i = 0; i < arr.length(); i++) {
            if (b.dir.equals(arr.optString(i, ""))) {
                return true;
            }
        }
        return false;
    }

    public void toggleFav(Book b) {
        try {
            JSONArray arr = pref.optJSONArray("fav");
            JSONArray out = new JSONArray();
            boolean found = false;
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    String d = arr.optString(i, "");
                    if (d.equals(b.dir)) {
                        found = true;
                    } else if (d.length() > 0) {
                        out.put(d);
                    }
                }
            }
            if (!found) {
                out.put(b.dir);
            }
            pref.put("fav", out);
            writeJson(prefFile, pref);
        } catch (Exception ignored) {
        }
    }

    public int progressOf(int i) {
        if (i < 0 || i >= books.size()) {
            return 1;
        }
        JSONObject p = pref.optJSONObject("progress");
        if (p == null) {
            return 1;
        }
        return Math.max(1, p.optInt(books.get(i).dir, 1));
    }

    public void setProgress(int i, int page) {
        if (i < 0 || i >= books.size() || page < 1) {
            return;
        }
        try {
            JSONObject p = pref.optJSONObject("progress");
            if (p == null) {
                p = new JSONObject();
            }
            p.put(books.get(i).dir, page);
            pref.put("progress", p);
            writeJson(prefFile, pref);
        } catch (Exception ignored) {
        }
    }

    // ---------------- 配置备份 ----------------

    public File exportConfig(File outDir) throws Exception {
        if (!outDir.isDirectory() && !outDir.mkdirs()) {
            throw new Exception("目录不可写");
        }
        JSONObject all = new JSONObject();
        all.put("pref", pref);
        all.put("order", order);
        all.put("version", 2);
        for (String name : new String[]{"eh_tags.json", "eh_meta.json"}) {
            String text = readText(new File(shelfDir, name));
            if (text != null) {
                all.put(name, text);
            }
        }
        String stamp = new java.text.SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT)
                .format(new java.util.Date());
        File f = new File(outDir, "配置备份_" + stamp + ".json");
        FileOutputStream fos = new FileOutputStream(f);
        fos.write(all.toString().getBytes(StandardCharsets.UTF_8));
        fos.close();
        return f;
    }

    public boolean importConfig(File f) {
        try {
            String text = new String(readAll(f), StandardCharsets.UTF_8);
            JSONObject all = new JSONObject(text);
            JSONObject p = all.optJSONObject("pref");
            JSONObject o = all.optJSONObject("order");
            if (p == null) {
                return false;
            }
            pref = p;
            writeJson(prefFile, pref);
            if (o != null) {
                order = o;
                writeJson(orderFile, order);
            }
            for (String name : new String[]{"eh_tags.json", "eh_meta.json"}) {
                String content = all.optString(name, "");
                if (content.length() > 0) {
                    try {
                        FileOutputStream fos = new FileOutputStream(new File(shelfDir, name));
                        fos.write(content.getBytes(StandardCharsets.UTF_8));
                        fos.close();
                    } catch (Exception ignored) {
                    }
                }
            }
            readPref();
            loadEhMeta();
            loadEhTags();
            readOrder();
            loadLibrary();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public List<String> roots() {
        List<String> out = new ArrayList<String>();
        JSONArray arr = pref.optJSONArray("roots");
        if (arr != null) {
            for (int k = 0; k < arr.length(); k++) {
                String r = arr.optString(k, "").trim();
                if (r.length() > 0 && !out.contains(r)) {
                    out.add(r);
                }
            }
        }
        if (out.isEmpty()) {
            out.add("/sdcard/EhViewer/download");
        }
        return out;
    }

    public void setRoots(List<String> roots) {
        try {
            pref.put("roots", new JSONArray(roots));
            writeJson(prefFile, pref);
        } catch (Exception ignored) {
        }
    }

    /** 当前书架顺序（目录列表） */
    public List<String> shelfDirs() {
        List<String> out = new ArrayList<String>();
        for (Book b : sortedByShelf()) {
            out.add(b.dir);
        }
        return out;
    }

    public void setShelfDirs(List<String> dirs) {
        try {
            pref.put("shelf", new JSONArray(dirs));
            writeJson(prefFile, pref);
        } catch (Exception ignored) {
        }
    }

    // ---------------- 页序 ----------------

    public List<String> filesOf(int i) {
        List<String> cached = filesCache.get(i);
        if (cached != null) {
            return cached;
        }
        List<String> names = new ArrayList<String>();
        if (i >= 0 && i < books.size()) {
            File dir = new File(books.get(i).dir);
            if (dir.isFile()) {
                // 导入区里的单张图片：这一套就是这一个文件
                names.add(dir.getName());
                filesCache.put(i, names);
                return names;
            }
            String[] all = dir.list();
            if (all != null) {
                for (String name : all) {
                    if (name.startsWith(".")) {
                        continue;
                    }
                    String low = name.toLowerCase(Locale.ROOT);
                    boolean ok = false;
                    for (String ext : IMG_EXT) {
                        if (low.endsWith(ext)) {
                            ok = true;
                            break;
                        }
                    }
                    if (ok && new File(dir, name).isFile()) {
                        names.add(name);
                    }
                }
            }
        }
        Collections.sort(names, new Comparator<String>() {
            public int compare(String a, String b) {
                return naturalCompare(a, b);
            }
        });
        filesCache.put(i, names);
        return names;
    }

    public List<String> seqOf(int i) {
        List<String> cached = seqCache.get(i);
        if (cached != null) {
            return cached;
        }
        List<String> base = filesOf(i);
        if (i < 0 || i >= books.size()) {
            return base;
        }
        List<String> out = new ArrayList<String>(base);
        JSONObject e = order.optJSONObject(books.get(i).dir);
        if (e != null) {
            JSONArray seq = e.optJSONArray("seq");
            if (seq != null) {
                List<String> manual = new ArrayList<String>();
                List<String> pool = new ArrayList<String>(base);
                for (int k = 0; k < seq.length(); k++) {
                    String name = seq.optString(k, "");
                    if (pool.remove(name)) {
                        manual.add(name);
                    }
                }
                for (String name : base) {
                    if (pool.contains(name) && !manual.contains(name)) {
                        manual.add(name);
                    }
                }
                out = manual;
            } else {
                String mode = e.optString("mode", "name");
                boolean desc = e.optBoolean("desc", false);
                if ("mtime".equals(mode)) {
                    final File dir = new File(books.get(i).dir);
                    Collections.sort(out, new Comparator<String>() {
                        public int compare(String a, String b) {
                            long ta = new File(dir, a).lastModified();
                            long tb = new File(dir, b).lastModified();
                            if (ta != tb) {
                                return ta < tb ? -1 : 1;
                            }
                            return naturalCompare(a, b);
                        }
                    });
                }
                if (desc) {
                    Collections.reverse(out);
                }
            }
        }
        seqCache.put(i, out);
        return out;
    }

    public void setSort(int i, String mode, boolean desc) {
        try {
            JSONObject e = order.optJSONObject(books.get(i).dir);
            if (e == null) {
                e = new JSONObject();
            }
            e.remove("seq");
            e.put("mode", mode);
            e.put("desc", desc);
            order.put(books.get(i).dir, e);
            writeJson(orderFile, order);
            seqCache.clear();
            dropThumb(i);
        } catch (Exception ignored) {
        }
    }

    public void resetSort(int i) {
        try {
            order.remove(books.get(i).dir);
            writeJson(orderFile, order);
            seqCache.clear();
            dropThumb(i);
        } catch (Exception ignored) {
        }
    }

    /** 按给定的页码顺序（1 起）写入手动页序 */
    public void setManualOrder(int i, List<Integer> orderPages) {
        try {
            List<String> cur = seqOf(i);
            JSONArray seq = new JSONArray();
            Set<Integer> used = new HashSet<Integer>();
            for (Integer p : orderPages) {
                int idx = p.intValue();
                if (idx >= 1 && idx <= cur.size() && used.add(Integer.valueOf(idx))) {
                    seq.put(cur.get(idx - 1));
                }
            }
            for (int k = 1; k <= cur.size(); k++) {
                if (!used.contains(Integer.valueOf(k))) {
                    seq.put(cur.get(k - 1));
                }
            }
            JSONObject e = new JSONObject();
            e.put("seq", seq);
            order.put(books.get(i).dir, e);
            writeJson(orderFile, order);
            seqCache.clear();
            dropThumb(i);
        } catch (Exception ignored) {
        }
    }

    /** 把当前显示顺序固化成手动顺序 */
    public void freezeOrder(int i) {
        try {
            JSONObject e = new JSONObject();
            e.put("seq", new JSONArray(seqOf(i)));
            order.put(books.get(i).dir, e);
            writeJson(orderFile, order);
            seqCache.clear();
            dropThumb(i);
        } catch (Exception ignored) {
        }
    }

    public File imageFile(int i, int n) {
        if (i < 0 || i >= books.size()) {
            return null;
        }
        File direct = new File(books.get(i).dir);
        if (direct.isFile()) {
            return n == 1 ? direct : null;
        }
        List<String> names = seqOf(i);
        if (n < 1 || n > names.size()) {
            return null;
        }
        File f = new File(new File(books.get(i).dir), names.get(n - 1));
        return f.isFile() ? f : null;
    }

    private void dropThumb(int i) {
        File f = thumbFileCached(i);
        if (f != null && f.isFile()) {
            f.delete();
        }
    }

    private File thumbFileCached(int i) {
        if (i < 0 || i >= books.size()) {
            return null;
        }
        String key = books.get(i).dir;
        return new File(thumbDir, (key.hashCode() & 0x7fffffff) + "-" + key.length() + ".jpg");
    }

    public File thumbFile(int i) {
        if (i >= 0 && i < books.size() && "pdf".equals(books.get(i).kind)) {
            return pdfThumb(books.get(i));
        }
        File cached = thumbFileCached(i);
        if (cached != null && cached.isFile() && cached.length() > 0) {
            return cached;
        }
        File src = imageFile(i, 1);
        if (src == null) {
            return null;
        }
        if (cached != null && resize(src, cached, 300, 420, 82)) {
            return cached;
        }
        return src;
    }

    private File pdfThumb(Book b) {
        String key = b.dir;
        File f = new File(thumbDir, "pdf-" + (key.hashCode() & 0x7fffffff) + "-" + key.length() + ".jpg");
        if (f.isFile() && f.length() > 0) {
            return f;
        }
        File src = new File(key);
        if (!src.isFile()) {
            return null;
        }
        ParcelFileDescriptor pfd = null;
        PdfRenderer r = null;
        try {
            pfd = ParcelFileDescriptor.open(src, ParcelFileDescriptor.MODE_READ_ONLY);
            r = new PdfRenderer(pfd);
            if (r.getPageCount() <= 0) {
                return null;
            }
            PdfRenderer.Page page = r.openPage(0);
            int pw = Math.max(1, page.getWidth());
            int ph = Math.max(1, page.getHeight());
            int w = 300;
            int h = Math.max(1, Math.round((float) ph / pw * 300));
            if (h > 420) {
                h = 420;
                w = Math.max(1, Math.round((float) pw / ph * 420));
            }
            Bitmap bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            bm.eraseColor(Color.WHITE);
            page.render(bm, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            page.close();
            File tmp = new File(f.getPath() + ".tmp");
            FileOutputStream fos = new FileOutputStream(tmp);
            bm.compress(Bitmap.CompressFormat.JPEG, 82, fos);
            fos.close();
            bm.recycle();
            return (tmp.renameTo(f) || f.isFile()) ? f : null;
        } catch (Throwable t) {
            return null;
        } finally {
            try {
                if (r != null) {
                    r.close();
                }
            } catch (Exception ignored) {
            }
            try {
                if (pfd != null) {
                    pfd.close();
                }
            } catch (Exception ignored) {
            }
        }
    }

    public File miniFile(int i, int n) {
        File src = imageFile(i, n);
        if (src == null) {
            return null;
        }
        String key = books.get(i).dir;
        File f = new File(miniDir, (key.hashCode() & 0x7fffffff) + "-" + key.length() + "-" + n + ".jpg");
        if (f.isFile() && f.length() > 0) {
            return f;
        }
        if (resize(src, f, 180, 240, 75)) {
            return f;
        }
        return src;
    }

    private static boolean resize(File src, File dst, int maxW, int maxH, int quality) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(src.getPath(), bounds);
            int w = bounds.outWidth, h = bounds.outHeight;
            if (w <= 0 || h <= 0) {
                return false;
            }
            int sample = 1;
            while (w / (sample * 2) >= maxW && h / (sample * 2) >= maxH) {
                sample *= 2;
            }
            BitmapFactory.Options opt = new BitmapFactory.Options();
            opt.inSampleSize = sample;
            opt.inPreferredConfig = Bitmap.Config.RGB_565;
            Bitmap bm = BitmapFactory.decodeFile(src.getPath(), opt);
            if (bm == null) {
                return false;
            }
            float scale = Math.min((float) maxW / bm.getWidth(), (float) maxH / bm.getHeight());
            if (scale > 1f) {
                scale = 1f;
            }
            int tw = Math.max(1, Math.round(bm.getWidth() * scale));
            int th = Math.max(1, Math.round(bm.getHeight() * scale));
            Bitmap out = Bitmap.createScaledBitmap(bm, tw, th, true);
            File tmp = new File(dst.getPath() + ".tmp");
            FileOutputStream fos = new FileOutputStream(tmp);
            out.compress(Bitmap.CompressFormat.JPEG, quality, fos);
            fos.close();
            if (out != bm) {
                out.recycle();
            }
            bm.recycle();
            return tmp.renameTo(dst) || dst.isFile();
        } catch (Throwable t) {
            return false;
        }
    }

    // ---------------- 排序与分组 ----------------

    public List<Book> sortedByShelf() {
        List<Book> list = new ArrayList<Book>(books);
        final Map<String, Integer> rank = new HashMap<String, Integer>();
        JSONArray shelf = pref.optJSONArray("shelf");
        if (shelf != null) {
            for (int k = 0; k < shelf.length(); k++) {
                rank.put(shelf.optString(k, ""), Integer.valueOf(k));
            }
        }
        Collections.sort(list, new Comparator<Book>() {
            public int compare(Book a, Book b) {
                Integer ra = rank.get(a.dir);
                Integer rb = rank.get(b.dir);
                if (ra != null && rb != null) {
                    return ra.intValue() - rb.intValue();
                }
                if (ra != null) {
                    return -1;
                }
                if (rb != null) {
                    return 1;
                }
                return naturalCompare(a.title, b.title);
            }
        });
        return list;
    }

    public String groupKey(Book b, String axis) {
        if ("recent".equals(axis)) {
            return recentBucket(b);
        }
        if ("author".equals(axis)) {
            String a = b.author.trim();
            if (a.length() == 0) {
                return LOOSE;
            }
            String k = normalizeAuthor(a);
            String target = authorAlias.get(k);
            if (target != null) {
                k = target;
            }
            return bigAuthors.contains(k) ? k : LOOSE;
        }
        if ("src".equals(axis)) {
            return b.src.length() > 0 ? b.src : "未知";
        }
        if ("year".equals(axis)) {
            if (b.mtime <= 0) {
                return "未知";
            }
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM", Locale.ROOT);
            return f.format(new java.util.Date(b.mtime));
        }
        if ("fav".equals(axis)) {
            return isFav(b) ? "已收藏" : "未收藏";
        }
        if ("uploader".equals(axis)) {
            return b.uploader.length() > 0 ? b.uploader : "未知";
        }
        if ("parody".equals(axis)) {
            return b.parody.length() > 0 ? b.parody : "未标注";
        }
        if ("lang".equals(axis)) {
            String l = b.lang.toLowerCase(Locale.ROOT);
            if ("chinese".equals(l)) {
                return "中文";
            }
            if ("english".equals(l)) {
                return "英文";
            }
            if ("japanese".equals(l)) {
                return "日文";
            }
            if ("korean".equals(l)) {
                return "韩文";
            }
            return "未标注";
        }
        if ("pages".equals(axis)) {
            int p = b.pages;
            if (p <= 20) {
                return "1–20 页";
            }
            if (p <= 50) {
                return "21–50 页";
            }
            if (p <= 100) {
                return "51–100 页";
            }
            if (p <= 200) {
                return "101–200 页";
            }
            return "200 页以上";
        }
        return "";
    }

    private static String normGroup(String v) {
        if (v == null) {
            return "";
        }
        String t = v.trim();
        t = t.replace('\u3000', ' ').replaceAll("\\s+", " ");
        t = t.replace('（', '(').replace('）', ')').replace('，', ',');
        return t;
    }

    public Map<String, Integer> groups(String axis) {
        Map<String, Integer> counts = new LinkedHashMap<String, Integer>();
        if ("tag".equals(axis)) {
            int none = 0;
            for (Book b : books) {
                List<String> all = tagsAll(b);
                if (all.isEmpty()) {
                    none++;
                }
                for (String t0 : all) {
                    String t = t0.trim();
                    if (t.length() == 0) {
                        continue;
                    }
                    String key = null;
                    for (String exist : counts.keySet()) {
                        if (exist.equalsIgnoreCase(t)) {
                            key = exist;
                            break;
                        }
                    }
                    if (key == null) {
                        key = t;
                    }
                    Integer c = counts.get(key);
                    counts.put(key, Integer.valueOf(c == null ? 1 : c.intValue() + 1));
                }
            }
            if (none > 0) {
                counts.put("__none__", Integer.valueOf(none));
            }
        } else {
            for (Book b : books) {
                String key = normGroup(groupKey(b, axis));
                Integer c = counts.get(key);
                counts.put(key, Integer.valueOf(c == null ? 1 : c.intValue() + 1));
            }
        }
        return counts;
    }

    /** 过滤 + 排序 + 搜索，供列表使用 */
    public List<Book> query(String q, String axis, String group, String sort) {
        String raw = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        String[] tokens = raw.length() == 0 ? new String[0] : raw.split("[\\s　]+");
        boolean searching = raw.length() > 0;

        JSONObject merged = mergedMap();
        List<Book> hits = new ArrayList<Book>();
        for (Book b : books) {
            if (merged.has(b.dir)) {      // 已合并掉的副本不重复出现
                continue;
            }
            if (searching && !matches(b, tokens)) {
                continue;
            }
            // 一旦在搜索，就不再按当前分组过滤，否则会出现"搜不到"
            if (!searching && axis != null && !"all".equals(axis)
                    && group != null && group.length() > 0) {
                if ("tag".equals(axis)) {
                    if ("__none__".equals(group)) {
                        if (!tagsAll(b).isEmpty()) {
                            continue;
                        }
                    } else if (!tagsAll(b).contains(group)) {
                        continue;
                    }
                } else if (!normGroup(group).equals(normGroup(groupKey(b, axis)))) {
                    continue;
                }
            }
            hits.add(b);
        }
        if ("recent".equals(axis)) {
            Collections.sort(hits, new Comparator<Book>() {
                public int compare(Book a, Book b) {
                    long x = recentOf(a);
                    long y = recentOf(b);
                    return x == y ? 0 : (y > x ? 1 : -1);
                }
            });
        }
        final boolean byPages = "pages".equals(sort);
        final boolean byMtime = "mtime".equals(sort);
        final boolean byAuthor = "author".equals(sort);
        final boolean byName = "name".equals(sort);
        if (byPages || byMtime || byAuthor || byName) {
            Collections.sort(hits, new Comparator<Book>() {
                public int compare(Book a, Book b) {
                    if (byPages) {
                        if (a.pages != b.pages) {
                            return b.pages - a.pages;
                        }
                    } else if (byMtime) {
                        if (a.mtime != b.mtime) {
                            return a.mtime > b.mtime ? -1 : 1;
                        }
                    } else if (byAuthor) {
                        String x = a.author.toLowerCase(Locale.ROOT);
                        String y = b.author.toLowerCase(Locale.ROOT);
                        if (x.length() == 0 && y.length() > 0) {
                            return 1;
                        }
                        if (y.length() == 0 && x.length() > 0) {
                            return -1;
                        }
                        int c = x.compareTo(y);
                        if (c != 0) {
                            return c;
                        }
                    }
                    return naturalCompare(a.title, b.title);
                }
            });
        } else {
            final Map<String, Integer> rank = new HashMap<String, Integer>();
            JSONArray shelf = pref.optJSONArray("shelf");
            if (shelf != null) {
                for (int k = 0; k < shelf.length(); k++) {
                    rank.put(shelf.optString(k, ""), Integer.valueOf(k));
                }
            }
            Collections.sort(hits, new Comparator<Book>() {
                public int compare(Book a, Book b) {
                    Integer ra = rank.get(a.dir);
                    Integer rb = rank.get(b.dir);
                    if (ra != null && rb != null) {
                        return ra.intValue() - rb.intValue();
                    }
                    if (ra != null) {
                        return -1;
                    }
                    if (rb != null) {
                        return 1;
                    }
                    return naturalCompare(a.title, b.title);
                }
            });
        }
        return hits;
    }

    /** 每个关键词都要命中；标点、空格、大小写都忽略 */
    private static boolean matches(Book b, String[] tokens) {
        if (b.searchHay == null) {
            StringBuilder raw = new StringBuilder();
            raw.append(b.title).append('\n').append(b.author).append('\n').append(b.id);
            for (String t : b.tags) {
                raw.append('\n').append(t);
            }
            b.searchHay = raw.toString().toLowerCase(Locale.ROOT);
            b.searchFlat = b.searchHay.replaceAll("[^\\p{L}\\p{N}]+", "");
        }
        String hay = b.searchHay;
        String flat = b.searchFlat;
        for (String token : tokens) {
            if (token.length() == 0) {
                continue;
            }
            String t = token.toLowerCase(Locale.ROOT);
            String tf = t.replaceAll("[^\\p{L}\\p{N}]+", "");
            boolean ok = hay.contains(t) || (tf.length() > 0 && flat.contains(tf));
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    /** 应用内自检：逐项返回「通过/失败 + 说明」 */
    public List<String> selfCheck() {
        List<String> out = new ArrayList<String>();
        out.add((books.size() > 0 ? "✓ " : "✗ ") + "索引：" + books.size() + " 套");

        int readable = 0, unreadable = 0, undecodable = 0;
        int probe = Math.min(books.size(), 40);
        for (int k = 0; k < probe; k++) {
            Book b = books.get(k);
            File f = "pdf".equals(b.kind) ? new File(b.dir) : imageFile(k, 1);
            if (f == null || !f.isFile()) {
                if (!"pdf".equals(b.kind)) {
                    unreadable++;
                }
                continue;
            }
            readable++;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            if (o.outWidth <= 0) {
                undecodable++;
            }
        }
        out.add((unreadable == 0 ? "✓ " : "✗ ") + "图片可读（抽查 " + probe + " 套）："
                + readable + " 正常 / " + unreadable + " 读不到");
        out.add((undecodable == 0 ? "✓ " : "✗ ") + "图片可解码：" + undecodable + " 张失败");

        Map<String, Integer> ag = groups("author");
        int loose = ag.containsKey(LOOSE) ? ag.get(LOOSE).intValue() : 0;
        int bad = 0;
        for (Map.Entry<String, Integer> e : ag.entrySet()) {
            if (!LOOSE.equals(e.getKey()) && e.getValue().intValue() < 3) {
                bad++;
            }
        }
        out.add((bad == 0 ? "✓ " : "✗ ") + "作者分组：" + (ag.size() - (loose > 0 ? 1 : 0))
                + " 组 / 散人 " + loose + " 套 / 违规组 " + bad);

        boolean importWritable;
        try {
            File d = new File(IMPORT_DIR);
            if (!d.isDirectory()) {
                d.mkdirs();
            }
            File probeFile = new File(d, ".selftest");
            FileOutputStream fos = new FileOutputStream(probeFile);
            fos.write(1);
            fos.close();
            importWritable = probeFile.delete();
        } catch (Exception e) {
            importWritable = false;
        }
        out.add((importWritable ? "✓ " : "✗ ") + "导入目录可写：" + IMPORT_DIR);

        boolean albumWritable;
        try {
            File pics = new File("/sdcard/Pictures/天鹅绒房间");
            if (!pics.isDirectory()) {
                pics.mkdirs();
            }
            File probeFile = new File(pics, ".selftest.jpg");
            FileOutputStream fos = new FileOutputStream(probeFile);
            fos.write(new byte[]{1, 2, 3});
            fos.close();
            albumWritable = probeFile.delete();
        } catch (Exception e) {
            albumWritable = false;
        }
        out.add((albumWritable ? "✓ " : "✗ ") + "相册目录可写：/sdcard/Pictures/天鹅绒房间");

        boolean exportWritable;
        try {
            File d = new File("/sdcard/Download/天鹅绒房间导出");
            if (!d.isDirectory()) {
                d.mkdirs();
            }
            File probeFile = new File(d, ".selftest");
            FileOutputStream fos = new FileOutputStream(probeFile);
            fos.write(1);
            fos.close();
            exportWritable = probeFile.delete();
        } catch (Exception e) {
            exportWritable = false;
        }
        out.add((exportWritable ? "✓ " : "✗ ") + "导出目录可写：/sdcard/Download/天鹅绒房间导出");
        out.add("索引文件：" + libFile.getAbsolutePath());
        return out;
    }

    // ---------------- 扫描 ----------------

    public interface ScanCallback {
        void onDone(int count);
    }

    public void startScan(final ScanCallback cb) {
        if (scanning) {
            return;
        }
        scanning = true;
        scanNote = "扫描中";
        Thread t = new Thread(new Runnable() {
            public void run() {
                int count = 0;
                try {
                    JSONArray out = new JSONArray();
                    Set<String> seen = new HashSet<String>();
                    for (String root : roots()) {
                        File r = new File(root);
                        if (!r.isDirectory()) {
                            continue;
                        }
                        File[] subs = r.listFiles();
                        if (subs == null) {
                            continue;
                        }
                        Arrays.sort(subs, new Comparator<File>() {
                            public int compare(File a, File b) {
                                return a.getName().compareToIgnoreCase(b.getName());
                            }
                        });
                        for (File sub : subs) {
                            if (!sub.isDirectory()) {
                                continue;
                            }
                            String key = sub.getAbsolutePath();
                            if (!seen.add(key)) {
                                continue;
                            }
                            int n = countImages(sub, 0);
                            if (n <= 0) {
                                continue;
                            }
                            String[] parsed = new String[]{"", ""};
                            parseName(sub.getName(), parsed);
                            JSONObject o = new JSONObject();
                            o.put("id", parsed[0].length() > 0 ? parsed[0] : sub.getName());
                            o.put("src", r.getName().toLowerCase(Locale.ROOT));
                            o.put("dir", key);
                            o.put("author", parsed[1]);
                            o.put("pages", n);
                            o.put("title", sub.getName());
                            out.put(o);
                        }
                    }
                    if (out.length() > 0) {
                        File tmp = new File(libFile.getPath() + ".tmp");
                        FileOutputStream fos = new FileOutputStream(tmp);
                        fos.write(out.toString().getBytes(StandardCharsets.UTF_8));
                        fos.close();
                        if (!tmp.renameTo(libFile)) {
                            tmp.delete();
                        }
                        loadLibrary();
                        count = out.length();
                        scanNote = "扫描完成：" + count;
                    } else {
                        scanNote = "没扫到图片";
                    }
                } catch (Exception e) {
                    scanNote = "扫描失败";
                } finally {
                    scanning = false;
                }
                try {
                    applyMeta();
                } catch (Exception ignored) {
                }
                if (cb != null) {
                    cb.onDone(count);
                }
            }
        });
        t.setDaemon(true);
        t.start();
    }

    private static int countImages(File dir, int depth) {
        if (depth > 6) {
            return 0;
        }
        File[] kids = dir.listFiles();
        if (kids == null) {
            return 0;
        }
        int n = 0;
        for (File f : kids) {
            if (f.isDirectory()) {
                n += countImages(f, depth + 1);
            } else {
                String low = f.getName().toLowerCase(Locale.ROOT);
                for (String ext : IMG_EXT) {
                    if (low.endsWith(ext)) {
                        n++;
                        break;
                    }
                }
            }
        }
        return n;
    }

    private static void parseName(String name, String[] out) {
        String[] r = AuthorParser.parse(name);
        out[0] = r[0];
        out[1] = r[1];
    }

    /** C102 / CT44 这类场次、平台、作品名都不算作者 */
    private static boolean isEventTag(String s) {
        return AuthorParser.isNoise(s);
    }

    // ---------------- 工具 ----------------

    public static int naturalCompare(String a, String b) {
        int i = 0, j = 0, la = a.length(), lb = b.length();
        while (i < la && j < lb) {
            char ca = a.charAt(i), cb = b.charAt(j);
            if (Character.isDigit(ca) && Character.isDigit(cb)) {
                int si = i, sj = j;
                while (i < la && Character.isDigit(a.charAt(i))) {
                    i++;
                }
                while (j < lb && Character.isDigit(b.charAt(j))) {
                    j++;
                }
                String na = trimZeros(a.substring(si, i));
                String nb = trimZeros(b.substring(sj, j));
                if (na.length() != nb.length()) {
                    return na.length() - nb.length();
                }
                int c = na.compareTo(nb);
                if (c != 0) {
                    return c;
                }
            } else {
                char x = Character.toLowerCase(ca), y = Character.toLowerCase(cb);
                if (x != y) {
                    return x - y;
                }
                i++;
                j++;
            }
        }
        return (la - i) - (lb - j);
    }

    private static String trimZeros(String s) {
        int k = 0;
        while (k < s.length() - 1 && s.charAt(k) == '0') {
            k++;
        }
        return s.substring(k);
    }
}
