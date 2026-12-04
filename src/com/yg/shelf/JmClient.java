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

/** 禁漫（JM）搜索：只读公开页面，取标题 / 作者 / 标签 */
public class JmClient {

    private static final String UA = "Mozilla/5.0 (Linux; Android 13; Pixel 7) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36";

    /** 镜像清单：`jmcomic-zzz.one` 是用户当前登录用的那个，排最前 */
    public static final String[] DOMAINS = {
            "https://jmcomic-zzz.one",
            "https://comic18j-fufi.com",
            "https://comic18j-kiki.com",
            "https://18comic.vip"
    };

    /** App 里设置的固定站点（优先于镜像探测） */
    private static volatile String defaultBase = "";

    public static void setDefaultBase(String b) {
        defaultBase = b == null ? "" : b.trim();
    }

    public static String defaultBase() {
        return defaultBase;
    }

    /** 用户可能在设置里自己改过域名 */
    private String preferred = "";

    public void setPreferredBase(String b) {
        preferred = b == null ? "" : b.trim();
    }

    private static final Pattern CARD = Pattern.compile(
            "<a href=\"/album/(\\d+)/?[^\"]*\"[\\s\\S]{0,600}?data-original=\"([^\"]+)\""
                    + "[\\s\\S]{0,2000}?class=\"video-title[^\"]*\"[^>]*>([^<]*)</span>"
                    + "[\\s\\S]{0,900}?<a href=\"/search/photos\\?search_query=[^\"]*\"[^>]*>([^<]*)</a>");

    private static final Pattern ANY_ALBUM = Pattern.compile("href=\"/album/(\\d+)/?[^\"]*\"");
    private static final Pattern VIDEO_TITLE =
            Pattern.compile("class=\"video-title[^\"]*\"[^>]*>([^<]*)</span>");

    private static final Pattern TAG = Pattern.compile(
            "<a class=\"tag\"[^>]*>([^<]*)</a>");

    public static class Item {
        /** 来源：jm / eh */
        public String src = "jm";
        public String token = "";
        public String id = "";
        public String title = "";
        public String author = "";
        public String tags = "";
        public String cover = "";
        public String likes = "";
    }

    private String domain;
    /** 同一实例内的结果缓存：下载时「先算总数、再逐页下」不会把章节页请求两遍 */
    private final java.util.Map<String, List<String>> chCache =
            new java.util.HashMap<String, List<String>>();
    private final java.util.Map<String, List<String>> imgCache =
            new java.util.HashMap<String, List<String>>();

    private String cookie = "";

    public void setCookie(String c) {
        cookie = c == null ? "" : c;
    }

    public String cookiePublic() {
        return cookie;
    }

    /** 抓一个页面的原文；失败抛异常（收藏同步要区分「登录失效」和「路径不对」） */
    public String get(String url) {
        return get(url, new int[]{0}, new long[]{0});
    }

    /** 带状态码 / 字节数的抓取，收藏同步和诊断用 */
    private String get(String url, int[] status, long[] bytes) {
        if (domain == null && !ensureDomain()) {
            throw new RuntimeException("no domain");
        }
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(12000);
            c.setReadTimeout(20000);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Referer", domain + "/");
            if (cookie.length() > 0) {
                c.setRequestProperty("Cookie", cookie);
            }
            c.setInstanceFollowRedirects(true);
            int code = c.getResponseCode();
            if (status != null && status.length > 0) {
                status[0] = code;
            }
            String loc = c.getHeaderField("Location");
            java.io.InputStream is = code >= 400 ? c.getErrorStream() : c.getInputStream();
            if (is == null) {
                throw new RuntimeException("HTTP " + code + (loc == null ? "" : " -> " + loc));
            }
            BufferedReader r = new BufferedReader(new InputStreamReader(is, "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) {
                sb.append(line).append('\n');
            }
            r.close();
            if (bytes != null && bytes.length > 0) {
                bytes[0] = sb.length();
            }
            return sb.toString();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException(e.getClass().getSimpleName(), e);
        } finally {
            if (c != null) {
                c.disconnect();
            }
        }
    }

