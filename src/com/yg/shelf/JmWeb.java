package com.yg.shelf;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * JM 网页承载：站点过了 Cloudflare、页面又是 JS 渲染的，所以「看图」和「收藏同步」
 * 都直接交给 WebView 里已登录的会话去做，不再靠正则扒 HTML。
 *
 * - {@link #openPhoto}：用 JM 自己的看图页，接管缩放/翻页，绝不会有裁切
 * - {@link #scrapeFav}：隐藏 WebView 打开收藏页，页面渲染完用 JS 取专辑卡片
 */
public final class JmWeb {

    private static final String UA = "Mozilla/5.0 (Linux; Android 13; Pixel 7) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36";

    private JmWeb() {
    }

    public static void prepare(WebView w) {
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setUserAgentString(UA);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(w, true);
    }

    // ---------------- 看图 ----------------

    /**
     * JM 官方看图页（原生 WebView）。
     *
     * @param ids  章节列表，可空；有的话顶栏能翻章
     * @param idx  当前章节下标
     */
    public static void openPhoto(final Activity act, final String base, final String albumId,
            final List<String> ids, final int idx) {
        final List<String> list = ids == null ? new ArrayList<String>() : new ArrayList<String>(ids);
        final int[] cur = new int[]{Math.max(0, idx)};
        final Dialog dlg = new Dialog(act);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);

        LinearLayout bar = new LinearLayout(act);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Ui.CARD2);
        bar.setPadding(Ui.dp(act, 8), Ui.dp(act, 7), Ui.dp(act, 8), Ui.dp(act, 7));

        TextView title = new TextView(act);
        title.setText("JM 看图");
        title.setTextColor(Ui.TEXT);
        title.setTextSize(13);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        bar.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView prev = pill(act, "‹");
        final TextView next = pill(act, "›");
        TextView album = pill(act, "目录");
        TextView close = pill(act, "关闭");
        bar.addView(prev);
        bar.addView(next);
        bar.addView(album);
        bar.addView(close);
        root.addView(bar);

        final ProgressBar pb = new ProgressBar(act, null,
                android.R.attr.progressBarStyleHorizontal);
        pb.setMax(100);
        pb.setProgress(0);
        root.addView(pb, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(act, 3)));

        final WebView web = new WebView(act);
        prepare(web);
        root.addView(web, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        final String albumUrl = base + "/album/" + albumId + "/";
        final Runnable[] load = new Runnable[1];
        load[0] = new Runnable() {
            public void run() {
                if (list.isEmpty()) {
                    web.loadUrl(albumUrl);
                    title.setText("专辑 " + albumId);
                } else {
                    String pid = list.get(cur[0]);
                    web.loadUrl(base + "/photo/" + pid + "/");
                    title.setText("第 " + (cur[0] + 1) + "/" + list.size() + " 章");
                }
                prev.setAlpha(cur[0] > 0 && !list.isEmpty() ? 1f : 0.35f);
                next.setAlpha(cur[0] + 1 < list.size() ? 1f : 0.35f);
            }
        };

        web.setWebViewClient(new WebViewClient() {
            public void onPageFinished(WebView v, String url) {
                pb.setVisibility(View.GONE);
            }

            public void onReceivedError(WebView v, int code, String desc, String url) {
                pb.setVisibility(View.GONE);
                Ui.toast(act, "网页加载失败：" + desc);
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            public void onProgressChanged(WebView v, int p) {
                pb.setVisibility(p >= 100 ? View.GONE : View.VISIBLE);
                pb.setProgress(p);
            }
        });

        prev.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!list.isEmpty() && cur[0] > 0) {
                    cur[0]--;
                    load[0].run();
                }
            }
        });
        next.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (cur[0] + 1 < list.size()) {
                    cur[0]++;
                    load[0].run();
                }
            }
        });
        album.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                web.loadUrl(albumUrl);
                title.setText("专辑 " + albumId);
            }
        });
        close.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dlg.dismiss();
            }
        });

        dlg.setContentView(root);
        dlg.show();
        Window win = dlg.getWindow();
        if (win != null) {
            win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            win.setBackgroundDrawableResource(android.R.color.black);
        }
        if (!list.isEmpty()) {
            cur[0] = Math.min(cur[0], list.size() - 1);
        }
        load[0].run();
        dlg.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            public void onDismiss(android.content.DialogInterface d) {
                try {
                    web.loadUrl("about:blank");
                    web.destroy();
                } catch (Throwable ignored) {
                }
            }
        });
    }

    /** 通用网页看图：给个地址就开（EH 画廊页、JM 任意页都能用） */
    public static void openUrl(final Activity act, final String url, final String titleText) {
        final Dialog dlg = new Dialog(act);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);

        LinearLayout bar = new LinearLayout(act);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Ui.CARD2);
        bar.setPadding(Ui.dp(act, 10), Ui.dp(act, 7), Ui.dp(act, 8), Ui.dp(act, 7));
        TextView t = new TextView(act);
        t.setText(titleText == null ? "网页" : titleText);
        t.setTextColor(Ui.TEXT);
        t.setTextSize(13);
        t.setMaxLines(1);
        t.setEllipsize(TextUtils.TruncateAt.END);
        bar.addView(t, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView close = pill(act, "关闭");
        bar.addView(close);
        root.addView(bar);

        final WebView web = new WebView(act);
        prepare(web);
        root.addView(web, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        close.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dlg.dismiss();
            }
        });
        dlg.setContentView(root);
        dlg.show();
        Window win = dlg.getWindow();
        if (win != null) {
            win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            win.setBackgroundDrawableResource(android.R.color.black);
        }
        web.loadUrl(url);
        dlg.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            public void onDismiss(android.content.DialogInterface d) {
                try {
                    web.loadUrl("about:blank");
                    web.destroy();
                } catch (Throwable ignored) {
                }
            }
        });
    }

    // ---------------- 网页搜索（站点自己的列表，封面/分页都交给它） ----------------

    private static final String JS_BIND =
            "(function(){"
            + "if(window.__dshBound){return 'ok';} window.__dshBound=1;"
            + "document.addEventListener('click',function(e){"
            + " var n=e.target, a=null; while(n&&n.tagName){"
            + "   if(n.tagName==='A'&&(n.getAttribute('href')||'').indexOf('/album/')>=0){a=n;break;}"
            + "   n=n.parentNode; }"
            + " if(!a) return;"
            + " var m=(a.getAttribute('href')||'').match(/\\/album\\/(\\d+)/);"
            + " if(!m) return;"
            + " e.preventDefault(); e.stopPropagation();"
            + " try{DSH.open(m[1]);}catch(err){}"
            + "},true);"
            + "return 'binded';"
            + "})()";

    /** 用站点自己的搜索结果页（有封面、能翻页），点卡片回到 App 的详情 */
    public static void openSearch(final Activity act, final String base, final String kw) {
        final Dialog dlg = new Dialog(act);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);

        LinearLayout bar = new LinearLayout(act);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Ui.CARD2);
        bar.setPadding(Ui.dp(act, 10), Ui.dp(act, 7), Ui.dp(act, 8), Ui.dp(act, 7));
        TextView title = new TextView(act);
        title.setText("JM 搜索：" + kw);
        title.setTextColor(Ui.TEXT);
        title.setTextSize(13);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        bar.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView close = pill(act, "关闭");
        bar.addView(close);
        root.addView(bar);

        final ProgressBar pb = new ProgressBar(act, null,
                android.R.attr.progressBarStyleHorizontal);
        pb.setMax(100);
        root.addView(pb, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(act, 3)));

        final WebView web = new WebView(act);
        prepare(web);
        web.addJavascriptInterface(new Object() {
            @JavascriptInterface
            public void open(final String id) {
                act.runOnUiThread(new Runnable() {
                    public void run() {
                        if (act instanceof MainActivity) {
                            ((MainActivity) act).openJmById(id);
                        }
                    }
                });
            }
        }, "DSH");
        root.addView(web, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        web.setWebViewClient(new WebViewClient() {
            public void onPageFinished(WebView v, String u) {
                pb.setVisibility(View.GONE);
                try {
                    v.evaluateJavascript(JS_BIND, null);
                } catch (Throwable ignored) {
                }
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            public void onProgressChanged(WebView v, int p) {
                pb.setVisibility(p >= 100 ? View.GONE : View.VISIBLE);
                pb.setProgress(p);
            }
        });
        close.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dlg.dismiss();
            }
        });

        dlg.setContentView(root);
        dlg.show();
        Window win = dlg.getWindow();
        if (win != null) {
            win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            win.setBackgroundDrawableResource(android.R.color.black);
        }
        String q = kw == null ? "" : kw.trim();
        try {
            q = java.net.URLEncoder.encode(q, "UTF-8");
        } catch (Exception ignored) {
        }
        web.loadUrl(base + "/search/photos?search_query=" + q + "&main_tag=0&page=1");
        dlg.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            public void onDismiss(android.content.DialogInterface d) {
                try {
                    web.loadUrl("about:blank");
                    web.destroy();
                } catch (Throwable ignored) {
                }
            }
        });
    }

    // ---------------- 搜索（套壳站点搜索页，结果回自己的列表） ----------------

    public interface SearchCb {
        /** 每抓完一页回调一次；done=true 表示没有下一页了 */
        void onPage(int page, List<JmClient.Item> items, boolean done, String note);
    }

    /**
     * 用已登录的 WebView 跑站点自己的搜索页，逐页把结果交回来。
     * 这样条数、缩略图、排序都是站点的，界面仍然是本地的列表。
     */
    public static void search(final Activity act, final String base, final String kw,
            final int mainTag, final int maxPages, final SearchCb cb) {
        final WebView web = new WebView(act);
        prepare(web);
        final FrameLayout host = (FrameLayout) act.findViewById(android.R.id.content);
        FrameLayout.LayoutParams tiny = new FrameLayout.LayoutParams(1, 1);
        tiny.topMargin = -200;
        try {
            host.addView(web, tiny);
        } catch (Throwable ignored) {
        }
        final boolean[] done = new boolean[]{false};
        final java.util.Set<String> seen = new java.util.HashSet<String>();
        final int[] page = new int[]{1};
        final int limit = Math.max(1, maxPages);
        final StringBuilder note = new StringBuilder();
        String q = kw == null ? "" : kw.trim();
        try {
            q = java.net.URLEncoder.encode(q, "UTF-8");
        } catch (Exception ignored) {
        }
        final String query = q;

        final Runnable[] step = new Runnable[1];
        step[0] = new Runnable() {
            public void run() {
                if (done[0]) {
                    return;
                }
                if (page[0] > limit) {
                    finish(web, null, done, null, "");
                    cb.onPage(page[0] - 1, new ArrayList<JmClient.Item>(), true, "");
                    return;
                }
                web.loadUrl(base + "/search/photos?search_query=" + query
                        + "&main_tag=" + mainTag + "&page=" + page[0]);
            }
        };

        web.setWebViewClient(new WebViewClient() {
            public void onPageFinished(final WebView v, String u) {
                if (done[0]) {
                    return;
                }
                v.postDelayed(new Runnable() {
                    public void run() {
                        try {
                            v.evaluateJavascript(JS_COLLECT, new android.webkit.ValueCallback<String>() {
                                public void onReceiveValue(String value) {
                                    try {
                                        String json = unquoteJs(value);
                                        JSONObject o = new JSONObject(json);
                                        JSONArray arr = o.optJSONArray("items");
                                        List<JmClient.Item> got = new ArrayList<JmClient.Item>();
                                        if (arr != null) {
                                            for (int i = 0; i < arr.length(); i++) {
                                                JSONObject it = arr.optJSONObject(i);
                                                if (it == null) {
                                                    continue;
                                                }
                                                String id = it.optString("id", "");
                                                if (id.length() == 0 || !seen.add(id)) {
                                                    continue;
                                                }
                                                JmClient.Item x = new JmClient.Item();
                                                x.id = id;
                                                x.title = it.optString("title", "");
                                                x.cover = it.optString("cover", "");
                                                got.add(x);
                                            }
                                        }
                                        boolean last = got.isEmpty() || page[0] >= limit;
                                        cb.onPage(page[0], got, last, "");
                                        if (last) {
                                            finish(web, null, done, null, "");
                                            return;
                                        }
                                        page[0]++;
                                        step[0].run();
                                    } catch (Exception e) {
                                        cb.onPage(page[0], new ArrayList<JmClient.Item>(),
                                                true, "解析失败");
                                        finish(web, null, done, null, "");
                                    }
                                }
                            });
                        } catch (Throwable t) {
                            cb.onPage(page[0], new ArrayList<JmClient.Item>(), true, "JS 失败");
                            finish(web, null, done, null, "");
                        }
                    }
                }, 1100);
            }

            public void onReceivedError(WebView v, int code, String desc, String u) {
                if (!done[0]) {
                    cb.onPage(page[0], new ArrayList<JmClient.Item>(), true, desc);
                    finish(web, null, done, null, "");
                }
            }
        });
        step[0].run();
    }

    // ---------------- 收藏同步 ----------------

    public interface FavCb {
        void onFav(List<JmClient.Item> items, String note);
    }

    /** 页面里收集专辑卡片（不依赖具体 class，只要链接里有 /album/<数字>） */
    private static final String JS_COLLECT =
            "(function(){"
            + "var out=[],seen={};"
            + "var as=document.querySelectorAll('a[href*=\"/album/\"]');"
            + "for(var i=0;i<as.length;i++){"
            + " var a=as[i],h=a.getAttribute('href')||'',m=h.match(/\\/album\\/(\\d+)/);"
            + " if(!m)continue; var id=m[1]; if(seen[id])continue; seen[id]=1;"
            + " var box=a; for(var k=0;k<3;k++){ if(!box||!box.querySelector)break;"
            + "   if(box.querySelector('img')||box.querySelector('.video-title'))break;"
            + "   box=box.parentNode; }"
            + " if(!box||!box.querySelector)box=a;"
            + " var t=box.querySelector('.video-title');"
            + " var title=(t?t.innerText:(a.getAttribute('title')||a.innerText||'')).replace(/\\s+/g,' ').trim();"
            + " var img=box.querySelector('img');"
            + " var cover='';"
            + " if(img){var ks=['data-original','data-src','data-lazy-src','src'];"
            + "  for(var q=0;q<ks.length;q++){var v=img.getAttribute(ks[q])||'';"
            + "   if(!v)continue; if(v.indexOf('data:')===0)continue;"
            + "   if(v.indexOf('blank')>=0||v.indexOf('placeholder')>=0)continue;"
            + "   cover=v; break;}}"
            + " if(!cover){var ov=box.querySelector('.thumb-overlay img, .lazy, img');"
            + "  if(ov){cover=ov.getAttribute('data-original')||ov.getAttribute('data-src')||'';}}"
            + " if(cover&&cover.indexOf('//')===0)cover='https:'+cover;"
            + " out.push({id:id,title:title.slice(0,160),cover:cover});"
            + "}"
            + "var tm=(document.body.innerText||'').match(/(?:總數|总数)\\s*[:：]\\s*(\\d+)/);"
            + "var tot=tm?parseInt(tm[1],10):0;"
            + "return JSON.stringify({n:out.length,total:tot,"
            + " login:!!document.querySelector('input[type=password]'),"
            + " title:document.title,items:out.slice(0,400)});"
            + "})()";

    private static final String JS_SCROLL =
            "(function(){var y=0;for(var i=0;i<3;i++){window.scrollTo(0,document.body.scrollHeight);}"
            + "return 'ok';})()";

    /**
     * 用已登录的 WebView 打开收藏页，渲染完再取卡片；自动翻页（?page=N）直到没有新作品。
     *
     * @param maxPages 最多翻几页
     */
    public static void scrapeFav(final Activity act, final String url, final int maxPages,
            final FavCb cb) {
        final WebView web = new WebView(act);
        prepare(web);
        final FrameLayout host = (FrameLayout) act.findViewById(android.R.id.content);
        FrameLayout.LayoutParams tiny = new FrameLayout.LayoutParams(1, 1);
        tiny.topMargin = -200;
        try {
            host.addView(web, tiny);
        } catch (Throwable ignored) {
        }
        final boolean[] done = new boolean[]{false};
        final List<JmClient.Item> acc = new ArrayList<JmClient.Item>();
        final java.util.Set<String> seen = new java.util.HashSet<String>();
        final int[] page = new int[]{1};
        final int[] cycles = new int[]{0};
        final StringBuilder note = new StringBuilder();
        final int limit = Math.max(1, maxPages);

        final Runnable[] step = new Runnable[1];
        step[0] = new Runnable() {
            public void run() {
                if (done[0]) {
                    return;
                }
                if (page[0] > limit) {
                    finish(web, cb, done, acc, note.toString());
                    return;
                }
                String u = url;
                if (page[0] > 1) {
                    u = url + (url.contains("?") ? "&" : "?") + "page=" + page[0];
                }
                web.loadUrl(u);
            }
        };

        web.setWebViewClient(new WebViewClient() {
            public void onPageFinished(final WebView v, String u) {
                if (done[0]) {
                    return;
                }
                v.postDelayed(new Runnable() {
                    public void run() {
                        // 先滚到底触发懒加载，再收卡片
                        try {
                            v.evaluateJavascript(JS_SCROLL, null);
                        } catch (Throwable ignored) {
                        }
                        v.postDelayed(new Runnable() {
                            public void run() {
                                collectPage(v, cb, done, acc, seen, page, cycles, note,
                                        step, limit);
                            }
                        }, 700);
                    }
                }, 1400);
            }

            public void onReceivedError(WebView v, int code, String desc, String u) {
                note.append("网页错误：").append(desc).append("；");
                finish(web, cb, done, acc, note.toString());
            }
        });
        web.loadUrl(url);
        web.postDelayed(new Runnable() {
            public void run() {
                if (!done[0]) {
                    note.append("超时；");
                    finish(web, cb, done, acc, note.toString());
                }
            }
        }, 90000);
    }

    /** 收当前页的卡片，有新增就翻下一页 */
    private static void collectPage(final WebView web, final FavCb cb, final boolean[] done,
            final List<JmClient.Item> acc, final java.util.Set<String> seen,
            final int[] page, final int[] cycles, final StringBuilder note,
            final Runnable[] step, final int limit) {
        try {
            web.evaluateJavascript(JS_COLLECT, new android.webkit.ValueCallback<String>() {
                public void onReceiveValue(String value) {
                    try {
                        String json = unquoteJs(value);
                        JSONObject o = new JSONObject(json);
                        boolean login = o.optBoolean("login", false);
                        int siteTotal = o.optInt("total", 0);
                        String pageTitle = o.optString("title", "");
                        JSONArray arr = o.optJSONArray("items");
                        int add = 0;
                        if (arr != null) {
                            for (int i = 0; i < arr.length(); i++) {
                                JSONObject it = arr.optJSONObject(i);
                                if (it == null) {
                                    continue;
                                }
                                String id = it.optString("id", "");
                                if (id.length() == 0 || !seen.add(id)) {
                                    continue;
                                }
                                JmClient.Item x = new JmClient.Item();
                                x.id = id;
                                x.title = it.optString("title", "");
                                x.cover = it.optString("cover", "");
                                acc.add(x);
                                add++;
                            }
                        }
                        Dbg.log("fav page " + page[0] + " add=" + add + " total=" + acc.size()
                                + " title=" + pageTitle);
                        if (add > 0) {
                            // 同一页可能有无限滚动：再滚一轮收一批，收不到新东西才翻页
                            cycles[0]++;
                            Dbg.log("fav page " + page[0] + " cycle " + cycles[0]
                                    + " total=" + acc.size());
                            if (cycles[0] < 12) {
                                web.postDelayed(new Runnable() {
                                    public void run() {
                                        try {
                                            web.evaluateJavascript(JS_SCROLL, null);
                                        } catch (Throwable ignored) {
                                        }
                                        web.postDelayed(new Runnable() {
                                            public void run() {
                                                collectPage(web, cb, done, acc, seen, page,
                                                        cycles, note, step, limit);
                                            }
                                        }, 700);
                                    }
                                }, 300);
                                return;
                            }
                            cycles[0] = 0;
                            page[0]++;
                            step[0].run();
                            return;
                        }
                        if (siteTotal > 0 && acc.size() >= siteTotal) {
                            Dbg.log("fav reached site total " + siteTotal);
                            finish(web, cb, done, acc, note.toString());
                            return;
                        }
                        if (add == 0) {
                            if (acc.isEmpty()) {
                                note.append("第 1 页就没有卡片（标题：").append(pageTitle)
                                        .append(login ? " · 仍停在登录页" : "").append("）；");
                                finish(web, cb, done, acc, note.toString());
                                return;
                            }
                            // 这一页收完了（含无限滚动），去下一页；到上限就结束
                            if (page[0] >= limit) {
                                finish(web, cb, done, acc, note.toString());
                                return;
                            }
                            page[0]++;
                            cycles[0] = 0;
                            step[0].run();
                            return;
                        }
                    } catch (Exception e) {
                        note.append("解析失败：").append(e.getClass().getSimpleName()).append("；");
                        finish(web, cb, done, acc, note.toString());
                    }
                }
            });
        } catch (Throwable e) {
            note.append("JS 执行失败；");
            finish(web, cb, done, acc, note.toString());
        }
    }

    private static void finish(WebView web, FavCb cb, boolean[] done,
            List<JmClient.Item> items, String note) {
        if (done[0]) {
            return;
        }
        done[0] = true;
        try {
            ViewGroup p = (ViewGroup) web.getParent();
            if (p != null) {
                p.removeView(web);
            }
            web.loadUrl("about:blank");
            web.destroy();
        } catch (Throwable ignored) {
        }
        cb.onFav(items, note);
    }

    /** evaluateJavascript 返回的是 JSON 字符串字面量，先脱一层引号 */
    private static String unquoteJs(String v) {
        if (v == null) {
            return "";
        }
        String s = v.trim();
        if (s.startsWith("\"") && s.endsWith("\"") && s.length() > 1) {
            s = s.substring(1, s.length() - 1);
            s = s.replace("\\\"", "\"").replace("\\\\", "\\")
                    .replace("\\n", "\n").replace("\\/", "/");
        }
        return s;
    }

    private static TextView pill(Activity act, String text) {
        TextView tv = new TextView(act);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(11);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(Ui.rounded(Ui.CARD, 9, act));
        tv.setPadding(Ui.dp(act, 11), Ui.dp(act, 6), Ui.dp(act, 11), Ui.dp(act, 6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = Ui.dp(act, 6);
        tv.setLayoutParams(lp);
        return tv;
    }
}
