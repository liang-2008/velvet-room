package com.yg.shelf;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * JM 详情（原生化替代原来的 AlertDialog）：封面 + 标题 + 作者 + ♥ + 标签 chips +
 * 操作条（下载 / 预览 / 收藏 / 作者 / 标签）+ 章节列表（点章节预览该章）。
 */
public class JmDetailSheet {

    private final MainActivity act;
    private final JmClient.Item it;
    private Dialog dlg;
    private LinearLayout chapterBox;
    private TextView chapterTip;
    private TextView favBtn;
    private final List<String> pids = new ArrayList<String>();

    private static final ExecutorService POOL = Executors.newFixedThreadPool(2);

    public JmDetailSheet(MainActivity act, JmClient.Item it) {
        this.act = act;
        this.it = it;
    }

    public void show() {
        dlg = new Dialog(act);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);

        // ---- 顶栏 ----
        LinearLayout bar = new LinearLayout(act);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(Ui.dp(act, 12), Ui.dp(act, 10), Ui.dp(act, 12), Ui.dp(act, 8));
        bar.setBackgroundColor(Ui.BG);
        TextView back = new TextView(act);
        back.setText("‹");
        back.setTextColor(Ui.TEXT);
        back.setTextSize(24);
        back.setPadding(Ui.dp(act, 6), 0, Ui.dp(act, 12), 0);
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dlg.dismiss();
            }
        });
        bar.addView(back);
        TextView hd = new TextView(act);
        hd.setText("JM 详情");
        hd.setTextColor(Ui.TEXT);
        hd.setTextSize(16);
        bar.addView(hd, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        favBtn = pill(Store.get(act).isJmFav(it.id) ? "★ 已收藏" : "☆ 收藏", false);
        favBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                act.xToggleFav(it);
                favBtn.setText(Store.get(act).isJmFav(it.id) ? "★ 已收藏" : "☆ 收藏");
            }
        });
        bar.addView(favBtn);
        root.addView(bar);

        ScrollView sc = new ScrollView(act);
        LinearLayout body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(Ui.dp(act, 12), 0, Ui.dp(act, 12), Ui.dp(act, 28));
        sc.addView(body);
        root.addView(sc, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // ---- 头部：封面 + 信息 ----
        LinearLayout head = new LinearLayout(act);
        head.setOrientation(LinearLayout.HORIZONTAL);
        ImageView cover = new ImageView(act);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setBackgroundColor(Ui.CARD2);
        int cw = Ui.dp(act, 108);
        head.addView(cover, new LinearLayout.LayoutParams(cw, cw * 3 / 2));

        LinearLayout meta = new LinearLayout(act);
        meta.setOrientation(LinearLayout.VERTICAL);
        meta.setPadding(Ui.dp(act, 12), 0, 0, 0);
        TextView title = new TextView(act);
        title.setText(it.title.length() > 0 ? it.title : ("JM " + it.id));
        title.setTextColor(Ui.TEXT);
        title.setTextSize(15);
        title.setMaxLines(3);
        title.setEllipsize(TextUtils.TruncateAt.END);
        meta.addView(title);

        TextView author = new TextView(act);
        boolean ehItem = "eh".equals(it.src);
        author.setText(ehItem ? "来源：E-Hentai ▶"
                : ("作者：" + (it.author.length() > 0 ? it.author : "未知") + "  ▶"));
        author.setTextColor(Ui.ACCENT);
        author.setTextSize(12);
        author.setPadding(0, Ui.dp(act, 6), 0, 0);
        final boolean ehItem2 = "eh".equals(it.src);
        author.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (ehItem2) {
                    dlg.dismiss();
                    act.xWebView(it);
                    return;
                }
                if (it.author.length() > 0) {
                    dlg.dismiss();
                    act.xSearch(it.author, 2);
                }
            }
        });
        meta.addView(author);

        TextView likes = new TextView(act);
        likes.setText("♥ " + (it.likes.length() > 0 ? it.likes : "-") + "   ·   ID " + it.id);
        likes.setTextColor(Ui.TEXT2);
        likes.setTextSize(12);
        likes.setPadding(0, Ui.dp(act, 4), 0, 0);
        meta.addView(likes);
        head.addView(meta, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        body.addView(head);

        if (it.cover.length() > 0) {
            Ui.loadNet(act, it.cover, cover);
        }

        // ---- 标签 ----
        if (it.tags.length() > 0) {
            HorizontalScrollView hs = new HorizontalScrollView(act);
            hs.setHorizontalScrollBarEnabled(false);
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, Ui.dp(act, 10), 0, 0);
            String[] tags = it.tags.split("/");
            for (int i = 0; i < tags.length && i < 10; i++) {
                final String tg = tags[i].trim();
                if (tg.length() == 0) {
                    continue;
                }
                TextView chip = Ui.chip(act, tg, false);
                chip.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        dlg.dismiss();
                        act.xSearch(tg, 3);
                    }
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.rightMargin = Ui.dp(act, 6);
                row.addView(chip, lp);
            }
            hs.addView(row);
            body.addView(hs);
        }

        // ---- 操作条 ----
        LinearLayout actions = new LinearLayout(act);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, Ui.dp(act, 14), 0, 0);
        final boolean isEh = "eh".equals(it.src);
        final boolean has = isEh ? act.xDownloadedEh(it) : act.xDownloaded(it);
        TextView dl = pill(has ? "阅读" : "下载整本", true);
        dl.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dlg.dismiss();
                if (has) {
                    if (isEh) {
                        act.xReadEh(it);
                    } else {
                        act.xRead(it);
                    }
                } else {
                    act.xDownload(it);
                }
            }
        });
        TextView redl = pill(isEh ? "网页看图" : (has ? "重新下载" : "看章节"), false);
        redl.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dlg.dismiss();
                if (isEh) {
                    act.xWebView(it);
                } else if (has) {
                    act.xDownload(it);
                } else {
                    act.xPreview(it, null);
                }
            }
        });
        TextView pv = pill("原生预览", false);
        pv.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dlg.dismiss();
                act.xPreview(it, null);
            }
        });
        TextView webBtn = pill("eh".equals(it.src) ? "网页看图" : "JM 看图", false);
        webBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if ("eh".equals(it.src)) {
                    act.xWebView(it);
                    return;
                }
                String base = Store.get(act).jmBase();
                if (base.length() == 0) {
                    base = JmClient.defaultBase();
                }
                if (base.length() == 0) {
                    base = JmClient.DOMAINS[0];
                }
                List<String> use = new ArrayList<String>();
                if (pids.isEmpty()) {
                    use.add(it.id);
                } else {
                    use.addAll(pids);
                }
                JmWeb.openPhoto(act, base.replaceAll("/+$", ""), it.id, use, 0);
            }
        });
        TextView dg = pill("诊断", false);
        if ("eh".equals(it.src)) {
            dg.setVisibility(View.GONE);
        }
        dg.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                JmDiag.show(act, it.id, it.title);
            }
        });
        add(actions, dl, 0);
        add(actions, redl, 6);
        add(actions, webBtn, 6);
        add(actions, pv, 6);
        add(actions, dg, 6);
        body.addView(actions);

        // ---- 章节 ----
        LinearLayout secRow = new LinearLayout(act);
        secRow.setOrientation(LinearLayout.HORIZONTAL);
        secRow.setGravity(Gravity.CENTER_VERTICAL);
        secRow.setPadding(0, Ui.dp(act, 18), 0, Ui.dp(act, 6));
        TextView sec = new TextView(act);
        sec.setText("章节");
        sec.setTextColor(Ui.TEXT);
        sec.setTextSize(14);
        secRow.addView(sec, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        chapterTip = new TextView(act);
        chapterTip.setText("读取中…");
        chapterTip.setTextColor(Ui.TEXT3);
        chapterTip.setTextSize(11);
        secRow.addView(chapterTip);
        body.addView(secRow);

        chapterBox = new LinearLayout(act);
        chapterBox.setOrientation(LinearLayout.VERTICAL);
        body.addView(chapterBox);

        dlg.setContentView(root);
        dlg.show();
        Window w = dlg.getWindow();
        if (w != null) {
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
        if (isEh) {
            chapterTip.setText(it.likes.length() > 0 ? ("共 " + it.likes + " 页") : "E-Hentai");
            TextView one = pill("网页看图（站点画廊页）", false);
            one.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    dlg.dismiss();
                    act.xWebView(it);
                }
            });
            chapterBox.addView(one);
        } else {
            loadChapters();
        }
    }

    private void add(LinearLayout row, View v, int leftDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = Ui.dp(act, leftDp > 0 ? leftDp : 0);
        lp.leftMargin = 0;
        row.addView(v, lp);
    }

    private void loadChapters() {
        POOL.execute(new Runnable() {
            public void run() {
                final List<String> pids = new ArrayList<String>();
                String err = "";
                try {
                    JmClient c = new JmClient();
                    c.setCookie(Store.get(act).jmCookie());
                    pids.addAll(c.chapters(it.id));
                } catch (Exception e) {
                    err = e.getClass().getSimpleName();
                }
                final String e2 = err;
                act.runOnUiThread(new Runnable() {
                    public void run() {
                        if (chapterBox == null) {
                            return;
                        }
                        chapterBox.removeAllViews();
                        if (pids.isEmpty()) {
                            chapterTip.setText("没读到章节" + (e2.length() > 0 ? "（" + e2 + "）" : ""));
                            TextView one = pill("直接预览", false);
                            one.setOnClickListener(new View.OnClickListener() {
                                public void onClick(View v) {
                                    dlg.dismiss();
                                    act.xPreview(it, it.id);
                                }
                            });
                            chapterBox.addView(one);
                            return;
                        }
                        chapterTip.setText(pids.size() + " 章");
                        JmDetailSheet.this.pids.clear();
                        JmDetailSheet.this.pids.addAll(pids);
                        for (int i = 0; i < pids.size(); i++) {
                            final String pid = pids.get(i);
                            LinearLayout row = new LinearLayout(act);
                            row.setOrientation(LinearLayout.HORIZONTAL);
                            row.setGravity(Gravity.CENTER_VERTICAL);
                            row.setPadding(Ui.dp(act, 10), Ui.dp(act, 10),
                                    Ui.dp(act, 10), Ui.dp(act, 10));
                            row.setBackground(Ui.rounded(Ui.CARD, 10, act));
                            TextView label = new TextView(act);
                            label.setText("第 " + (i + 1) + " 章  ·  ID " + pid);
                            label.setTextColor(Ui.TEXT);
                            label.setTextSize(13);
                            row.addView(label, new LinearLayout.LayoutParams(0,
                                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                            TextView go = pill("预览", false);
                            go.setOnClickListener(new View.OnClickListener() {
                                public void onClick(View v) {
                                    dlg.dismiss();
                                    act.xPreview(it, pid);
                                }
                            });
                            row.addView(go);
                            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT);
                            lp.bottomMargin = Ui.dp(act, 6);
                            chapterBox.addView(row, lp);
                        }
                    }
                });
            }
        });
    }

    private TextView pill(String text, boolean primary) {
        TextView tv = new TextView(act);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setTextColor(primary ? Color.WHITE : Ui.TEXT);
        tv.setBackground(Ui.rounded(primary ? Ui.ACCENT : Ui.CARD2, 10, act));
        tv.setPadding(Ui.dp(act, 13), Ui.dp(act, 7), Ui.dp(act, 13), Ui.dp(act, 7));
        tv.setGravity(Gravity.CENTER);
        return tv;
    }
}
