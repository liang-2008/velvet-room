package com.yg.shelf;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/** 自定义站点的管理页：增删改、设为默认、直接打开 */
public final class SitePage {

    private SitePage() {
    }

    public static void show(final Activity act) {
        show(act, null);
    }

    /** @param keyword 搜索框里的词，用来给「站内搜索」做默认值 */
    public static void show(final Activity act, final String keyword) {
        if (act == null) {
            return;
        }
        final Dialog dlg = new Dialog(act);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        final LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        root.setPadding(Ui.dp(act, 14), Ui.dp(act, 10), Ui.dp(act, 14), Ui.dp(act, 12));

        // 标题行
        LinearLayout head = new LinearLayout(act);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = new TextView(act);
        t.setText("自定义站点");
        t.setTextColor(Ui.TEXT);
        t.setTextSize(20);
        head.addView(t, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView close = Ui.button(act, "关闭", false);
        close.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dlg.dismiss();
            }
        });
        head.addView(close);
        root.addView(head);

        TextView hint = new TextView(act);
        hint.setText("把任意漫画站的主页地址放进来，就能用这里的内置浏览器看。\n"
                + "搜索地址可选，用 %s 代表关键词，例如：\n"
                + "https://例子.com/search?q=%s");
        hint.setTextColor(Ui.TEXT3);
        hint.setTextSize(11);
        hint.setLineSpacing(0, 1.4f);
        hint.setPadding(0, Ui.dp(act, 6), 0, Ui.dp(act, 10));
        root.addView(hint);

        ScrollView sc = new ScrollView(act);
        final LinearLayout list = new LinearLayout(act);
        list.setOrientation(LinearLayout.VERTICAL);
        sc.addView(list);
        root.addView(sc, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 底部动作
        LinearLayout foot = new LinearLayout(act);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        foot.setPadding(0, Ui.dp(act, 10), 0, 0);
        TextView add = Ui.button(act, "＋ 新增站点", true);
        add.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                edit(act, null, new Runnable() {
                    public void run() {
                        dlg.dismiss();
                        show(act, keyword);
                    }
                });
            }
        });
        foot.addView(add, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final Sites.Site active = Sites.activeSite(act);
        final String kw = keyword == null ? "" : keyword.trim();
        TextView openActive = Ui.button(act,
                kw.length() > 0 ? "搜索「" + kw + "」"
                        : active == null ? "打开默认站点" : "打开 " + active.label(),
                false);
        LinearLayout.LayoutParams oaLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        oaLp.leftMargin = Ui.dp(act, 8);
        openActive.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Sites.Site s = Sites.activeSite(act);
                if (s == null) {
                    Ui.toast(act, "还没有站点，先添加一个");
                    return;
                }
                BrowserShell.open(act, s, "", kw);
            }
        });
        foot.addView(openActive, oaLp);
        root.addView(foot);

        dlg.setContentView(root);
        dlg.show();
        Window win = dlg.getWindow();
        if (win != null) {
            win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            win.setBackgroundDrawableResource(android.R.color.black);
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }

        fill(act, list, dlg, keyword);
    }

    private static void fill(final Activity act, final LinearLayout list,
            final Dialog dlg, final String keyword) {
        list.removeAllViews();
        List<Sites.Site> sites = Sites.list(act);
        if (sites.isEmpty()) {
            LinearLayout empty = new LinearLayout(act);
            empty.setOrientation(LinearLayout.VERTICAL);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, Ui.dp(act, 40), 0, Ui.dp(act, 20));
            TextView a = new TextView(act);
            a.setText("还没有自定义站点");
            a.setTextColor(Ui.TEXT);
            a.setTextSize(15);
            a.setGravity(Gravity.CENTER);
            TextView b = new TextView(act);
            b.setText("点下面的「新增站点」，把网址粘进来就行");
            b.setTextColor(Ui.TEXT3);
            b.setTextSize(12);
            b.setGravity(Gravity.CENTER);
            b.setPadding(0, Ui.dp(act, 6), 0, 0);
            empty.addView(a);
            empty.addView(b);
            list.addView(empty);
            return;
        }
        String activeId = Sites.activeSite(act) == null ? "" : Sites.activeSite(act).id;
        for (final Sites.Site s : sites) {
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Ui.dp(act, 12), Ui.dp(act, 10), Ui.dp(act, 10), Ui.dp(act, 10));
            row.setBackground(Ui.card(act, 14));

            LinearLayout col = new LinearLayout(act);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView name = new TextView(act);
            name.setText(s.label() + (s.id.equals(activeId) ? "   · 默认" : ""));
            name.setTextColor(s.id.equals(activeId) ? Ui.ACCENT : Ui.TEXT);
            name.setTextSize(15);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            TextView host = new TextView(act);
            host.setText(s.host() + (s.search.length() > 0 ? "  ·  支持站内搜索" : "  ·  仅浏览"));
            host.setTextColor(Ui.TEXT3);
            host.setTextSize(11);
            host.setSingleLine(true);
            host.setPadding(0, Ui.dp(act, 2), 0, 0);
            col.addView(name);
            col.addView(host);
            if (s.note != null && s.note.length() > 0) {
                TextView note = new TextView(act);
                note.setText(s.note);
                note.setTextColor(Ui.GOLD);
                note.setTextSize(11);
                note.setSingleLine(true);
                note.setEllipsize(TextUtils.TruncateAt.END);
                note.setPadding(0, Ui.dp(act, 2), 0, 0);
                col.addView(note);
            }
            row.addView(col, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView go = Ui.button(act, "打开", false);
            go.setTextSize(12);
            go.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    BrowserShell.open(act, s, "", "");
                }
            });
            row.addView(go);

            row.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    BrowserShell.open(act, s, "", "");
                }
            });
            row.setOnLongClickListener(new View.OnLongClickListener() {
                public boolean onLongClick(View v) {
                    rowMenu(act, s, list, dlg, keyword);
                    return true;
                }
            });

            LinearLayout wrap = new LinearLayout(act);
            wrap.setPadding(0, 0, 0, Ui.dp(act, 8));
            wrap.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            list.addView(wrap);
        }
    }

    private static void rowMenu(final Activity act, final Sites.Site s,
            final LinearLayout list, final Dialog dlg, final String keyword) {
        final String[] items = {"站内搜索", "编辑", "设为默认", "删除"};
        new AlertDialog.Builder(act)
                .setTitle(s.label())
                .setItems(items, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        if (which == 0) {
                            if (s.search == null || s.search.length() == 0) {
                                Ui.toast(act, "这个站点还没填搜索地址，直接打开浏览吧");
                            } else if (keyword != null && keyword.trim().length() > 0) {
                                BrowserShell.open(act, s, "", keyword);
                            } else {
                                BrowserShell.open(act, s, "", "");
                                Ui.toast(act, "可以在地址栏直接输关键词");
                            }
                        } else if (which == 1) {
                            edit(act, s, new Runnable() {
                                public void run() {
                                    fill(act, list, dlg, keyword);
                                }
                            });
                        } else if (which == 2) {
                            Sites.setActive(act, s.id);
                            fill(act, list, dlg, keyword);
                            Ui.toast(act, "已设为默认：" + s.label());
                        } else if (which == 3) {
                            new AlertDialog.Builder(act)
                                    .setTitle("删除站点")
                                    .setMessage("只删这里的记录，不影响浏览器里的登录状态。")
                                    .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                                        public void onClick(DialogInterface dd, int w) {
                                            Sites.remove(act, s.id);
                                            fill(act, list, dlg, keyword);
                                            Ui.toast(act, "已删除");
                                        }
                                    })
                                    .setNegativeButton("取消", null)
                                    .show();
                        }
                    }
                })
                .show();
    }

    /** 新增 / 编辑：名称、首页、搜索模板、备注 */
    private static void edit(final Activity act, final Sites.Site origin, final Runnable after) {
        final Sites.Site site = new Sites.Site();
        if (origin != null) {
            site.id = origin.id;
            site.name = origin.name;
            site.home = origin.home;
            site.search = origin.search;
            site.note = origin.note;
        } else {
            String clip = clipboard(act);
            if (clip != null && clip.matches("^https?://.+")) {
                site.home = clip;
            }
        }
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(act, 16), Ui.dp(act, 10), Ui.dp(act, 16), 0);

        final EditText name = field(act, "名称（可留空，用域名代替）", site.name);
        final EditText home = field(act, "首页地址，如 https://example.com", site.home);
        final EditText search = field(act, "搜索地址（可选），关键词用 %s", site.search);
        final EditText note = field(act, "备注（可选）", site.note);
        box.addView(label(act, "名称"));
        box.addView(name);
        box.addView(label(act, "首页"));
        box.addView(home);
        box.addView(label(act, "搜索"));
        box.addView(search);
        box.addView(label(act, "备注"));
        box.addView(note);

        new AlertDialog.Builder(act)
                .setTitle(origin == null ? "新增站点" : "编辑站点")
                .setView(box)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        String h = home.getText().toString().trim();
                        if (h.length() == 0) {
                            Ui.toast(act, "首页地址不能为空");
                            return;
                        }
                        if (!h.matches("^[a-zA-Z]+://.*")) {
                            h = "https://" + h;
                        }
                        site.home = h;
                        site.name = name.getText().toString().trim();
                        site.search = search.getText().toString().trim();
                        site.note = note.getText().toString().trim();
                        Sites.upsert(act, site);
                        Ui.toast(act, origin == null ? "已添加" : "已保存");
                        if (after != null) {
                            after.run();
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static EditText field(Activity act, String hint, String value) {
        EditText et = new EditText(act);
        et.setSingleLine(true);
        et.setText(value == null ? "" : value);
        et.setHint(hint);
        et.setTextSize(13);
        et.setTextColor(Ui.TEXT);
        et.setHintTextColor(Ui.TEXT3);
        et.setBackground(Ui.inset(act, 10));
        et.setPadding(Ui.dp(act, 10), Ui.dp(act, 8), Ui.dp(act, 10), Ui.dp(act, 8));
        et.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        return et;
    }

    private static TextView label(Activity act, String text) {
        TextView tv = new TextView(act);
        tv.setText(text);
        tv.setTextColor(Ui.TEXT3);
        tv.setTextSize(11);
        tv.setPadding(0, Ui.dp(act, 8), 0, Ui.dp(act, 3));
        return tv;
    }

    private static String clipboard(Activity act) {
        try {
            android.content.ClipboardManager cm =
                    (android.content.ClipboardManager)
                            act.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null
                    && cm.getPrimaryClip().getItemCount() > 0) {
                CharSequence cs = cm.getPrimaryClip().getItemAt(0).coerceToText(act);
                return cs == null ? null : cs.toString().trim();
            }
        } catch (Throwable ignored) {
        }
        return null;
    }
}
