package com.yg.shelf;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从文件夹名里解析作者。纯 Java，不依赖 Android，方便单独测试。
 *
 * 规则：跳过场次（C102/CT44）、平台（Fanbox/Pixiv）、元标签（AI Generated/Chinese）、
 * 以及常见作品名（Blue Archive/Genshin…），取第一个剩下的括号组作为作者。
 */
public final class AuthorParser {

    private static final Pattern NUM_RE = Pattern.compile("^\\s*(\\d{5,})(?![0-9])");
    /** 允许括号内再套括号，用来取「社团 (画师)」 */
    private static final Pattern GROUP_RE = Pattern.compile(
            "[\\[［]([^\\[\\]［］]{1,80})[\\]］]|[\\(（]([^\\(\\)（）]{1,80})[\\)）]");
    private static final Pattern INNER_RE = Pattern.compile("[\\(（]([^\\(\\)（）]{1,60})[\\)）]");
    private static final Pattern SEP = Pattern.compile("^[\\s\\-_—·.　]+");

    /** 场次 / 展会 */
    private static final Pattern EVENT = Pattern.compile(
            "^(?i)(?:(?:c|ct|cp|cpz|cwt|ff|cg|m3|akb|w|ws)\\d{1,4}[^0-9]*|"
                    + "comic1.*|comic\\s*city.*|comic\\s*market.*|コミケ.*|コミティア.*|"
                    + "例大祭.*|reitaisai.*|winter.*|summer.*|spring.*|autumn.*|sos.*|sgc.*|"
                    + "c\\d{2,3}\\s*[^0-9].*)$");

    /** 平台 / 来源 / 元信息，不是作者 */
    private static final Pattern META = Pattern.compile(
            "^(?i)(ai\\s*generated|ai|aigenerated|fanbox|pixiv|patreon|fantia|booth|gumroad|dlsite|"
                    + "melonbooks|toranoana|dmm|fanza|nhentai|ehentai|hitomi|exhentai|kakao|"
                    + "chinese|english|japanese|korean|translated|translation|machine\\s*translation|"
                    + "digital|color|full\\s*color|colorized|colored|textless|decensored|uncensored|"
                    + "censored|mosaic|sample|preview|raw|raws|hd|4k|1440p|1080p|240p|"
                    + "original\\s*work|original|fanart|doujin|doujinshi|manga|comic|oneshot|one-shot|"
                    + "complete|incomplete|ongoing|serialized|anthology|magazine|"
                    + "watermarked|reupload|request|commission|commissions|commissioned|"
                    + "generated|unreleased|released|fixed|fix|v2|final|uncen|cen|"
                    + "various|various\\s*artists|multiple\\s*artists|artists|anthology|"
                    + "unknown|no\\s*author|anonymous|合同|アンソロジー)\\s*$");

    /** 常见作品/企划名，出现在括号里时不能当作者 */
    private static final Pattern SERIES = Pattern.compile(
            "^(?i)(blue\\s*archive|ブルーアーカイブ|bluearchive|"
                    + "genshin\\s*impact|原神|崩壊|崩坏|honkai|star\\s*rail|"
                    + "fate|fgo|fate/grand\\s*order|fate\\s*stay\\s*night|"
                    + "touhou|東方.*|东方.*|kantai\\s*collection|艦これ|舰これ|kan\\s*colle|"
                    + "idolmaster|アイドルマスター|idol\\s*master|デレマス|"
                    + "hololive|ホロライブ|nijisanji|にじさんじ|vtuber|"
                    + "umamusume|ウマ娘|"
                    + "project\\s*sekai|プロセカ|bang\\s*dream|bandori|"
                    + "love\\s*live|ラブライブ|"
                    + "girls\\s*frontline|少女前線|少女前线|arknights|アークナイツ|明日方舟|"
                    + "azur\\s*lane|アズールレーン|碧蓝航线|"
                    + "neon\\s*genesis|エヴァンゲリオン|evangelion|"
                    + "spy\\s*[x×]\\s*family|スパイファミリー|"
                    + "chainsaw\\s*man|チェンソーマン|"
                    + "frieren|葬送のフリーレン|"
                    + "bocchi|ぼっち・ざ・ろっく|"
                    + "gotoubun|五等分の花嫁|"
                    + "lycoris\\s*recoil|リコリス・リコイル|"
                    + "kaguya|かぐや様|"
                    + "sword\\s*art\\s*online|ソードアートオンライン|"
                    + "kono\\s*suba|この素晴らしい|"
                    + "oshiete|おしえて|"
                    + "the\\s*idolmaster|shadowverse|"
                    + "mahjong\\s*soul|雀魂|"
                    + "dragon\\s*ball|ドラゴンボール|"
                    + "one\\s*piece|ワンピース|"
                    + "naruto|bleach|"
                    + "re:zero|re\\s*zero|"
                    + "kantai|艦隊これくしょん|"
                    + "goddess\\s*of\\s*victory|勝利の女神|"
                    + "nikke|"
                    + "zenless|絕區零|绝区零|"
                    + "wuwa|鳴潮|鸣潮|"
                    + "grandblue|グランブルー).*$");

    private AuthorParser() {
    }