    private boolean ensureDomain() {
        if (domain != null) {
            return true;
        }
        java.util.List<String> tryList = new ArrayList<String>();
        String p = preferred.length() > 0 ? preferred : defaultBase;
        if (p.startsWith("http")) {
            tryList.add(p.replaceAll("/+$", ""));
        }
        for (String d : DOMAINS) {
            if (!tryList.contains(d)) {
                tryList.add(d);
            }
        }
        for (String d : tryList) {
            try {
                domain = d;
                String html = get(d + "/");
                if (html.contains("video-title") || html.contains("/album/")) {
                    return true;
                }
            } catch (Exception ignored) {
            }
            domain = null;
        }
        return false;
    }

    /** 搜索，返回结果列表；失败返回空表并把错误写进 err */
    public List<Item> search(String keyword, StringBuilder err) {
        return search(keyword, 0, 1, err);
    }

    /** @param mainTag 0站内 1作品 2作者 3标签 4角色 */
    public List<Item> search(String keyword, int mainTag, int page, StringBuilder err) {
        List<Item> out = new ArrayList<Item>();
        if (!ensureDomain()) {
            err.append("所有 JM 镜像都连不上（可能需要梯子）");
            return out;
        }
        try {
            String html = get(domain + "/search/photos?search_query="
                    + URLEncoder.encode(keyword, "UTF-8")
                    + "&main_tag=" + mainTag + "&page=" + Math.max(1, page));
            // 先用不挑模板的通用解析（收藏页/搜索页同一套）
            out.addAll(parseAlbums(html, 40));
            if (!out.isEmpty()) {
                int cv = 0;
                for (Item x : out) {
                    if (x.cover.length() > 0) {
                        cv++;
                    }
                }
                Dbg.log("jm search generic n=" + out.size() + " covers=" + cv
                        + " htmlLen=" + html.length());
                if (cv == 0) {
                    // 缩略图全空：把第一张卡片附近的原文记一笔，下次直接照着改选择器
                    int k = html.indexOf("/album/");
                    if (k > 0) {
                        Dbg.log("jm sample: " + html.substring(k,
                                Math.min(html.length(), k + 700)).replace("\n", " "));
                    }
                }
                return out;
            }
            Matcher m = CARD.matcher(html);
            while (m.find() && out.size() < 40) {
                Item it = new Item();
                it.id = m.group(1);
                it.cover = m.group(2);
                it.title = unescape(m.group(3)).trim();
                it.author = unescape(m.group(4)).trim();
                int start = m.end();
                int end = Math.min(html.length(), start + 1500);
                Matcher t = TAG.matcher(html.substring(start, end));
                StringBuilder tags = new StringBuilder();
                while (t.find() && tags.length() < 60) {
                    if (tags.length() > 0) {
                        tags.append("/");
                    }
                    tags.append(t.group(1).trim());
                }
                it.tags = tags.toString();
                Matcher lk = Pattern.compile("albim_likes_" + it.id + "[^>]*>(\\d+)<")
                        .matcher(html.substring(Math.max(0, m.start() - 400),
                                Math.min(html.length(), m.end() + 1200)));
                if (lk.find()) {
                    it.likes = lk.group(1);
                }
                out.add(it);
            }
            if (out.isEmpty()) {
                err.append("没有搜到结果");
            }
        } catch (Exception e) {
            err.append("请求失败：" + e.getClass().getSimpleName());
        }
        return out;
    }

    /** 按作品 ID 查详情（数字搜索用） */
    public Item albumById(String id, StringBuilder err) {
        Item it = new Item();
        it.id = id;
        if (!ensureDomain()) {
            err.append("所有 JM 镜像都连不上");
            return it;
        }
        try {
            String html = get(domain + "/album/" + id + "/");
            Matcher t = Pattern.compile("<h1[^>]*>([\\s\\S]{0,300}?)</h1>").matcher(html);
            if (t.find()) {
                it.title = unescape(t.group(1).replaceAll("<[^>]+>", "")).trim();
            }
            if (it.title.length() == 0) {
                Matcher og = Pattern.compile("property=\"og:title\" content=\"([^\"]+)\"").matcher(html);
                if (og.find()) {
                    it.title = unescape(og.group(1)).trim();
                }
            }
            if (it.title.length() == 0) {
                Matcher tt = Pattern.compile("<title>([^<]{1,200})</title>").matcher(html);
                if (tt.find()) {
                    it.title = unescape(tt.group(1)).trim();
                }
            }
            Matcher a = Pattern.compile("search_query=([^\"&]{1,60})&main_tag=2").matcher(html);
            if (a.find()) {
                it.author = unescape(a.group(1)).trim();
            }
            Matcher lk = Pattern.compile("albim_likes_" + id + "[^>]*>(\\d+)<").matcher(html);
            if (lk.find()) {
                it.likes = lk.group(1);
            }
        } catch (Exception e) {
            err.append("查不到这个 ID：" + e.getClass().getSimpleName());
        }
        return it;
    }

