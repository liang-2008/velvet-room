package com.yg.shelf;

import android.content.Context;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/** 把 E-Hentai 的英文标签翻成中文显示（原始值仍用于匹配） */
public final class Tr {

    private static final Map<String, String> NS = new HashMap<String, String>();
    private static final Map<String, String> VAL = new HashMap<String, String>();

    static {
        NS.put("artist", "画师");
        NS.put("group", "社团");
        NS.put("parody", "原作");
        NS.put("character", "角色");
        NS.put("female", "女性");
        NS.put("male", "男性");
        NS.put("mixed", "混合");
        NS.put("other", "其他");
        NS.put("language", "语言");
        NS.put("location", "地点");
        NS.put("reclass", "重分");
        NS.put("temp", "临时");

        VAL.put("original", "原创");
        VAL.put("blue archive", "蔚蓝档案");
        VAL.put("the idolmaster", "偶像大师");
        VAL.put("idolmaster", "偶像大师");
        VAL.put("touhou project", "东方Project");
        VAL.put("fate grand order", "FGO");
        VAL.put("fate/stay night", "Fate/stay night");
        VAL.put("princess connect", "公主连结");
        VAL.put("genshin impact", "原神");
        VAL.put("pokemon", "宝可梦");
        VAL.put("nijisanji", "彩虹社");
        VAL.put("kantai collection", "舰Colle");
        VAL.put("bocchi the rock", "孤独摇滚");
        VAL.put("azur lane", "碧蓝航线");
        VAL.put("umamusume", "赛马娘");
        VAL.put("hololive", "Hololive");
        VAL.put("blue lock", "蓝色监狱");
        VAL.put("chainsaw man", "电锯人");
        VAL.put("spy x family", "间谍过家家");
        VAL.put("sousou no frieren", "葬送的芙莉莲");
        VAL.put("kimi no na wa.", "你的名字");
        VAL.put("lycoris recoil", "莉可丽丝");
        VAL.put("kaguya-sama wa kokurasetai", "辉夜大小姐");
        VAL.put("re:zero", "Re:从零开始");

        VAL.put("chinese", "中文");
        VAL.put("translated", "翻译");
        VAL.put("english", "英文");
        VAL.put("japanese", "日文");
        VAL.put("korean", "韩文");
        VAL.put("speechless", "无字");
        VAL.put("text cleaned", "擦字");

        VAL.put("sole male", "单男");
        VAL.put("sole female", "单女");
        VAL.put("sole dickgirl", "单扶她");
        VAL.put("females only", "仅女性");
        VAL.put("males only", "仅男性");
        VAL.put("big breasts", "巨乳");
        VAL.put("small breasts", "贫乳");
        VAL.put("nakadashi", "内射");
        VAL.put("full color", "全彩");
        VAL.put("stockings", "丝袜");
        VAL.put("multi-work series", "多部系列");
        VAL.put("group", "群交");
        VAL.put("schoolgirl uniform", "校服");
        VAL.put("blowjob", "口交");
        VAL.put("halo", "光环");
        VAL.put("yaoi", "耽美");
        VAL.put("yuri", "百合");
        VAL.put("lolicon", "萝莉");
        VAL.put("shotacon", "正太");
        VAL.put("netorare", "NTR");
        VAL.put("cheating", "出轨");
        VAL.put("sole", "单篇");
        VAL.put("ffm threesome", "双女一男");
        VAL.put("mmf threesome", "双男一女");
        VAL.put("glasses", "眼镜");
        VAL.put("kemonomimi", "兽耳");
        VAL.put("catgirl", "猫娘");
        VAL.put("impregnation", "受孕");
        VAL.put("anal", "肛交");
        VAL.put("paizuri", "乳交");
        VAL.put("femdom", "女性主导");
        VAL.put("males only", "仅男性");
        VAL.put("mosaic censorship", "马赛克");
        VAL.put("uncensored", "无修正");
        VAL.put("defloration", "破处");
        VAL.put("mind control", "精神控制");
        VAL.put("dilf", "大叔");
    }

    private static final Map<String, Map<String, String>> LOADED =
            new HashMap<String, Map<String, String>>();
    private static boolean loaded;

    private Tr() {
    }

    /** 载入内置的完整中文标签表（EhTagTranslation，约 4.5 万条） */
    public static synchronized void load(Context ctx) {
        if (loaded) {
            return;
        }
        loaded = true;
        try {
            InputStream in = ctx.getAssets().open("tags_zh.json");
            BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) {
                sb.append(line);
            }
            r.close();
            JSONObject root = new JSONObject(sb.toString());
            JSONObject tags = root.optJSONObject("tags");
            if (tags == null) {
                return;
            }
            Iterator<String> nsIt = tags.keys();
            while (nsIt.hasNext()) {
                String ns = nsIt.next();
                JSONObject m = tags.optJSONObject(ns);
                if (m == null) {
                    continue;
                }
                Map<String, String> map = new HashMap<String, String>();
                Iterator<String> it = m.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    String v = m.optString(k, "");
                    if (k.length() > 0 && v.length() > 0) {
                        map.put(k, v);
                    }
                }
                LOADED.put(ns, map);
            }
        } catch (Exception ignored) {
        }
    }

    public static String value(String v) {
        if (v == null) {
            return "";
        }
        String key = v.trim().toLowerCase();
        String t = VAL.get(key);
        if (t != null) {
            return t;
        }
        for (Map<String, String> m : LOADED.values()) {
            String hit = m.get(key);
            if (hit != null) {
                return hit;
            }
        }
        return v;
    }

    /** 作者名/社团名的官方译名（多为日文原名） */
    public static String artist(String name) {
        if (name == null) {
            return "";
        }
        return valueIn("artist", name);
    }

    private static String valueIn(String ns, String v) {
        String key = v.trim().toLowerCase();
        Map<String, String> m = LOADED.get(ns);
        if (m != null) {
            String hit = m.get(key);
            if (hit != null) {
                return hit;
            }
        }
        return value(v);
    }

    /** "artist:karory" -> "画师:karory" */
    public static String tag(String key) {
        if (key == null) {
            return "";
        }
        int p = key.indexOf(':');
        if (p <= 0) {
            return value(key);
        }
        String ns = key.substring(0, p);
        String v = key.substring(p + 1);
        String zn = NS.get(ns.toLowerCase());
        String zv = valueIn(ns.toLowerCase(), v);
        return (zn != null ? zn : ns) + ":" + zv;
    }
}
