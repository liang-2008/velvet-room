package com.yg.shelf;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/** 自定义站点的浏览壳：地址栏 + 前进后退 + 站内搜索，全部走站点自己的网页 */
public final class BrowserShell {

    private BrowserShell() {
    }

    public static void open(final Activity act, final Sites.Site site) {
        open(act, site, "", "");
    }

    /**
     * @param startUrl 起点；空则用站点主页
     * @param keyword  非空则直接用站点的搜索模板
     */
    public static void open(final Activity act, final Sites.Site site,
            String startUrl, String keyword) {
        if (act == null || site == null) {
            return;
        }
        final Sites.Site target = site;
        String url;
        boolean wantSearch = keyword != null && keyword.trim().length() > 0;
        if (wantSearch && (site.search == null || site.search.trim().length() == 0)) {
            wantSearch = false;
            Ui.toast(act, "这个站点没配搜索地址，先打开首页");
        }
        if (wantSearch) {
            url = site.searchUrl(keyword);
        } else if (startUrl != null && startUrl.trim().length() > 0) {
            url = startUrl.trim();
        } else {
            String last = Sites.lastUrl(site.id);
            url = last.length() > 0 ? last : site.homeUrl();
        }
        if (url.length() == 0) {
            Ui.toast(act, "这个站点还没填首页地址");
            return;
        }

        final Dialog dlg = new Dialog(act);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);

        // ---- 顶栏 ----
        LinearLayout bar = new LinearLayout(act);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(Ui.dp(act, 6), Ui.dp(act, 8), Ui.dp(act, 8), Ui.dp(act, 6));
        bar.setBackgroundColor(Ui.BG);

        ImageView close = Ui.iconButton(act, Ui.IC_BACK, 36, Ui.TEXT, false);
        bar.addView(close);

        final TextView title = new TextView(act);
        title.setText(target.label());
        title.setTextColor(Ui.TEXT);
        title.setTextSize(15);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setPadding(Ui.dp(act, 6), 0, Ui.dp(act, 6), 0);
        bar.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageView reload = Ui.iconButton(act, Ui.IC_SYNC, 34, Ui.TEXT2, false);
        bar.addView(reload);

        ImageView more = Ui.iconButton(act, Ui.IC_MORE, 34, Ui.TEXT2, false);
        bar.addView(more);
        root.addView(bar);

        // ---- 地址栏 ----
        LinearLayout addrRow = new LinearLayout(act);
        addrRow.setOrientation(LinearLayout.HORIZONTAL);
        addrRow.setGravity(Gravity.CENTER_VERTICAL);
        addrRow.setPadding(Ui.dp(act, 8), 0, Ui.dp(act, 8), Ui.dp(act, 6));

        final ImageView back = Ui.iconButton(act, Ui.IC_BACK, 32, Ui.TEXT2, false);
        back.setAlpha(0.35f);
        addrRow.addView(back);

        final EditText addr = new EditText(act);
        addr.setSingleLine(true);
        addr.setTextSize(12);
        addr.setTextColor(Ui.TEXT);
        addr.setHint("输入网址，或输入关键词站内搜索");
        addr.setHintTextColor(Ui.TEXT3);
        addr.setBackground(Ui.inset(act, 12));
        addr.setPadding(Ui.dp(act, 12), Ui.dp(act, 7), Ui.dp(act, 12), Ui.dp(act, 7));
        addr.setImeOptions(EditorInfo.IME_ACTION_GO);
        addr.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        addrRow.addView(addr, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageView fwd = Ui.iconButton(act, Ui.IC_BACK, 32, Ui.TEXT2, false);
        fwd.setRotation(180f);
        fwd.setAlpha(0.35f);
        LinearLayout.LayoutParams fwdLp = new LinearLayout.LayoutParams(
                Ui.dp(act, 32), Ui.dp(act, 32));
        fwdLp.leftMargin = Ui.dp(act, 2);
        addrRow.addView(fwd, fwdLp);
        root.addView(addrRow);

        // ---- 进度条 ----
        final ProgressBar pb = new ProgressBar(act, null,
                android.R.attr.progressBarStyleHorizontal);
        pb.setMax(100);
        pb.setProgress(0);
        try {
            pb.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
            pb.setProgressBackgroundTintList(
                    android.content.res.ColorStateList.valueOf(Color.TRANSPARENT));
        } catch (Throwable ignored) {
        }
        root.addView(pb, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(act, 2.5f)));