    /** 专辑页里的作者与标签（补全旧下载的元数据用） */
    public Item albumMeta(String id) {
        Item it = new Item();
        it.id = id;
        try {
            String html = get(baseUrl() + "/album/" + id + "/");
            Matcher t = Pattern.compile("<h1[^>]*>([\\s\\S]{0,300}?)</h1>").matcher(html);
            if (t.find()) {
                it.title = unescape(t.group(1).replaceAll("<[^>]+>", "")).trim();
            }
            Matcher a = Pattern.compile("search_query=([^\"&]{1,60})&(?:amp;)?main_tag=2")
                    .matcher(html);
            if (a.find()) {
                it.author = unescape(java.net.URLDecoder.decode(a.group(1), "UTF-8")).trim();
            }
            StringBuilder tags = new StringBuilder();
            Matcher tg = TAG.matcher(html);
            while (tg.find() && tags.length() < 120) {
                String g = tg.group(1).trim();
                if (g.length() == 0) {
                    continue;
                }
                if (tags.indexOf(g) >= 0) {
                    continue;
                }
                if (tags.length() > 0) {
                    tags.append('/');
                }
                tags.append(g);
            }
            it.tags = tags.toString();
        } catch (Exception ignored) {
        }
        return it;
    }

    /** 专辑下的章节（photo）ID 列表 */
    public List<String> chapters(String albumId) {
        List<String> hit = chCache.get(albumId);
        if (hit != null) {
            return new ArrayList<String>(hit);
        }
        List<String> out = new ArrayList<String>();
        try {
            if (domain == null && !ensureDomain()) {
                return out;
            }
            String html = get(domain + "/album/" + albumId + "/");
            Matcher m = Pattern.compile("/photo/(\\d+)").matcher(html);
            while (m.find()) {
                if (!out.contains(m.group(1))) {
                    out.add(m.group(1));
                }
            }
            chCache.put(albumId, new ArrayList<String>(out));
        } catch (Exception ignored) {
        }
        return out;
    }

