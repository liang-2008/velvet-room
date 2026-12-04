package com.yg.shelf;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * E-Hentai（EhViewer 那套站点）的最小客户端：搜索、画廊信息、图片地址。
 * 只做三件事，够书架/下载/看图用；需要登录的内容用 {@link #setCookie} 带上。
 */
public class EhClient {

    public static final String BASE = "https://e-hentai.org";
    private static final String UA = "Mozilla/5.0 (Linux; Android 13; Pixel 7) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36";

    /** 与 JM 结果同构，方便复用同一套列表/详情 */
    public static class Item {
        public String gid = "";
        public String token = "";
        public String title = "";
        public String thumb = "";
        public String category = "";
        public String pages = "";
        public String posted = "";

        public String id() {
            return gid + ":" + token;
        }

        public String path() {
            return "/g/" + gid + "/" + token + "/";
        }

        public String url() {
            return BASE + path();
        }
    }

    private String cookie = "";

    public void setCookie(String c) {
        cookie = c == null ? "" : c;
    }

    private String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(25000);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Referer", BASE + "/");
        c.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
        if (cookie.length() > 0) {
            c.setRequestProperty("Cookie", cookie);
        }
        c.setInstanceFollowRedirects(true);
        int code = c.getResponseCode();
        if (code == 509 || code == 429) {
            throw new Exception("EH 限流（HTTP " + code + "），等一会儿再试");
        }
        if (code >= 400) {
            throw new Exception("HTTP " + code);
        }
        BufferedReader r = new BufferedReader(
                new InputStreamReader(c.getInputStream(), "UTF-8"));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = r.readLine()) != null) {
            sb.append(line).append('\n');
        }
        r.close();
        c.disconnect();
        return sb.toString();
    }

    // ---------------- 搜索 ----------------

    /**
     * 搜索（page 从 0 开始）。返回结果带 gid/token/封面/分类/页数。
     */
    public List<Item> search(String kw, int page, StringBuilder err) {
        List<Item> out = new ArrayList<Item>();
        try {
            String url = BASE + "/?f_search=" + URLEncoder.encode(kw == null ? "" : kw, "UTF-8")
                    + "&page=" + Math.max(0, page);
            String html = get(url);
            if (html.contains("Your IP address has been temporarily banned")) {
                err.append("EH 临时封了当前 IP，稍后再试");
                return out;
            }
            Matcher m = Pattern.compile(
                    "<a[^>]+href=\"https://e-hentai\\.org/g/(\\d+)/([0-9a-f]+)/\""
                            + "[^>]*>\\s*<img[^>]*?src=\"([^\"]+)\"", Pattern.CASE_INSENSITIVE)
                    .matcher(html);
            java.util.Set<String> seen = new java.util.HashSet<String>();
            while (m.find() && out.size() < 60) {
                Item it = new Item();
                it.gid = m.group(1);
                it.token = m.group(2);
                it.thumb = m.group(3);
                if (!seen.add(it.gid)) {
                    continue;
                }
                int to = Math.min(html.length(), m.end() + 1800);
                String win = html.substring(m.end(), to);
                Matcher t = Pattern.compile("class=\"glink\"[^>]*>\\s*<a[^>]*>([^<]{1,300})<")
                        .matcher(win);
                if (t.find()) {
                    it.title = clean(t.group(1));
                }
                if (it.title.length() == 0) {
                    Matcher alt = Pattern.compile("alt=\"([^\"]{2,300})\"").matcher(
                            html.substring(m.start(), Math.min(html.length(), m.end() + 200)));
                    if (alt.find()) {
                        it.title = clean(alt.group(1));
                    }
                }
                Matcher pg = Pattern.compile("(?i)([\\d,]+)\\s*pages?").matcher(win);
                if (pg.find()) {
                    it.pages = pg.group(1).replace(",", "");
                }
                Matcher cat = Pattern.compile("class=\"cn ([a-z ]+)\"").matcher(win);
                if (cat.find()) {
                    it.category = cat.group(1).trim();
                }
                out.add(it);
            }
            if (out.isEmpty()) {
                err.append(html.contains("No hits found") ? "EH 没有结果" : "没解析到结果");
            }
        } catch (Exception e) {
            err.append(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
        return out;
    }

    // ---------------- 画廊 ----------------

    /** 补全标题 / 页数 / 分类（详情页用） */
    public Item gallery(String gid, String token) {
        Item it = new Item();
        it.gid = gid;
        it.token = token;
        try {
            String html = get(BASE + "/g/" + gid + "/" + token + "/");
            Matcher t = Pattern.compile("<h1[^>]*id=\"gn\"[^>]*>([^<]{1,300})<").matcher(html);
            if (t.find()) {
                it.title = clean(t.group(1));
            }
            Matcher og = Pattern.compile("property=\"og:image\"[^>]*content=\"([^\"]+)\"").matcher(html);
            if (og.find()) {
                it.thumb = og.group(1);
            }
            Matcher pg = Pattern.compile("(?i)Length:</td>\\s*<td[^>]*>([\\d,]+) pages")
                    .matcher(html);
            if (pg.find()) {
                it.pages = pg.group(1).replace(",", "");
            }
            if (it.pages.length() == 0) {
                Matcher p2 = Pattern.compile("(?i)([\\d,]+)\\s*pages").matcher(html);
                if (p2.find()) {
                    it.pages = p2.group(1).replace(",", "");
                }
            }
        } catch (Exception ignored) {
        }
        return it;
    }

    /** 画廊里每一页的地址（/s/<hash>/<gid>-<n>），download 时逐页取真图 */
    public List<String> pageLinks(String gid, String token, int maxPages) {
        List<String> out = new ArrayList<String>();
        try {
            String html = get(BASE + "/g/" + gid + "/" + token + "/");
            Matcher m = Pattern.compile("href=\"(https://e-hentai\\.org/s/[^\"]+)\"")
                    .matcher(html);
            java.util.Set<String> seen = new java.util.HashSet<String>();
            while (m.find()) {
                String u = m.group(1);
                if (seen.add(u)) {
                    out.add(u);
                }
                if (maxPages > 0 && out.size() >= maxPages) {
                    break;
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    /** 从图片页取真实图片地址 */
    public String imageOf(String pageUrl) {
        try {
            String html = get(pageUrl);
            Matcher m = Pattern.compile("id=\"img\"[^>]*src=\"([^\"]+)\"").matcher(html);
            if (!m.find()) {
                m = Pattern.compile("<img[^>]+id=\"img\"[^>]+src=\"([^\"]+)\"").matcher(html);
            }
            if (m.find()) {
                return m.group(1);
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    private static String clean(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&amp;", "&").replace("&#039;", "'").replace("&quot;", "\"")
                .replace("&lt;", "<").replace("&gt;", ">").replaceAll("\\s+", " ").trim();
    }
}