        // ---- 网页 ----
        final WebView web = new WebView(act);
        JmWeb.prepare(web);
        web.setBackgroundColor(Ui.BG);
        web.setVerticalScrollBarEnabled(false);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        try {
            WebSettings ws = web.getSettings();
            ws.setSupportMultipleWindows(false);   // window.open 就地打开，不弹新窗口
            ws.setMediaPlaybackRequiresUserGesture(true);
            ws.setCacheMode(WebSettings.LOAD_DEFAULT);
        } catch (Throwable ignored) {
        }
        root.addView(web, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        final String[] cur = new String[]{url};

        web.setWebViewClient(new WebViewClient() {
            public boolean shouldOverrideUrlLoading(WebView v, String u) {
                if (u == null) {
                    return false;
                }
                if (u.startsWith("http://") || u.startsWith("https://")) {
                    return false;
                }
                try {
                    act.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(u)));
                } catch (Throwable ignored) {
                }
                return true;
            }

            public void onPageStarted(WebView v, String u, android.graphics.Bitmap fav) {
                cur[0] = u;
                if (!addr.hasFocus()) {
                    addr.setText(shortUrl(u));
                    addr.setSelection(addr.getText().length());
                }
                updateNav();
            }

            public void onPageFinished(WebView v, String u) {
                cur[0] = u;
                if (!addr.hasFocus()) {
                    addr.setText(shortUrl(u));
                    addr.setSelection(addr.getText().length());
                }
                updateNav();
            }

            private void updateNav() {
                back.setAlpha(web.canGoBack() ? 1f : 0.3f);
                fwd.setAlpha(web.canGoForward() ? 1f : 0.3f);
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            public void onProgressChanged(WebView v, int p) {
                pb.setProgress(p);
                pb.setVisibility(p >= 100 ? View.GONE : View.VISIBLE);
            }

            public void onReceivedTitle(WebView v, String t) {
                if (t != null && t.trim().length() > 0) {
                    title.setText(target.label() + "  ·  " + t.trim());
                }
            }
        });

