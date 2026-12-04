package com.yg.shelf;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 下载页：任务状态机（等待 / 下载中 / 已暂停 / 失败 / 已完成）、失败原因、单条重试、
 * 批量（全部暂停 / 全部继续 / 重试失败 / 清理已完成），以及「收藏里还没下的」一键入队。
 */
public class DlPage implements DlService.Listener {

    private final Activity act;
    private final String highlight;
    private Dialog dlg;
    private LinearLayout body;
    private TextView summary;
    private ScrollView scroll;
    private long lastRefresh;

    public static void show(Activity act) {
        new DlPage(act, null).open();
    }

    public static void show(Activity act, String highlightId) {
        new DlPage(act, highlightId).open();
    }

    private DlPage(Activity act, String highlight) {
        this.act = act;
        this.highlight = highlight;
    }

    private void open() {
        dlg = new Dialog(act);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        root.setPadding(Ui.dp(act, 12), Ui.dp(act, 12), Ui.dp(act, 12), 0);

        // 顶栏
        LinearLayout head = new LinearLayout(act);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(act);
        title.setText("下载");
        title.setTextColor(Ui.TEXT);
        title.setTextSize(19);
        head.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView close = pill("关闭", false);
        close.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dlg.dismiss();
            }
        });
        head.addView(close);
        root.addView(head);

        summary = new TextView(act);
        summary.setTextColor(Ui.TEXT2);
        summary.setTextSize(12);
        summary.setPadding(0, Ui.dp(act, 6), 0, Ui.dp(act, 8));
        root.addView(summary);

        // 批量按钮
        LinearLayout batch = new LinearLayout(act);
        batch.setOrientation(LinearLayout.HORIZONTAL);
        TextView pauseAll = pill("全部暂停", false);
        pauseAll.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                DlService.pauseAll(act);
                refresh(true);
            }
        });
        TextView resumeAll = pill("全部继续", true);
        resumeAll.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                DlService.resumeAll(act);
                refresh(true);
            }
        });
        TextView retryAll = pill("重试失败", false);
        retryAll.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                DlService.retryFailed(act);
                refresh(true);
            }
        });
        TextView clear = pill("清理已完成", false);
        clear.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                DlService.clearDone(act);
                refresh(true);
            }
        });
        for (View v : new View[]{pauseAll, resumeAll, retryAll, clear}) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = Ui.dp(act, 6);
            batch.addView(v, lp);
        }
        android.widget.HorizontalScrollView bsc = new android.widget.HorizontalScrollView(act);
        bsc.setHorizontalScrollBarEnabled(false);
        bsc.addView(batch);
        root.addView(bsc);

        scroll = new ScrollView(act);
        body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, Ui.dp(act, 8), 0, Ui.dp(act, 24));
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        dlg.setContentView(root);
        dlg.show();
        Window w = dlg.getWindow();
        if (w != null) {
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
        dlg.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            public void onDismiss(android.content.DialogInterface d) {
                DlService.removeListener(DlPage.this);
            }
        });
        DlService.addListener(this);
        refresh(true);
    }

    public void onDlChanged() {
        refresh(false);
    }

    private void refresh(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - lastRefresh < 500) {
            return;
        }
        lastRefresh = now;
        if (body == null || dlg == null || !dlg.isShowing()) {
            return;
        }
        int scrollY = scroll.getScrollY();
        body.removeAllViews();

        List<DlService.Task> all = DlService.snapshot();
        int run = 0;
        int wait = 0;
        int fail = 0;
        int done = 0;
        for (DlService.Task t : all) {
            if (t.state == DlService.ST_RUN) {
                run++;
            } else if (t.state == DlService.ST_WAIT || t.state == DlService.ST_PAUSE) {
                wait++;
            } else if (t.state == DlService.ST_FAIL) {
                fail++;
            } else {
                done++;
            }
        }
        summary.setText(all.isEmpty() ? "队列是空的 · 点下面收藏里的作品开始下载"
                : ("进行中 " + run + " · 等待 " + wait + " · 失败 " + fail + " · 完成 " + done));

        if (all.isEmpty()) {
            TextView empty = new TextView(act);
            empty.setText("还没有任务。\n在 JM 详情里点「下载」，或者从下面「收藏里还没下的」一键加入。");
            empty.setTextColor(Ui.TEXT3);
            empty.setTextSize(12);
            empty.setPadding(0, Ui.dp(act, 8), 0, Ui.dp(act, 8));
            body.addView(empty);
        }

        for (DlService.Task t : all) {
            body.addView(taskRow(t));
        }

        // 收藏里还没下的
        JSONArray favs = Store.get(act).jmFav();
        List<JSONObject> pend = new ArrayList<JSONObject>();
        for (int i = 0; i < favs.length(); i++) {
            JSONObject o = favs.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String id = o.optString("id", "");
            if (id.length() == 0 || DlService.TASKS.containsKey(id)) {
                continue;
            }
            int files = JmPaths.countIn(JmPaths.dirOf(id));
            if (files == 0) {
                pend.add(o);
            }
        }
        if (!pend.isEmpty()) {
            TextView sec = new TextView(act);
            sec.setText("收藏里还没下的（" + pend.size() + "）");
            sec.setTextColor(Ui.TEXT3);
            sec.setTextSize(11);
            sec.setPadding(0, Ui.dp(act, 14), 0, Ui.dp(act, 4));
            body.addView(sec);
            TextView allBtn = pill("全部加入队列", true);
            allBtn.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    enqueuePending();
                }
            });
            body.addView(allBtn);
            for (JSONObject o : pend) {
                body.addView(pendingRow(o));
            }
        }
        scroll.post(new Runnable() {
            int y = scrollY;

            public void run() {
                scroll.scrollTo(0, y);
            }
        });
    }

    private void enqueuePending() {
        JSONArray favs = Store.get(act).jmFav();
        int n = 0;
        for (int i = 0; i < favs.length(); i++) {
            JSONObject o = favs.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String id = o.optString("id", "");
            if (id.length() == 0 || DlService.TASKS.containsKey(id)) {
                continue;
            }
            DlService.enqueue(act, id, o.optString("title", "JM " + id),
                    o.optString("author", ""), o.optString("cover", ""));
            n++;
        }
        Ui.toast(act, "已加入 " + n + " 个任务");
        refresh(true);
    }

    private View pendingRow(final JSONObject o) {
        final String id = o.optString("id", "");
        LinearLayout row = card();
        ImageView cover = new ImageView(act);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setBackgroundColor(Ui.CARD2);
        int w = Ui.dp(act, 46);
        row.addView(cover, new LinearLayout.LayoutParams(w, w * 4 / 3));
        TextView t = new TextView(act);
        t.setText(o.optString("title", "JM " + id));
        t.setTextColor(Ui.TEXT);
        t.setTextSize(13);
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = Ui.dp(act, 10);
        row.addView(t, lp);
        TextView add = pill("加入", true);
        add.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                DlService.enqueue(act, id, o.optString("title", "JM " + id),
                        o.optString("author", ""), o.optString("cover", ""));
                refresh(true);
            }
        });
        row.addView(add);
        Ui.loadCoverSmart(act, o.optString("cover", ""), id, cover);
        return wrap(row);
    }

    private View taskRow(final DlService.Task t) {
        LinearLayout row = card();
        row.setOrientation(LinearLayout.VERTICAL);

        LinearLayout top = new LinearLayout(act);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        ImageView cover = new ImageView(act);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setBackgroundColor(Ui.CARD2);
        int w = Ui.dp(act, 52);
        top.addView(cover, new LinearLayout.LayoutParams(w, w * 4 / 3));

        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(act, 10), 0, Ui.dp(act, 8), 0);

        TextView t1 = new TextView(act);
        t1.setText(t.title.length() > 0 ? t.title : ("JM " + t.id));
        t1.setTextColor(Ui.TEXT);
        t1.setTextSize(13);
        t1.setMaxLines(2);
        t1.setEllipsize(TextUtils.TruncateAt.END);

        TextView t2 = new TextView(act);
        t2.setText(stateLine(t));
        t2.setTextSize(11);
        t2.setTextColor(stateColor(t));
        t2.setPadding(0, Ui.dp(act, 2), 0, 0);

        col.addView(t1);
        col.addView(t2);

        if (t.total > 0) {
            ProgressBar pb = new ProgressBar(act, null,
                    android.R.attr.progressBarStyleHorizontal);
            pb.setMax(100);
            pb.setProgress(t.pct());
            pb.setProgressDrawable(tintedProgress(t));
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(act, 4));
            plp.topMargin = Ui.dp(act, 5);
            col.addView(pb, plp);
        }
        top.addView(col, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView btn = pill(actionLabel(t), t.state == DlService.ST_RUN);
        btn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                onAction(t);
            }
        });
        top.addView(btn);
        row.addView(top);

        if (t.err != null && t.err.length() > 0) {
            TextView err = new TextView(act);
            err.setText("⚠ " + t.err);
            err.setTextColor(Color.parseColor("#FF8A80"));
            err.setTextSize(11);
            err.setPadding(0, Ui.dp(act, 6), 0, 0);
            row.addView(err);
        }
        if (t.dir != null && t.dir.length() > 0) {
            TextView path = new TextView(act);
            path.setText(t.dir);
            path.setTextColor(Ui.TEXT3);
            path.setTextSize(9);
            path.setSingleLine(true);
            path.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            path.setPadding(0, Ui.dp(act, 4), 0, 0);
            row.addView(path);
        }
        if (highlight != null && highlight.equals(t.id)) {
            row.setBackground(Ui.rounded(Ui.CARD, 12, act));
        }
        String cu = t.cover;
        if (cu != null && cu.length() > 0) {
            Ui.loadNet(act, cu, cover);
        }
        return wrap(row);
    }

    private String stateLine(DlService.Task t) {
        switch (t.state) {
            case DlService.ST_RUN:
                return "下载中 · " + t.done + " / " + t.total + " 张"
                        + (t.chapters > 0 ? " · 第 " + t.chapter + "/" + t.chapters + " 章" : "")
                        + (t.failed > 0 ? " · 失败 " + t.failed : "");
            case DlService.ST_PAUSE:
                return "已暂停 · " + t.done + " / " + t.total + " 张";
            case DlService.ST_DONE:
                return "已完成 · " + t.done + " 张";
            case DlService.ST_FAIL:
                return "失败 · " + t.done + " / " + t.total + " 张";
            default:
                return "等待中" + (t.total > 0 ? " 0 / " + t.total : "");
        }
    }

    private int stateColor(DlService.Task t) {
        if (t.state == DlService.ST_DONE) {
            return Color.parseColor("#8FD08F");
        }
        if (t.state == DlService.ST_FAIL) {
            return Color.parseColor("#FF8A80");
        }
        if (t.state == DlService.ST_PAUSE) {
            return Color.parseColor("#FFD166");
        }
        return Ui.TEXT2;
    }

    private String actionLabel(DlService.Task t) {
        if (t.state == DlService.ST_RUN) {
            return "暂停";
        }
        if (t.state == DlService.ST_PAUSE) {
            return "继续";
        }
        if (t.state == DlService.ST_FAIL) {
            return "重试";
        }
        if (t.state == DlService.ST_DONE) {
            return "移除";
        }
        return "等待";
    }

    private void onAction(DlService.Task t) {
        switch (t.state) {
            case DlService.ST_RUN:
                DlService.pause(t.id);
                break;
            case DlService.ST_PAUSE:
                DlService.resume(t.id);
                break;
            case DlService.ST_FAIL:
                DlService.retry(t.id);
                break;
            case DlService.ST_DONE:
                DlService.remove(t.id);
                break;
            case 99:
                break;
            default:
                DlService.resume(t.id);
                break;
        }
        refresh(true);
    }

    // ---------------- 小部件 ----------------

    private LinearLayout card() {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(act, 9), Ui.dp(act, 9), Ui.dp(act, 9), Ui.dp(act, 9));
        row.setBackground(Ui.rounded(Ui.CARD, 12, act));
        return row;
    }

    private View wrap(View row) {
        LinearLayout holder = new LinearLayout(act);
        holder.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        holder.setPadding(0, 0, 0, Ui.dp(act, 7));
        return holder;
    }

    private TextView pill(String text, boolean primary) {
        TextView tv = new TextView(act);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setTextColor(primary ? Color.WHITE : Ui.TEXT);
        tv.setBackground(Ui.rounded(primary ? Ui.ACCENT : Ui.CARD2, 10, act));
        tv.setPadding(Ui.dp(act, 11), Ui.dp(act, 6), Ui.dp(act, 11), Ui.dp(act, 6));
        return tv;
    }

    private android.graphics.drawable.Drawable tintedProgress(DlService.Task t) {
        android.graphics.drawable.LayerDrawable ld = new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{
                        Ui.rounded(Ui.CARD2, 3, act),
                        Ui.rounded(t.state == DlService.ST_FAIL
                                ? Color.parseColor("#B4453C")
                                : t.state == DlService.ST_DONE
                                ? Color.parseColor("#3F8F4F") : Ui.ACCENT, 3, act)});
        ld.setId(0, android.R.id.background);
        ld.setId(1, android.R.id.progress);
        return ld;
    }
}