    public static boolean isNoise(String group) {
        String t = group.trim();
        if (t.length() == 0) {
            return true;
        }
        if (EVENT.matcher(t).matches()) {
            return true;
        }
        if (META.matcher(t).matches()) {
            return true;
        }
        return SERIES.matcher(t).matches();
    }

    /** 返回 {id, author} */
    public static String[] parse(String name) {
        String gid = "";
        String body = name;
        Matcher m = NUM_RE.matcher(name);
        if (m.find()) {
            gid = m.group(1);
            body = name.substring(m.end());
        }
        body = SEP.matcher(body).replaceFirst("");
        String author = "";
        Matcher g = GROUP_RE.matcher(body);
        while (g.find()) {
            String cand = (g.group(1) != null ? g.group(1) : g.group(2));
            cand = cand == null ? "" : cand.trim();
            if (cand.length() == 0 || isNoise(cand)) {
                continue;
            }
            Matcher inner = INNER_RE.matcher(cand);
            if (inner.find()) {
                String artist = inner.group(1).trim();
                if (artist.length() > 0 && !isNoise(artist)) {
                    author = artist;      // 「社团 (画师)」优先取画师
                    break;
                }
            }
            author = cand;
            break;
        }
        return new String[]{gid, author};
    }

    /** 「社团 (画师)」里的画师名，没有就返回空 */
    public static String artistOf(String name) {
        String body = name;
        Matcher m = NUM_RE.matcher(name);
        if (m.find()) {
            body = name.substring(m.end());
        }
        body = SEP.matcher(body).replaceFirst("");
        Matcher g = GROUP_RE.matcher(body);
        while (g.find()) {
            String cand = (g.group(1) != null ? g.group(1) : g.group(2));
            cand = cand == null ? "" : cand.trim();
            if (cand.length() == 0 || isNoise(cand)) {
                continue;
            }
            Matcher inner = INNER_RE.matcher(cand);
            if (inner.find()) {
                String circle = cand.substring(0, inner.start()).trim();
                if (circle.length() > 0) {
                    return inner.group(1).trim();
                }
            }
            return "";
        }
        return "";
    }

    /** 归一化：用于判断两条记录是不是同一个作者 */
    public static String normalize(String author) {
        if (author == null) {
            return "";
        }
        String s = author.trim().toLowerCase(Locale.ROOT);
        int cut = s.indexOf('(');
        int cut2 = s.indexOf('（');
        if (cut2 >= 0 && (cut < 0 || cut2 < cut)) {
            cut = cut2;
        }
        if (cut > 0) {
            s = s.substring(0, cut);
        }
        return s.replaceAll("[\\s\\-_·.、]+", "");
    }

    /** 返回 {原作/parody, 语言}；取不到给空串 */
    public static String[] parseExtra(String name) {
        String body = name;
        Matcher m = NUM_RE.matcher(name);
        if (m.find()) {
            body = name.substring(m.end());
        }
        body = SEP.matcher(body).replaceFirst("");
        String parody = "";
        String lang = "";
        boolean authorSeen = false;
        Matcher g = GROUP_RE.matcher(body);
        while (g.find()) {
            String cand = (g.group(1) != null ? g.group(1) : g.group(2));
            cand = cand == null ? "" : cand.trim();
            if (cand.length() == 0) {
                continue;
            }
            String low = cand.toLowerCase(Locale.ROOT);
            if (low.equals("chinese") || low.equals("english") || low.equals("japanese")
                    || low.equals("korean") || low.equals("translated") || low.equals("raw")) {
                if (lang.length() == 0) {
                    lang = low;
                }
                continue;
            }
            if (isNoise(cand)) {
                continue;
            }
            if (!authorSeen) {
                authorSeen = true;      // 第一个非噪音组是作者，跳过
                continue;
            }
            if (parody.length() == 0 && !cand.matches(".*(汉化|翻譯|翻译|scan|组|社).*")) {
                parody = cand;
            }
        }
        return new String[]{parody, lang};
    }

    /** 返回 {社团, 画师}；没有嵌套括号时画师为空 */
    public static String[] parseFacts(String name) {
        String body = name;
        Matcher m = NUM_RE.matcher(name);
        if (m.find()) {
            body = name.substring(m.end());
        }
        body = SEP.matcher(body).replaceFirst("");
        Matcher g = GROUP_RE.matcher(body);
        while (g.find()) {
            String cand = (g.group(1) != null ? g.group(1) : g.group(2));
            cand = cand == null ? "" : cand.trim();
            if (cand.length() == 0 || isNoise(cand)) {
                continue;
            }
            Matcher inner = INNER_RE.matcher(cand);
            if (inner.find()) {
                String circle = cand.substring(0, inner.start()).trim();
                String artist = inner.group(1).trim();
                return new String[]{circle, artist};
            }
            return new String[]{cand, ""};
        }
        return new String[]{"", ""};
    }

    /** 从一堆原始写法里挑一个展示名（出现最多的那种） */
    public static String pickLabel(List<String> variants) {
        List<String> uniq = new ArrayList<String>();
        int bestN = -1;
        String best = "";
        for (int i = 0; i < variants.size(); i++) {
            String v = variants.get(i);
            int n = 0;
            for (int j = 0; j < variants.size(); j++) {
                if (variants.get(j).equals(v)) {
                    n++;
                }
            }
            if (n > bestN) {
                bestN = n;
                best = v;
            }
        }
        return best;
    }
}