        // ---- 交互 ----
        close.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dlg.dismiss();
            }
        });
        reload.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                web.reload();
            }
        });
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (web.canGoBack()) {
                    web.goBack();
                } else {
                    Ui.toast(act, "已经到第一页了");
                }
            }
        });
        fwd.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (web.canGoForward()) {
                    web.goForward();
                }
            }
        });

        final Runnable go = new Runnable() {
            public void run() {
                String s = addr.getText().toString().trim();
                if (s.length() == 0) {
                    return;
                }
                String u = normalize(s);
                if (u != null) {
                    web.loadUrl(u);
                } else if (target.search == null || target.search.trim().length() == 0) {
                    Ui.toast(act, "这个站点没配搜索地址，直接输网址吧");
                } else {
                    web.loadUrl(target.searchUrl(s));
                }
                addr.clearFocus();
                hideKeyboard(act, addr);
            }
        };
        addr.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int actionId, KeyEvent e) {
                if (actionId == EditorInfo.IME_ACTION_GO
                        || (e != null && e.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                    go.run();
                    return true;
                }
                return false;
            }
        });

        more.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                final String[] items = {"站内搜索…", "回到主页", "复制当前网址",
                        "用系统浏览器打开", "关闭"};
                new AlertDialog.Builder(act)
                        .setItems(items, new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int which) {
                                if (which == 0) {
                                    askKeyword(act, target, web);
                                } else if (which == 1) {
                                    web.loadUrl(target.homeUrl());
                                } else if (which == 2) {
                                    copy(act, web.getUrl());
                                } else if (which == 3) {
                                    if (web.getUrl() != null) {
                                        try {
                                            act.startActivity(new Intent(Intent.ACTION_VIEW,
                                                    Uri.parse(web.getUrl())));
                                        } catch (Throwable t) {
                                            Ui.toast(act, "没有可用的浏览器");
                                        }
                                    }
                                } else {
                                    dlg.dismiss();
                                }
                            }
                        })
                        .show();
            }
        });

        dlg.setOnKeyListener(new DialogInterface.OnKeyListener() {
            public boolean onKey(DialogInterface d, int keyCode, KeyEvent event) {
                if (keyCode == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP) {
                    if (web.canGoBack()) {
                        web.goBack();
                        return true;
                    }
                    dlg.dismiss();
                    return true;
                }
                return false;
            }
        });

        dlg.setContentView(root);
        dlg.show();
        Window win = dlg.getWindow();
        if (win != null) {
            win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            win.setBackgroundDrawableResource(android.R.color.black);
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        addr.setText(shortUrl(url));
        addr.setSelection(addr.getText().length());
        web.loadUrl(url);

        dlg.setOnDismissListener(new DialogInterface.OnDismissListener() {
            public void onDismiss(DialogInterface d) {
                try {
                    String u = web.getUrl();
                    if (u != null && u.length() > 0) {
                        Sites.setLastUrl(act, target.id, u);
                    }
                    web.stopLoading();
                    web.loadUrl("about:blank");
                    web.destroy();
                } catch (Throwable ignored) {
                }
            }
        });
    }

    /** 地址栏显示：去掉 https:// 前缀，太长的中间省略 */
    private static String shortUrl(String u) {
        if (u == null) {
            return "";
        }
        String s = u.replaceFirst("^https?://", "");
        if (s.length() > 90) {
            s = s.substring(0, 44) + "…" + s.substring(s.length() - 40);
        }
        return s;
    }

    /** 看起来像网址就当网址，否则当关键词 */
    private static String normalize(String s) {
        String t = s.trim();
        if (t.length() == 0) {
            return null;
        }
        if (t.matches("^https?://.+")) {
            return t;
        }
        if (t.matches("^[\\w.-]+\\.[a-zA-Z]{2,}(/.*)?$")) {
            return "https://" + t;
        }
        return null;
    }

    private static void askKeyword(final Activity act, final Sites.Site site, final WebView web) {
        final EditText et = new EditText(act);
        et.setSingleLine(true);
        et.setHint("要搜的关键词");
        et.setHintTextColor(Ui.TEXT3);
        et.setTextColor(Ui.TEXT);
        et.setTextSize(14);
        et.setBackground(Ui.inset(act, 10));
        et.setPadding(Ui.dp(act, 10), Ui.dp(act, 8), Ui.dp(act, 10), Ui.dp(act, 8));
        LinearLayout box = new LinearLayout(act);
        box.setPadding(Ui.dp(act, 18), Ui.dp(act, 12), Ui.dp(act, 18), 0);
        box.addView(et);
        new AlertDialog.Builder(act)
                .setTitle("站内搜索 · " + site.label())
                .setView(box)
                .setPositiveButton("搜索", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        String k = et.getText().toString().trim();
                        if (k.length() > 0 && web != null) {
                            web.loadUrl(site.searchUrl(k));
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static void copy(Activity act, String text) {
        try {
            ClipboardManager cm = (ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && text != null) {
                cm.setPrimaryClip(ClipData.newPlainText("url", text));
                Ui.toast(act, "已复制");
            }
        } catch (Throwable ignored) {
        }
    }

    private static void hideKeyboard(Activity act, View v) {
        try {
            android.view.inputmethod.InputMethodManager im =
                    (android.view.inputmethod.InputMethodManager)
                            act.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (im != null) {
                im.hideSoftInputFromWindow(v.getWindowToken(), 0);
            }
        } catch (Throwable ignored) {
        }
    }
}