    /** 章节里的图片地址 */
    public List<String> images(String photoId) {
        List<String> hit = imgCache.get(photoId);
        if (hit != null) {
            return new ArrayList<String>(hit);
        }
        List<String> out = new ArrayList<String>();
        try {
            if (domain == null && !ensureDomain()) {
                return out;
            }
            String html = get(domain + "/photo/" + photoId + "/");
            Matcher m = Pattern.compile("data-original=\"([^\"]+)\"")
                    .matcher(html);
            while (m.find()) {
                String u = m.group(1);
                if (u != null && u.contains("/media/photos/") && !out.contains(u)) {
                    out.add(u);
                }
            }
            java.util.Collections.sort(out);   // 00001, 00002 … 保证页序
            if (!out.isEmpty()) {
                imgCache.put(photoId, new ArrayList<String>(out));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    /** 解析页面里所有专辑卡片：不强依赖某个 CSS class，收藏页/搜索页都能吃 */
    public List<Item> parseAlbums(String html, int limit) {
        List<Item> out = new ArrayList<Item>();
        if (html == null) {
            return out;
        }
        Matcher m = ANY_ALBUM.matcher(html);
        java.util.Set<String> seen = new java.util.HashSet<String>();
        while (m.find() && out.size() < limit) {
            String id = m.group(1);
            if (!seen.add(id)) {
                continue;
            }
            Item it = new Item();
            it.id = id;
            int to = Math.min(html.length(), m.start() + 2200);
            int next = html.indexOf("/album/", m.end());
            if (next > 0 && next < to) {
                to = next;
            }
            fillItem(it, html.substring(m.start(), to));
            if (it.title.length() == 0 || it.cover.length() == 0) {
                // 少数模版把图放在链接前面，回退一小段补齐
                int from = Math.max(0, m.start() - 800);
                fillItem(it, html.substring(from, m.start()));
            }
            if (it.title.length() == 0 && it.cover.length() == 0) {
                continue;
            }
            out.add(it);
        }
        return out;
    }

    /** 只补空字段：标题 / 封面 / 作者 / ♥ */
    private void fillItem(Item it, String win) {
        if (it.title.length() == 0) {
            Matcher t = VIDEO_TITLE.matcher(win);
            if (t.find()) {
                it.title = unescape(t.group(1)).trim();
            }
        }
        if (it.title.length() == 0) {
            Matcher at = Pattern.compile("(?:title|alt)=\"([^\"]{2,200})\"").matcher(win);
            if (at.find()) {
                it.title = unescape(at.group(1)).trim();
            }
        }
        if (it.cover.length() == 0) {
            Matcher cv = Pattern.compile("(?:data-original|data-src|src)=\"([^\"]+)\"")
                    .matcher(win);
            while (cv.find()) {
                String u = cv.group(1);
                if (u.contains("/media/") && !u.endsWith(".gif")) {
                    it.cover = u.startsWith("http") ? u : (referer() + u.replaceFirst("^/", ""));
                    break;
                }
            }
        }
        if (it.author.length() == 0) {
            Matcher au = Pattern.compile("search_query=([^\"&]{1,60})&(?:amp;)?main_tag=2")
                    .matcher(win);
            if (au.find()) {
                it.author = decode(unescape(au.group(1))).trim();
            }
        }
        if (it.tags.length() == 0) {
            Matcher tg = TAG.matcher(win);
            StringBuilder sb = new StringBuilder();
            int cnt = 0;
            while (tg.find() && cnt < 6) {
                String t1 = unescape(tg.group(1)).trim();
                if (t1.length() == 0 || sb.indexOf(t1) >= 0) {
                    continue;
                }
                if (sb.length() > 0) {
                    sb.append('/');
                }
                sb.append(t1);
                cnt++;
            }
            it.tags = sb.toString();
        }
        if (it.likes.length() == 0) {
            Matcher lk = Pattern.compile("albim_likes_" + it.id + "[^>]*>(\\d+)</").matcher(win);
            if (lk.find()) {
                it.likes = lk.group(1);
            }
        }
    }

    private static String decode(String s) {
        try {
            return java.net.URLDecoder.decode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    /** 从页面/网址里抽 JM 用户名（收藏页是用户级路径：/user/<名字>/favorite/albums） */
    private static final Pattern USER_RE = Pattern.compile("/user/([A-Za-z0-9_\\-]{2,40})/?");

    public static String userFromUrl(String url) {
        if (url == null) {
            return "";
        }
        Matcher m = USER_RE.matcher(url);
        return m.find() ? m.group(1) : "";
    }

    /** 候选收藏页路径：记住的那条 → 用户名派生 → 首页导航里的收藏链接 → 常见路径 */
    public List<String> candidateFavPaths(String remember) {
        List<String> all = new ArrayList<String>();
        java.util.Set<String> users = new java.util.LinkedHashSet<String>();
        String rem = "";
        if (remember != null && remember.trim().length() > 0) {
            rem = remember.trim();
            if (rem.startsWith("http")) {
                int k = rem.indexOf('/', rem.indexOf("//") + 2);
                rem = k > 0 ? rem.substring(k) : "/";
            }
            if (rem.startsWith("/")) {
                all.add(rem);
                String u = userFromUrl(rem);
                if (u.length() > 0) {
                    users.add(u);
                }
            }
        }
        // 登录后的首页 / 用户中心：既有「收藏」链接，也能抓出用户名
        for (String probe : new String[]{"/", "/user/", "/my/"}) {
            try {
                String html = get(domain + probe);
                Matcher m = Pattern.compile(
                        "<a[^>]*href=\"([^\"#]{2,90})\"[^>]*>([\\s\\S]{0,200}?)</a>")
                        .matcher(html);
                while (m.find()) {
                    String inner = m.group(2).replaceAll("<[^>]+>", " ").trim();
                    String href = m.group(1);
                    if (!href.startsWith("/") || href.startsWith("//")) {
                        continue;
                    }
                    String u = userFromUrl(href);
                    if (u.length() > 0 && users.size() < 6) {
                        users.add(u);
                    }
                    boolean hit = inner.contains("收藏") || inner.contains("書籤")
                            || inner.contains("书签") || inner.contains("Favorite")
                            || inner.contains("favorite")
                            || href.contains("favorite") || href.contains("collect")
                            || href.contains("bookmark");
                    if (hit && !all.contains(href)) {
                        all.add(href);
                    }
                }
                Matcher um = USER_RE.matcher(html);
                while (um.find() && users.size() < 6) {
                    users.add(um.group(1));
                }
            } catch (Exception ignored) {
            }
        }
        for (String u : users) {
            for (String tail : new String[]{"/favorite/albums", "/favorite/albums/",
                    "/favorite", "/favorite/"}) {
                String p = "/user/" + u + tail;
                if (!all.contains(p)) {
                    all.add(p);
                }
            }
        }
        String[] common = {"/favorite/albums", "/favorite/albums/", "/favorite", "/favorite/",
                "/favorite/folder", "/favorite/folder/", "/my/favorite", "/my/favorite/",
                "/my/favorites", "/user/favorite", "/favorites", "/collect", "/bookmark",
                "/my/bookmark", "/user/"};
        for (String c : common) {
            if (!all.contains(c)) {
                all.add(c);
            }
        }
        Dbg.log("jm fav candidates users=" + users + " total=" + all.size());
        return all;
    }

    /** 收藏同步结果：带「用了哪条路径 / 试了哪些 / 每页多少」用于排障 */
    public static class FavResult {
        public final List<Item> items = new ArrayList<Item>();
        public String usedPath = "";
        public int pages = 0;
        public final List<String> tried = new ArrayList<String>();
        public String note = "";
    }

    /**
     * 登录后同步收藏。rememberPath 为用户记住的「我的收藏」路径（可空）。
     * 返回结果里 tried 会记下每条路径的真实结局，方便直接看出是「登录失效」还是「路径不对」。
     */
    public FavResult syncFavorites(String rememberPath, int maxPages) {
        FavResult res = new FavResult();
        if (!ensureDomain()) {
            res.note = "所有镜像都连不上";
            return res;
        }
        List<String> cands = candidateFavPaths(rememberPath);
        Dbg.log("jm fav candidates=" + cands);
        for (String path : cands) {
            java.util.Set<String> seen = new java.util.HashSet<String>();
            List<Item> acc = new ArrayList<Item>();
            int used = 0;
            String firstErr = "";
            try {
                for (int page = 1; page <= Math.max(1, maxPages); page++) {
                    String url = domain + path
                            + (page == 1 ? "" : (path.contains("?") ? "&" : "?") + "page=" + page);
                    int[] st = new int[]{0};
                    long[] len = new long[]{0};
                    String html;
                    try {
                        html = get(url, st, len);
                    } catch (Exception e) {
                        firstErr = e.getMessage();
                        break;
                    }
                    List<Item> found = parseAlbums(html, 400);
                    int added = 0;
                    for (Item it : found) {
                        if (seen.add(it.id)) {
                            acc.add(it);
                            added++;
                        }
                    }
                    if (added > 0) {
                        used = page;
                    }
                    if (added == 0) {
                        if (page == 1) {
                            String tag = st[0] + "/" + len[0] + "B";
                            if (html.contains("login") || html.contains("登入")
                                    || html.contains("登录")) {
                                tag += "(像登录页)";
                            }
                            firstErr = tag;
                        }
                        break;
                    }
                    if (acc.size() >= 300) {
                        break;
                    }
                }
            } catch (Exception e) {
                firstErr = e.getClass().getSimpleName();
            }
            res.tried.add(path + " → " + (acc.isEmpty()
                    ? ("空 " + (firstErr.length() > 0 ? firstErr : ""))
                    : (acc.size() + " 条/" + used + " 页")));
            if (!acc.isEmpty()) {
                res.items.addAll(acc);
                res.usedPath = path;
                res.pages = used;
                return res;
            }
        }
        res.note = "没找到收藏页";
        return res;
    }

    public String baseUrl() {
        ensureDomain();
        return domain == null ? DOMAINS[0] : domain;
    }

    public String referer() {
        return (domain == null ? DOMAINS[0] : domain) + "/";
    }

    private static String unescape(String s) {
        return s.replace("&amp;", "&").replace("&#039;", "'").replace("&quot;", "\"")
                .replace("&lt;", "<").replace("&gt;", ">");
    }
}
