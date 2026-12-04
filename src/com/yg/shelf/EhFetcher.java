package com.yg.shelf;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 联网更新作者标签：先用 gid 搜索拿 token，再用 gdata 批量取标签。
 * 结果写 /sdcard/天鹅绒房间/eh_tags.json，与 PC 脚本格式一致。
 */
public class EhFetcher {

    public interface Progress {
        void onProgress(int percent, String msg);

        /** 网络是否可用：blocked=true 时界面持续显示提示，恢复后自动隐藏 */
        void onBlocked(boolean blocked, String reason);

        void onDone(boolean ok, String msg);
    }

    private static final String UA = "Mozilla/5.0 (Linux; Android 13; Pixel 7) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36";
    private static final Pattern LINK = Pattern.compile(
            "https://e-hentai\\.org/g/(\\d+)/([0-9a-f]{10})/");
    private static final Pattern LEAD_BRACKET = Pattern.compile(
            "^[\\s\\-]*[\\[［(（][^\\]］)）]{0,60}[\\]］)）][\\s\\-]*");

    private final Context ctx;
    private final Store store;
    private final File outFile;
    private final File missFile = new File("/sdcard/天鹅绒房间/eh_miss.json");
    private volatile boolean cancelled;

    public EhFetcher(Context ctx) {
        this.ctx = ctx;
        this.store = Store.get(ctx);
        this.outFile = new File("/sdcard/天鹅绒房间/eh_tags.json");
    }

    public void cancel() {
        cancelled = true;
    }

    private boolean blockedNotified;

    private void setBlocked(Progress cb, String reason) {
        if (!blockedNotified) {
            blockedNotified = true;
            cb.onBlocked(true, reason);
        }
    }

    private void clearBlocked(Progress cb) {
        if (blockedNotified) {
            blockedNotified = false;
            cb.onBlocked(false, "");
        }
    }

    /** 网络不好就一直等，直到成功或用户取消 */
    private String getWithRetry(String url, Progress cb) throws Exception {
        int wait = 8;
        while (!cancelled) {
            try {
                String body = get(url);
                if (body.contains("temporarily banned")) {
                    setBlocked(cb, "站点限流中，等待恢复…");
                    Thread.sleep(60000);
                    continue;
                }
                clearBlocked(cb);
                return body;
            } catch (Exception e) {
                setBlocked(cb, "连不上 E-Hentai，等待代理…（" + e.getClass().getSimpleName() + "）");
                Thread.sleep(wait * 1000L);
                wait = Math.min(60, wait + 7);
            }
        }
        throw new Exception("已取消");
    }

    private String postWithRetry(String url, String body, Progress cb) throws Exception {
        int wait = 8;
        while (!cancelled) {
            try {
                String resp = postJson(url, body);
                clearBlocked(cb);
                return resp;
            } catch (Exception e) {
                setBlocked(cb, "连不上 E-Hentai，等待代理…（" + e.getClass().getSimpleName() + "）");
                Thread.sleep(wait * 1000L);
                wait = Math.min(60, wait + 7);
            }
        }
        throw new Exception("已取消");
    }

    public void start(final Progress cb) {
        Thread t = new Thread(new Runnable() {
            public void run() {
                boolean ok = false;
                String msg;
                try {
                    msg = runFetch(cb);
                    ok = true;
                } catch (Exception e) {
                    msg = "中断：" + e.getClass().getSimpleName();
                }
                cb.onDone(ok, msg);
            }
        });
        t.setDaemon(true);
        t.start();
    }

    private String runFetch(Progress cb) throws Exception {
        JSONObject existing = new JSONObject();
        if (outFile.isFile()) {
            try {
                existing = new JSONObject(readText(outFile));
            } catch (Exception ignored) {
            }
        }

        List<String> gids = new ArrayList<String>();
        for (Book b : store.books) {
            String id = b.id == null ? "" : b.id.trim();
            if (id.matches("\\d{5,}") && !gids.contains(id)) {
                gids.add(id);
            }
        }
        // 已经确认搜不到的，不再重复搜
        Set<String> miss = new HashSet<String>();
        if (missFile.isFile()) {
            try {
                JSONArray arr = new JSONArray(readText(missFile));
                for (int i = 0; i < arr.length(); i++) {
                    miss.add(arr.optString(i, ""));
                }
            } catch (Exception ignored) {
            }
        }
        List<String> todo = new ArrayList<String>();
        for (String g : gids) {
            if (!existing.has(g) && !miss.contains(g)) {
                todo.add(g);
            }
        }
        if (todo.isEmpty()) {
            return "全部已是最新（" + gids.size() + " 条）";
        }

        // 1) 搜 token
        Map<String, String> tokens = new HashMap<String, String>();
        for (int i = 0; i < todo.size(); i++) {
            if (cancelled) {
                throw new Exception("已取消");
            }
            String gid = todo.get(i);
            String title = titleOf(gid);
            try {
                String token = findToken(gid, title, cb);
                if (token != null) {
                    tokens.put(gid, token);
                } else {
                    miss.add(gid);   // 记录搜不到，下次不再试
                }
            } catch (InterruptedException ie) {
                throw ie;
            } catch (Exception e) {
                if (cancelled) {
                    throw new Exception("已取消");
                }
            }
            int pct = (int) ((i + 1) * 70.0 / todo.size());
            cb.onProgress(pct, "搜索 " + (i + 1) + "/" + todo.size()
                    + " · 已拿到 " + tokens.size());
            Thread.sleep(900);
        }
        try {
            JSONArray arr = new JSONArray();
            for (String g : miss) {
                arr.put(g);
            }
            writeAtomically(missFile, arr.toString());
        } catch (Exception ignored) {
        }
        if (tokens.isEmpty()) {
            return "没有可更新的条目（已搜不到的都记下了）";
        }

        // 2) 批量取标签
        List<String> ids = new ArrayList<String>(tokens.keySet());
        int done = 0;
        for (int i = 0; i < ids.size(); i += 25) {
            if (cancelled) {
                throw new Exception("已取消");
            }
            List<String> batch = ids.subList(i, Math.min(i + 25, ids.size()));
            JSONArray list = new JSONArray();
            for (String g : batch) {
                JSONArray pair = new JSONArray();
                pair.put(Long.parseLong(g));
                pair.put(tokens.get(g));
                list.put(pair);
            }
            JSONObject req = new JSONObject();
            req.put("method", "gdata");
            req.put("gidlist", list);
            req.put("namespace", 1);   // 必须带，否则标签没有 artist: 前缀
            try {
                JSONObject resp = new JSONObject(postWithRetry("https://e-hentai.org/api.php",
                        req.toString(), cb));
                JSONArray meta = resp.optJSONArray("gmetadata");
                if (meta != null) {
                    for (int k = 0; k < meta.length(); k++) {
                        JSONObject g = meta.optJSONObject(k);
                        if (g == null || g.has("error")) {
                            continue;
                        }
                        JSONArray tags = g.optJSONArray("tags");
                        if (tags == null) {
                            continue;
                        }
                        List<String> all = new ArrayList<String>();
                        JSONArray artists = new JSONArray(), groups = new JSONArray(),
                                parodies = new JSONArray(), langs = new JSONArray();
                        for (int t = 0; t < tags.length(); t++) {
                            String tag = tags.optString(t, "");
                            all.add(tag);
                            if (tag.startsWith("artist:")) {
                                artists.put(tag.substring(7));
                            } else if (tag.startsWith("group:")) {
                                groups.put(tag.substring(6));
                            } else if (tag.startsWith("parody:")) {
                                parodies.put(tag.substring(7));
                            } else if (tag.startsWith("language:")) {
                                langs.put(tag.substring(9));
                            }
                        }
                        JSONObject item = new JSONObject();
                        item.put("a", artists);
                        item.put("g", groups);
                        item.put("p", parodies);
                        item.put("l", langs);
                        item.put("all", new JSONArray(all));
                        existing.put(String.valueOf(g.optLong("gid")), item);
                    }
                }
            } catch (Exception ignored) {
            }
            done += batch.size();
            writeAtomically(outFile, existing.toString());
            int pct = 70 + (int) (done * 30.0 / ids.size());
            cb.onProgress(Math.min(99, pct), "取标签 " + done + "/" + ids.size()
                    + " · 已存 " + existing.length());
            Thread.sleep(1500);
        }
        writeAtomically(outFile, existing.toString());
        return "完成：新增 " + tokens.size() + " 条，累计 " + existing.length() + " 条";
    }

    private String titleOf(String gid) {
        for (Book b : store.books) {
            if (gid.equals(b.id)) {
                return b.title;
            }
        }
        return gid;
    }

    private static String clean(String title) {
        String t = title;
        for (int i = 0; i < 3; i++) {
            t = LEAD_BRACKET.matcher(t).replaceFirst("");
        }
        return t.trim();
    }

    private String findToken(String gid, String title, Progress cb) throws Exception {
        String term = clean(title);
        if (term.length() == 0) {
            term = title;
        }
        if (term.length() > 48) {
            term = term.substring(0, 48);
        }
        String url = "https://e-hentai.org/?f_search=" + URLEncoder.encode(term, "UTF-8");
        String html = getWithRetry(url, cb);
        Matcher m = LINK.matcher(html);
        while (m.find()) {
            if (m.group(1).equals(gid)) {
                return m.group(2);
            }
        }
        return null;
    }

    private String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
        try {
            return read(c.getInputStream());
        } finally {
            c.disconnect();
        }
    }

    private String postJson(String url, String body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(25000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Content-Type", "application/json");
        OutputStream os = c.getOutputStream();
        os.write(body.getBytes("UTF-8"));
        os.close();
        try {
            return read(c.getInputStream());
        } finally {
            c.disconnect();
        }
    }

    private static String read(InputStream in) throws Exception {
        BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = r.readLine()) != null) {
            sb.append(line).append('\n');
        }
        r.close();
        return sb.toString();
    }

    private static String readText(File f) throws Exception {
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = r.readLine()) != null) {
            sb.append(line);
        }
        r.close();
        return sb.toString();
    }

    private static void writeAtomically(File f, String content) {
        try {
            File tmp = new File(f.getPath() + ".tmp");
            FileOutputStream fos = new FileOutputStream(tmp);
            fos.write(content.getBytes("UTF-8"));
            fos.close();
            if (!tmp.renameTo(f)) {
                tmp.delete();
            }
        } catch (Exception ignored) {
        }
    }
}
