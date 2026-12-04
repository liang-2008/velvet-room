package com.yg.shelf;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.DialogInterface;
import android.content.ContentValues;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.widget.FrameLayout;
import android.util.LruCache;
import android.content.ClipData;
import android.view.DragEvent;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.view.Window;
import android.view.WindowManager;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 阅读器：竖向连续 / 横向翻页，控件自动隐现，进度条带小预览 */
public class ReaderActivity extends Activity {

    private Store store;
    private Book book;
    private List<String> pages;
    private int index;

    private boolean hz;
    private boolean rtl;
    private int dim;

    private int current = 1;
    private int screenW, screenH;

    private FrameLayout root;
    private FrameLayout pageBox;
    private com.ortiz.touch.TouchImageView single;
    private WebView vread;
    private LinearLayout topBar;
    private LinearLayout bottomBar;
    private FrameLayout previewBox;
    private ImageView previewImg;
    private TextView previewLabel;
    private TextView posLabel;
    private SeekBar seek;
    private SeekBar zoomSeek;
    private View dimView;

    private LruCache<Integer, Bitmap> bitmaps;
    private ExecutorService pool;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Runnable hideTask;

    private int[] pageW, pageH;
    private TextView modeBtn;
    private PdfRenderer pdfRenderer;
    private ParcelFileDescriptor pdfPfd;
    private FrameLayout editor;
    private GridView editorGrid;
    private BaseAdapter editorAdapter;
    private final List<Integer> editOrder = new ArrayList<Integer>();
    private float zoom = 1f;
    private float panX, panY, panStartX, panStartY, panBaseX, panBaseY;
    private float overscroll;
    private int rotation;
    private long lastMiddleTap;
    private Runnable pendingSingleTap;
    private boolean diagOn;
    private long lastTapTime;
    private ScaleGestureDetector scaleDetector;
    private boolean pdfWarned;
    private boolean zoomDirty;
    private float downX, downY;
    private long downT;
    private boolean moved;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = Store.get(this);
        Ui.applyTheme(store.lightTheme());
        index = getIntent().getIntExtra("index", -1);
        if (index < 0 || index >= store.books.size()) {
            finish();
            return;
        }
        book = store.books.get(index);
        if ("pdf".equals(book.kind)) {
            List<String> list2 = new ArrayList<String>();
            for (int k = 1; k <= book.pages; k++) {
                list2.add(String.valueOf(k));
            }
            pages = list2;
        } else {
            pages = store.seqOf(index);
        }
        if (pages.isEmpty()) {
            showEmpty();
            return;
        }

        SharedPreferences sp = getSharedPreferences("reading", MODE_PRIVATE);
        hz = "h".equals(sp.getString("dir", "v"));
        rtl = sp.getBoolean("rtl", false);
        dim = sp.getInt("dim", 0);
        rotation = sp.getInt("rotation", 0);
        diagOn = sp.getBoolean("diag", false);

        screenW = getResources().getDisplayMetrics().widthPixels;
        screenH = getResources().getDisplayMetrics().heightPixels;

        int maxKb = (int) (Runtime.getRuntime().maxMemory() / 1024 / 6);
        bitmaps = new LruCache<Integer, Bitmap>(maxKb) {
            @Override
            protected int sizeOf(Integer key, Bitmap value) {
                return Math.max(1, value.getByteCount() / 1024);
            }
        };
        pool = Executors.newFixedThreadPool(2);
        pageW = new int[pages.size() + 1];
        pageH = new int[pages.size() + 1];

        Dbg.log("reader open idx=" + index + " pages=" + pages.size()
                + " hz=" + hz + " rtl=" + rtl + " zoom=" + zoom);
        buildUi();
        applyDim();
        showPage(1, true);
        pool.execute(new Runnable() {
            public void run() {
                for (int k = 1; k <= pages.size(); k++) {
                    sizeOf(k);
                }
            }
        });
        int saved = store.progressOf(index);
        if (saved > 1 && saved <= pages.size()) {
            current = 1;
            go(saved);
        }
        showUi();
    }

    /** 转屏后矩阵是按旧宽高算的，必须重新铺一次页面，否则会像被拦腰截断 */
    @Override
    public void onConfigurationChanged(android.content.res.Configuration cfg) {
        super.onConfigurationChanged(cfg);
        screenW = getResources().getDisplayMetrics().widthPixels;
        screenH = getResources().getDisplayMetrics().heightPixels;
        ui.post(new Runnable() {
            public void run() {
                if (root == null) {
                    return;
                }
                resetZoom();
                panX = 0f;
                panY = 0f;
                overscroll = 0f;
                if (single != null) {
                    single.resetZoom();
                }
                applyZoom();
                setModeUi();
                showPage(current, true);
                if (!hz && vread != null) {
                    webJump(current);
                }
            }
        });
    }

    /** 目录里读不到图片时给个明确说明，而不是直接退出 */
    private void showEmpty() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Ui.BG);
        box.setPadding(Ui.dp(this, 24), Ui.dp(this, 80), Ui.dp(this, 24), Ui.dp(this, 24));

        TextView t = new TextView(this);
        t.setText("这一套读不到图片");
        t.setTextColor(Ui.TEXT);
        t.setTextSize(17);

        TextView d = new TextView(this);
        d.setText("目录：" + book.dir
                + "\n\n常见原因：没有授予「所有文件访问权限」，或这个文件夹里没有 jpg/png/webp。"
                + "\n\n索引里记的是 " + book.pages + " 页。");
        d.setTextColor(Ui.TEXT2);
        d.setTextSize(13);
        d.setPadding(0, Ui.dp(this, 12), 0, 0);

        TextView back = new TextView(this);
        back.setText("返回书架");
        back.setTextColor(Color.WHITE);
        back.setTextSize(15);
        back.setGravity(Gravity.CENTER);
        back.setBackground(Ui.rounded(Ui.ACCENT, 11, this));
        back.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                finish();
            }
        });
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = Ui.dp(this, 24);

        box.addView(t);
        box.addView(d);
        box.addView(back, blp);
        setContentView(box);
    }

    // ---------------- 界面 ----------------

    private void buildUi() {
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        pageBox = new FrameLayout(this);
        root.addView(pageBox, frame(1f));



        single = new com.ortiz.touch.TouchImageView(this);
        single.setBackgroundColor(Color.BLACK);
        single.setMaxZoom(3f);
        single.setScaleType(ImageView.ScaleType.FIT_CENTER);
        single.setVisibility(View.GONE);
        pageBox.addView(single, frame(1f));

        vread = buildWebReader();
        vread.setVisibility(View.GONE);
        pageBox.addView(vread, frame(1f));

        scaleDetector = new ScaleGestureDetector(this,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override
                    public boolean onScale(ScaleGestureDetector d) {
                        Dbg.log("onScale factor=" + d.getScaleFactor());
                        zoom = Math.max(1f, Math.min(3f, zoom * d.getScaleFactor()));
                        if (hz) {
                            clampPan();
                            applyZoom();
                        } else {
                            if (single != null) {
                                single.setZoom(zoom);
                            }
                        }
                        return true;
                    }

                    @Override
                    public void onScaleEnd(ScaleGestureDetector d) {
                        if (hz) {
                            if (zoom > 1.02f) {
                                bitmaps.remove(Integer.valueOf(current));
                                loadSingle(current);
                            }
                        } else {
                            if (single != null) {
                                single.setZoom(zoom);
                            }
                            if (zoomSeek != null) {
                                zoomSeek.setProgress(Math.round((zoom - 1f) / 0.25f));
                            }
                            diag(String.format(Locale.ROOT, "缩放 %.1f 倍", zoom));
                        }
                    }
                });

        dimView = new View(this);
        dimView.setBackgroundColor(Color.BLACK);
        dimView.setAlpha(dim / 100f);
        dimView.setClickable(false);
        root.addView(dimView, frame(1f));

        buildTopBar();
        buildBottomBar();

        setContentView(root);

        setModeUi();
    }

    private FrameLayout.LayoutParams frame(float weightIgnored) {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private WebView buildWebReader() {
        WebView web = new WebView(this);
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setBuiltInZoomControls(true);          // 捏合缩放交给浏览器内核
        ws.setDisplayZoomControls(false);
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        ws.setAllowFileAccess(false);
        ws.setAllowContentAccess(true);
        ws.setSupportZoom(true);
        web.setBackgroundColor(Color.BLACK);
        web.setVerticalScrollBarEnabled(false);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);

        StringBuilder html = new StringBuilder();
        html.append("<!doctype html><html><head><meta name=\"viewport\" ")
            .append("content=\"width=device-width,initial-scale=1,user-scalable=yes\">")
            .append("<style>html,body{margin:0;padding:0;background:#000}")
            .append("img{display:block;width:100%;height:auto;margin:0}</style></head><body>");
        for (int k = 1; k <= pages.size(); k++) {
            html.append("<img loading=\"lazy\" src=\"")
                .append(PageProvider.uriFor(index, k).toString())
                .append("\">");
        }
        html.append("<div id=\"end\" style=\"color:#5b636d;font:12px sans-serif;text-align:center;padding:16px\">")
            .append("共 ").append(pages.size()).append(" 页</div>")
            .append("<script>window.addEventListener('scroll',function(){")
            .append("var imgs=document.images,mid=window.scrollY+window.innerHeight/2,p=1;")
            .append("for(var i=0;i<imgs.length;i++){var t=imgs[i].offsetTop;if(mid>=t)p=i+1;}")
            .append("AndroidR.page(p);},{passive:true});</script>")
            .append("</body></html>");
        web.loadDataWithBaseURL(null, html.toString(), "text/html", "UTF-8", null);
        web.setOnTouchListener(new View.OnTouchListener() {
            private float sx, sy;
            private long st;

            public boolean onTouch(View v, MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    sx = e.getX();
                    sy = e.getY();
                    st = System.currentTimeMillis();
                } else if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                    if (Math.abs(e.getX() - sx) < Ui.dp(ReaderActivity.this, 12)
                            && Math.abs(e.getY() - sy) < Ui.dp(ReaderActivity.this, 12)
                            && System.currentTimeMillis() - st < 320) {
                        if (uiVisible()) {
                            hideUi();
                        } else {
                            showUi();
                        }
                    }
                }
                return false;   // 其余手势仍交给内核（滚动 / 缩放）
            }
        });
        web.addJavascriptInterface(new Object() {
            @android.webkit.JavascriptInterface
            public void page(final int p) {
                ui.post(new Runnable() {
                    public void run() {
                        if (p != current && p >= 1 && p <= pages.size()) {
                            current = p;
                            posLabel.setText(p + " / " + pages.size());
                            seek.setProgress(p - 1);
                            preload(p + 1);
                            store.setProgress(index, p);
                        }
                    }
                });
            }
        }, "AndroidR");
        return web;
    }

    /** 竖向：滚到第 n 页顶部 */
    private void webJump(int n) {
        if (vread == null || pages.isEmpty()) {
            return;
        }
        vread.evaluateJavascript(
                "var i=document.images[Math.max(0," + (n - 1) + ")];"
                        + "if(i){window.scrollTo(0,i.offsetTop);}", null);
    }

    private void webZoom(float z) {
        if (vread != null) {
            vread.evaluateJavascript(
                    "document.body.style.zoom='" + z + "';", null);
        }
    }

    private void buildTopBar() {
        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.VERTICAL);
        topBar.setBackground(Ui.rounded(Ui.alpha(Ui.BG, 0.94f), 20, this));
        topBar.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 8));

        // 第一行：返回 + 书名 + 设置
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setGravity(Gravity.CENTER_VERTICAL);

        ImageView back = Ui.iconButton(this, Ui.IC_BACK, 36, Ui.TEXT, false);
        back.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                finish();
            }
        });
        row1.addView(back);

        TextView title = new TextView(this);
        title.setText(book.title);
        title.setTextColor(Ui.TEXT);
        title.setTextSize(14);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        title.setPadding(Ui.dp(this, 6), 0, Ui.dp(this, 6), 0);
        title.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                showControls();
            }
        });
        row1.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView menu = new TextView(this);
        menu.setText("设置");
        menu.setTextColor(Ui.TEXT);
        menu.setTextSize(13);
        menu.setGravity(Gravity.CENTER);
        menu.setBackground(Ui.inset(this, 12));
        menu.setPadding(Ui.dp(this, 13), Ui.dp(this, 7), Ui.dp(this, 13), Ui.dp(this, 7));
        menu.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                showControls();
            }
        });
        row1.addView(menu);
        topBar.addView(row1);

        // 第二行：页码 + 翻页 + 模式
        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setGravity(Gravity.CENTER_VERTICAL);
        row2.setPadding(0, Ui.dp(this, 4), 0, 0);

        posLabel = new TextView(this);
        posLabel.setTextColor(Ui.ACCENT);
        posLabel.setTextSize(12);
        posLabel.setBackground(Ui.rounded(Ui.ACCENT_BG, 10, this));
        posLabel.setPadding(Ui.dp(this, 10), Ui.dp(this, 5), Ui.dp(this, 10), Ui.dp(this, 5));
        posLabel.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                showJumpDialog();
            }
        });
        row2.addView(posLabel);

        TextView jump = new TextView(this);
        jump.setText("跳页");
        jump.setTextColor(Ui.TEXT2);
        jump.setTextSize(12);
        jump.setPadding(Ui.dp(this, 10), Ui.dp(this, 5), Ui.dp(this, 10), Ui.dp(this, 5));
        jump.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                showJumpDialog();
            }
        });
        LinearLayout.LayoutParams jlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        jlp.leftMargin = Ui.dp(this, 4);
        row2.addView(jump, jlp);

        row2.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        ImageView prevBtn = Ui.iconButton(this, Ui.IC_BACK, 34, Ui.TEXT, false);
        prevBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                go(current - 1);
            }
        });
        row2.addView(prevBtn);

        ImageView nextBtn = Ui.iconButton(this, Ui.IC_BACK, 34, Ui.TEXT, false);
        nextBtn.setRotation(180f);
        nextBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                go(current + 1);
            }
        });
        row2.addView(nextBtn);

        modeBtn = new TextView(this);
        modeBtn.setTextColor(Ui.TEXT);
        modeBtn.setTextSize(12);
        modeBtn.setGravity(Gravity.CENTER);
        modeBtn.setBackground(Ui.inset(this, 11));
        modeBtn.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
        modeBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                toggleMode();
            }
        });
        updateModeBtn();
        LinearLayout.LayoutParams lpm = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lpm.leftMargin = Ui.dp(this, 6);
        row2.addView(modeBtn, lpm);
        topBar.addView(row2);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.TOP;
        lp.leftMargin = Ui.dp(this, 8);
        lp.rightMargin = Ui.dp(this, 8);
        lp.topMargin = Ui.dp(this, 8);
        root.addView(topBar, lp);
    }

    private void buildBottomBar() {
        bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBar.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 8));
        bottomBar.setBackground(Ui.rounded(Ui.alpha(Ui.BG, 0.94f), 20, this));

        previewBox = new FrameLayout(this);
        previewBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams lpv = new LinearLayout.LayoutParams(
                Ui.dp(this, 92), Ui.dp(this, 124));
        lpv.gravity = Gravity.CENTER_HORIZONTAL;
        lpv.bottomMargin = Ui.dp(this, 6);

        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setBackground(Ui.rounded(Color.parseColor("#0B0D10"), 12, this));
        previewImg = new ImageView(this);
        previewImg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        inner.addView(previewImg, new LinearLayout.LayoutParams(
                Ui.dp(this, 92), ViewGroup.LayoutParams.MATCH_PARENT));
        previewLabel = new TextView(this);
        previewLabel.setTextColor(Color.parseColor("#C3CAD2"));
        previewLabel.setTextSize(10);
        previewLabel.setGravity(Gravity.CENTER);
        previewLabel.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        inner.addView(previewLabel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        previewBox.addView(inner, new FrameLayout.LayoutParams(
                Ui.dp(this, 92), Ui.dp(this, 124)));

        seek = new SeekBar(this);
        seek.setMax(1);
        try {
            seek.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
            seek.setThumbTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
            seek.setProgressBackgroundTintList(
                    android.content.res.ColorStateList.valueOf(Ui.LINE));
        } catch (Throwable ignored) {
        }
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                if (!fromUser) {
                    return;
                }
                previewLabel.setText((progress + 1) + " / " + pages.size());
                previewBox.setVisibility(View.VISIBLE);
                loadPreview(progress + 1);
            }

            public void onStartTrackingTouch(SeekBar s) {
                showUi();
            }

            public void onStopTrackingTouch(SeekBar s) {
                go(s.getProgress() + 1);
                ui.postDelayed(new Runnable() {
                    public void run() {
                        previewBox.setVisibility(View.GONE);
                    }
                }, 450);
                showUi();
            }
        });

        bottomBar.addView(previewBox, lpv);
        bottomBar.addView(seek, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout zoomBar = new LinearLayout(this);
        zoomBar.setOrientation(LinearLayout.HORIZONTAL);
        zoomBar.setGravity(Gravity.CENTER_VERTICAL);

        TextView zoomOut = new TextView(this);
        zoomOut.setText("A−");
        zoomOut.setTextColor(Ui.TEXT);
        zoomOut.setTextSize(15);
        zoomOut.setGravity(Gravity.CENTER);
        zoomOut.setPadding(Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 4));
        zoomOut.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                setZoom(zoom - 0.25f);
            }
        });

        zoomSeek = new SeekBar(this);
        zoomSeek.setMax(8);          // 1.0 ~ 3.0，每档 0.25
        zoomSeek.setProgress(0);
        try {
            zoomSeek.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
            zoomSeek.setThumbTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
            zoomSeek.setProgressBackgroundTintList(
                    android.content.res.ColorStateList.valueOf(Ui.LINE));
        } catch (Throwable ignored) {
        }
        zoomSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (fromUser) {
                    setZoom(1f + p * 0.25f);
                }
            }

            public void onStartTrackingTouch(SeekBar s) {
                showUi();
            }

            public void onStopTrackingTouch(SeekBar s) {
            }
        });

        TextView zoomIn = new TextView(this);
        zoomIn.setText("A+");
        zoomIn.setTextColor(Ui.TEXT);
        zoomIn.setTextSize(15);
        zoomIn.setGravity(Gravity.CENTER);
        zoomIn.setPadding(Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 4));
        zoomIn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                setZoom(zoom + 0.25f);
            }
        });

        zoomBar.addView(zoomOut);
        zoomBar.addView(zoomSeek, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        zoomBar.addView(zoomIn);
        bottomBar.addView(zoomBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM;
        lp.leftMargin = Ui.dp(this, 8);
        lp.rightMargin = Ui.dp(this, 8);
        lp.bottomMargin = Ui.dp(this, 8);
        root.addView(bottomBar, lp);

        hideTask = new Runnable() {
            public void run() {
                hideUi();
            }
        };
    }

    private boolean uiVisible() {
        return topBar.getVisibility() == View.VISIBLE;
    }

    private void showUi() {
        Dbg.log("ui show");
        topBar.setVisibility(View.VISIBLE);
        bottomBar.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideTask);
        ui.postDelayed(hideTask, 3000);
    }

    private void hideUi() {
        Dbg.log("ui hide");
        ui.removeCallbacks(hideTask);
        topBar.setVisibility(View.GONE);
        bottomBar.setVisibility(View.GONE);
        previewBox.setVisibility(View.GONE);
    }

    /** 诊断模式：把识别到的手势用 toast 报出来，方便定位是哪一层没收到事件 */

    /** 诊断模式：把识别到的手势用 toast 报出来 */
    private void diag(String msg) {
        if (diagOn) {
            Ui.toast(this, msg);
        }
    }

    private void updateModeBtn() {
        if (modeBtn != null) {
            modeBtn.setText(hz ? "横向" : "竖向");
        }
    }

    /** 统一的缩放入口：底栏滑杆、A+/A− 都调用它，实际缩放交给 TouchImageView */
    private void setZoom(float z) {
        zoom = Math.max(1f, Math.min(3f, z));
        if (hz) {
            if (single != null) {
                single.setZoom(zoom);
            }
        } else {
            webZoom(zoom);
        }
        if (zoomSeek != null) {
            int p = Math.round((zoom - 1f) / 0.25f);
            if (zoomSeek.getProgress() != p) {
                zoomSeek.setProgress(p);
            }
        }
        diag("缩放 " + String.format(Locale.ROOT, "%.2f", zoom) + "x");
    }

    private void toggleMode() {
        hz = !hz;
        zoom = 1f;
        panX = 0f;
        panY = 0f;
        overscroll = 0f;
        applyZoom();
        savePref();
        setModeUi();
        updateModeBtn();
        showPage(current, true);
        if (hz) {
            loadSingle(current);
        }
        Ui.toast(this, hz ? "横向翻动" : "竖向滑动");
        showUi();
    }

    // ---------------- 翻页 ----------------

    private void setModeUi() {
        if (single != null) {
            single.setVisibility(hz ? View.VISIBLE : View.GONE);
        }
        if (vread != null) {
            vread.setVisibility(hz ? View.GONE : View.VISIBLE);
            if (!hz) {
                webJump(current);
            }
        }
    }

    private void showPage(int n, boolean force) {
        if (n < 1) {
            n = 1;
        }
        if (n > pages.size()) {
            n = pages.size();
        }
        current = n;
        seek.setMax(pages.size() - 1);
        posLabel.setText(n + " / " + pages.size());
        seek.setProgress(n - 1);
        if (hz) {
            loadSingle(n);
        } else {
            webJump(n);
        }
    }

    private void go(int n) {
        if (n < 1) {
            n = 1;
        }
        if (n > pages.size()) {
            n = pages.size();
        }
        current = n;
        if (hz) {
            loadSingle(n);
        } else {
            webJump(n);
        }
        preload(n + 1);
        posLabel.setText(n + " / " + pages.size());
        seek.setProgress(n - 1);
    }

    private void setCurrent(int n, boolean fromScroll) {
        if (n < 1 || n > pages.size() || n == current) {
            return;
        }
        current = n;
        posLabel.setText(n + " / " + pages.size());
        seek.setProgress(n - 1);
        preload(n + 1);
    }

    private void preload(int n) {
        if (n < 1 || n > pages.size() || bitmaps.get(n) != null) {
            return;
        }
        final int nn = n;
        pool.execute(new Runnable() {
            public void run() {
                final Bitmap bm = decode(nn);
                if (bm != null) {
                    ui.post(new Runnable() {
                        public void run() {
                            bitmaps.put(nn, bm);
                        }
                    });
                }
            }
        });
    }

    private boolean downInBars;
    private long lastZoomNotify;

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (!hz) {
            return super.dispatchTouchEvent(ev);   // 竖向由 WebView 内核处理
        }
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            downX = ev.getX();
            downY = ev.getY();
            downT = System.currentTimeMillis();
            moved = false;
            downInBars = inBars(ev);
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (Math.abs(ev.getX() - downX) > Ui.dp(this, 12)
                    || Math.abs(ev.getY() - downY) > Ui.dp(this, 12)) {
                moved = true;
            }
        } else if (action == MotionEvent.ACTION_UP) {
            if (downInBars) {
                return super.dispatchTouchEvent(ev);
            }
            boolean zoomed = single != null && single.isZoomed();
            float dx = ev.getX() - downX;
            float dy = ev.getY() - downY;
            long dt = System.currentTimeMillis() - downT;
            float w = getWindow().getDecorView().getWidth();
            float x = ev.getX();
            if (!moved && dt < 320) {
                handleTapAt(x, w);
                return true;
            }
            if (zoomed) {
                return super.dispatchTouchEvent(ev);   // 放大时拖动交给库，不翻页
            }
            if (hz) {
                if (Math.abs(dx) > Ui.dp(this, 44) && Math.abs(dx) > Math.abs(dy) * 1.4f) {
                    boolean next = dx < 0;
                    if (rtl) {
                        next = !next;
                    }
                    go(current + (next ? 1 : -1));
                    return true;
                }
            } else {
                if (Math.abs(dy) > Ui.dp(this, 44) && Math.abs(dy) > Math.abs(dx) * 1.4f) {
                    go(current + (dy < 0 ? 1 : -1));
                    return true;
                }
            }
        }
        return super.dispatchTouchEvent(ev);
    }

    /**
     * 点击分区：
     * 左右两侧 → 立刻翻页；
     * 中间单击 → 300ms 后显隐控件；中间快速双击 → 放大 / 还原。
     */
    private void handleTapAt(float x, float w) {
        boolean middle = x >= w * 0.38f && x <= w * 0.62f;
        if (!middle) {
            boolean leftSide = x < w * 0.5f;
            boolean next = rtl ? leftSide : !leftSide;   // 右→左阅读：点左边=下一页
            go(current + (next ? 1 : -1));
            return;
        }
        if (pendingSingleTap == null) {
            pendingSingleTap = new Runnable() {
                public void run() {
                    if (uiVisible()) {
                        hideUi();
                    } else {
                        showUi();
                    }
                }
            };
        }
        long now = System.currentTimeMillis();
        if (now - lastMiddleTap < 280) {
            // 双击：取消等待中的单击，切换放大
            lastMiddleTap = 0;
            ui.removeCallbacks(pendingSingleTap);
            if (zoom > 1.02f) {
                setZoom(1f);
                Ui.toast(this, "已还原大小");
            } else {
                setZoom(2f);
                Ui.toast(this, "放大 2 倍");
            }
            return;
        }
        lastMiddleTap = now;
        ui.removeCallbacks(pendingSingleTap);
        ui.postDelayed(pendingSingleTap, 300);
    }

    /** 手指是否落在顶栏/底栏上（这些区域不参与翻页判定） */
    private class PageView extends ImageView {
        private float sx, sy;
        private long st, lastTap;

        PageView(android.content.Context c) {
            super(c);
            setScaleType(ImageView.ScaleType.FIT_CENTER);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (scaleDetector != null) {
                scaleDetector.onTouchEvent(e);
            }
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    sx = e.getX();
                    sy = e.getY();
                    st = System.currentTimeMillis();
                    panStartX = sx;
                    panStartY = sy;
                    panBaseX = panX;
                    panBaseY = panY;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (e.getPointerCount() > 1) {
                        return true;
                    }
                    if (zoom > 1.02f) {
                        float dx = e.getX() - sx;
                        float dy = e.getY() - sy;
                        if (Math.abs(dx) > Math.abs(dy)) {
                            float want = panBaseX + dx;
                            float mx = maxPanX();
                            if (want > mx) {
                                overscroll = want - mx;
                                panX = mx + overscroll * 0.32f;
                            } else if (want < -mx) {
                                overscroll = want + mx;
                                panX = -mx + overscroll * 0.32f;
                            } else {
                                overscroll = 0f;
                                panX = want;
                            }
                            applyZoom();
                        }
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    float dx = e.getX() - sx;
                    float dy = e.getY() - sy;
                    long dt = System.currentTimeMillis() - st;
                    boolean moved = Math.abs(dx) > Ui.dp(ReaderActivity.this, 12)
                            || Math.abs(dy) > Ui.dp(ReaderActivity.this, 12);
                    if (!moved && dt < 350) {
                        diag("点击 x=" + Math.round(e.getX()) + "/" + getWidth());
                        tapAt(e.getX());
                    } else if (zoom > 1.02f) {
                        if (Math.abs(overscroll) > Ui.dp(ReaderActivity.this, 80)) {
                            boolean prev = overscroll > 0;
                            if (rtl) {
                                prev = !prev;
                            }
                            overscroll = 0f;
                            panX = 0f;
                            panY = 0f;
                            applyZoom();
                            go(current + (prev ? -1 : 1));
                        } else {
                            overscroll = 0f;
                            clampPan();
                            applyZoom();
                        }
                    } else if (Math.abs(dx) > Ui.dp(ReaderActivity.this, 44)
                            && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                        diag("横滑 dx=" + Math.round(dx));
                        boolean next = dx < 0;
                        if (rtl) {
                            next = !next;
                        }
                        go(current + (next ? 1 : -1));
                    }
                    return true;
                default:
                    return true;
            }
        }

        private void tapAt(float x) {
            Dbg.log("PageView tap x=" + Math.round(x) + " w=" + getWidth());
            float w = getWidth();
            boolean middle = x >= w * 0.38f && x <= w * 0.62f;
            long now = System.currentTimeMillis();
            if (middle) {
                boolean dbl = now - lastTap < 300;
                lastTap = now;
                if (dbl) {
                    diag("双击");
                    if (zoom > 1.02f) {
                        resetZoom();
                    } else {
                        zoom = 2f;
                        clampPan();
                        applyZoom();
                    }
                } else if (uiVisible()) {
                    hideUi();
                } else {
                    showUi();
                }
            } else {
                lastTap = 0;
                boolean leftIsNext = rtl;
                if (x < w * 0.38f) {
                    go(current + (leftIsNext ? 1 : -1));
                } else {
                    go(current + (leftIsNext ? -1 : 1));
                }
                clampPan();
                applyZoom();
            }
        }
    }

    private boolean inBars(MotionEvent ev) {
        if (editor != null && editor.getVisibility() == View.VISIBLE) {
            return true;
        }
        float x = ev.getRawX(), y = ev.getRawY();
        return over(topBar, x, y) || over(bottomBar, x, y);
    }

    private boolean over(View v, float x, float y) {
        if (v == null || v.getVisibility() != View.VISIBLE || v.getWidth() == 0) {
            return false;
        }
        int[] loc = new int[2];
        v.getLocationOnScreen(loc);
        return x >= loc[0] && x <= loc[0] + v.getWidth()
                && y >= loc[1] && y <= loc[1] + v.getHeight();
    }

    private float maxPanX() {
        return Math.max(0f, (zoom - 1f) * screenW / 2f);
    }

    private float maxPanY() {
        return Math.max(0f, (zoom - 1f) * screenH / 2f);
    }

    private void clampPan() {
        float mx = maxPanX(), my = maxPanY();
        panX = Math.max(-mx, Math.min(mx, panX));
        panY = Math.max(-my, Math.min(my, panY));
    }

    /** 缩放与平移都作用在当前显示的整层上 */
    private void applyZoom() {
        if (!hz) {
            return;
        }
        View v = single;
        if (v == null || v.getWidth() == 0) {
            return;
        }
        v.setPivotX(v.getWidth() / 2f);
        v.setPivotY(v.getHeight() / 2f);
        v.setRotation(rotation);
        float base = 1f;
        if (rotation == 90 || rotation == 270) {
            base = Math.min((float) screenW / screenH, (float) screenH / screenW);
        }
        v.setScaleX(zoom * base);
        v.setScaleY(zoom * base);
        v.setTranslationX(panX);
        v.setTranslationY(panY);
    }

    private void resetZoom() {
        zoom = 1f;
        if (single != null) {
            single.resetZoom();
        }
    }



    /** 缩放与平移都作用在当前显示的整层上 */


    private void loadSingle(final int n) {
        if (zoom < 1.02f) {
            panX = 0f;
            panY = 0f;
        }
        Bitmap mem = bitmaps.get(n);
        if (mem != null) {
            single.setImageBitmap(mem);
            applyZoom();
            return;
        }
        single.setImageDrawable(null);
        pool.execute(new Runnable() {
            public void run() {
                final Bitmap bm = decode(n);
                ui.post(new Runnable() {
                    public void run() {
                        if (current != n || bm == null) {
                            return;
                        }
                        bitmaps.put(n, bm);
                        single.setImageBitmap(bm);
                        applyZoom();
                    }
                });
            }
        });
    }

    /** 自绘竖向视图要图时触发异步解码 */
    private void requestDecode(final int n) {
        if (n < 1 || n > pages.size()) {
            return;
        }
        pool.execute(new Runnable() {
            public void run() {
                final Bitmap bm = decode(n);
                if (bm == null) {
                    return;
                }
                ui.post(new Runnable() {
                    public void run() {
                        bitmaps.put(Integer.valueOf(n), bm);
                        if (single != null) {
                            single.invalidate();
                        }
                        if (vread != null) {
                            vread.invalidate();
                        }
                    }
                });
            }
        });
    }

    private void loadPreview(final int n) {
        pool.execute(new Runnable() {
            public void run() {
                File f = store.miniFile(index, n);
                Bitmap bm = null;
                if (f != null) {
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inPreferredConfig = Bitmap.Config.RGB_565;
                    o.inSampleSize = 1;
                    bm = BitmapFactory.decodeFile(f.getPath(), o);
                }
                final Bitmap fb = bm;
                ui.post(new Runnable() {
                    public void run() {
                        if (fb != null) {
                            previewImg.setImageBitmap(fb);
                        }
                    }
                });
            }
        });
    }

    private boolean isPdf() {
        return book != null && "pdf".equals(book.kind);
    }

    private synchronized Bitmap decodePdf(int n) {
        try {
            if (pdfRenderer == null) {
                pdfPfd = ParcelFileDescriptor.open(
                        new File(book.dir), ParcelFileDescriptor.MODE_READ_ONLY);
                pdfRenderer = new PdfRenderer(pdfPfd);
            }
            if (n < 1 || n > pdfRenderer.getPageCount()) {
                return null;
            }
            PdfRenderer.Page page = pdfRenderer.openPage(n - 1);
            int pw = Math.max(1, page.getWidth());
            int ph = Math.max(1, page.getHeight());
            int w = Math.max(480, screenW);
            int h = Math.max(1, Math.min(6000, Math.round((float) ph / pw * w)));
            Bitmap bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            bm.eraseColor(Color.WHITE);
            page.render(bm, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            page.close();
            return bm;
        } catch (SecurityException se) {
            warnPdf();
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    private void warnPdf() {
        if (pdfWarned) {
            return;
        }
        pdfWarned = true;
        ui.post(new Runnable() {
            public void run() {
                Ui.toast(ReaderActivity.this, "这个 PDF 有密码保护，系统渲染器打不开");
            }
        });
    }

    private Bitmap decode(int n) {
        if (bitmaps.get(n) != null) {
            return bitmaps.get(n);
        }
        if (isPdf()) {
            return decodePdf(n);
        }
        File f = store.imageFile(index, n);
        if (f == null) {
            return null;
        }
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), bounds);
        if (bounds.outWidth <= 0) {
            return null;
        }
        int targetW = (int) (screenW * Math.max(1f, zoom));
        int sample = 1;
        while (bounds.outWidth / (sample * 2) >= targetW) {
            sample *= 2;
        }
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = sample;
        o.inPreferredConfig = Bitmap.Config.RGB_565;
        return BitmapFactory.decodeFile(f.getPath(), o);
    }

    private int[] sizeOf(int n) {
        if (pageW[n] > 0) {
            return new int[]{pageW[n], pageH[n]};
        }
        if (isPdf()) {
            try {
                if (pdfRenderer == null) {
                    pdfPfd = ParcelFileDescriptor.open(
                            new File(book.dir), ParcelFileDescriptor.MODE_READ_ONLY);
                    pdfRenderer = new PdfRenderer(pdfPfd);
                }
            } catch (Throwable ignored) {
            }
        }
        if (isPdf()) {
            try {
                PdfRenderer.Page page = pdfRenderer.openPage(n - 1);
                pageW[n] = Math.max(1, page.getWidth());
                pageH[n] = Math.max(1, page.getHeight());
                page.close();
            } catch (Throwable t) {
                pageW[n] = 1000;
                pageH[n] = 1414;
            }
            return new int[]{pageW[n], pageH[n]};
        }
        File f = store.imageFile(index, n);
        int w = screenW, h = screenW * 3 / 2;
        if (f != null) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            if (o.outWidth > 0 && o.outHeight > 0) {
                w = o.outWidth;
                h = o.outHeight;
            }
        }
        pageW[n] = w;
        pageH[n] = h;
        return new int[]{w, h};
    }

    // ---------------- 竖向列表 ----------------

    private final BaseAdapter rowAdapter = new BaseAdapter() {
        public int getCount() {
            return pages.size();
        }

        public Object getItem(int position) {
            return Integer.valueOf(position + 1);
        }

        public long getItemId(int position) {
            return position;
        }

        public View getView(int position, View convertView, ViewGroup parent) {
            final int n = position + 1;
            FrameLayout row;
            ImageView iv;
            if (convertView == null) {
                row = new FrameLayout(ReaderActivity.this);
                iv = new ImageView(ReaderActivity.this);
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                iv.setBackgroundColor(Color.BLACK);
                row.addView(iv, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                row.setTag(iv);
            } else {
                row = (FrameLayout) convertView;
                iv = (ImageView) row.getTag();
            }
            int[] wh = sizeOf(n);
            float z = hz ? 1f : zoom;
            int rowH = Math.max(Ui.dp(ReaderActivity.this, 200),
                    (int) ((float) (screenW * z) * wh[1] / wh[0]));
            row.setLayoutParams(new AbsListView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, rowH));

            iv.setTag(Integer.valueOf(n));
            Bitmap mem = bitmaps.get(n);
            if (mem != null) {
                iv.setImageBitmap(mem);
            } else {
                iv.setImageDrawable(null);
                final ImageView target = iv;
                pool.execute(new Runnable() {
                    public void run() {
                        final Bitmap bm = decode(n);
                        ui.post(new Runnable() {
                            public void run() {
                                if (bm == null) {
                                    return;
                                }
                                bitmaps.put(n, bm);
                                if (target.getTag() != null
                                        && ((Integer) target.getTag()).intValue() == n) {
                                    target.setImageBitmap(bm);
                                }
                            }
                        });
                    }
                });
            }
            return row;
        }
    };

    // ---------------- 亮度 ----------------

    private void applyDim() {
        dimView.setAlpha(dim / 100f);
    }

    private void savePref() {
        getSharedPreferences("reading", MODE_PRIVATE).edit()
                .putString("dir", hz ? "h" : "v")
                .putBoolean("rtl", rtl)
                .putInt("dim", dim)
                .putInt("rotation", rotation)
                .putBoolean("diag", diagOn)
                .apply();
    }

    // ---------------- 菜单 ----------------

    private void showControls() {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.rounded(Ui.SURFACE, 18, this));
        box.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 22));

        TextView title = new TextView(this);
        title.setText(book.title);
        title.setTextColor(Ui.TEXT);
        title.setTextSize(15);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(title);

        box.addView(sectionLabel("阅读方式"));
        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView vBtn = bigChoice("竖向滑动", !hz);
        TextView hBtn = bigChoice("横向翻动", hz);
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, Ui.dp(this, 52), 1f);
        half.rightMargin = Ui.dp(this, 8);
        modeRow.addView(vBtn, half);
        modeRow.addView(hBtn, new LinearLayout.LayoutParams(0, Ui.dp(this, 52), 1f));
        box.addView(modeRow);

        vBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (hz) {
                    hz = false;
                    savePref();
                    setModeUi();
                    showPage(current, true);
                }
                dlg.dismiss();
            }
        });
        hBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!hz) {
                    hz = true;
                    savePref();
                    setModeUi();
                    loadSingle(current);
                }
                dlg.dismiss();
            }
        });

        box.addView(sectionLabel("翻页方向"));
        LinearLayout dirRow = new LinearLayout(this);
        dirRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView ltrBtn = bigChoice("左 → 右", !rtl);
        TextView rtlBtn = bigChoice("右 → 左（日漫）", rtl);
        LinearLayout.LayoutParams half2 = new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1f);
        half2.rightMargin = Ui.dp(this, 8);
        dirRow.addView(ltrBtn, half2);
        dirRow.addView(rtlBtn, new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1f));
        box.addView(dirRow);

        ltrBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                rtl = false;
                savePref();
                Ui.toast(ReaderActivity.this, "从左往右");
                dlg.dismiss();
            }
        });
        rtlBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                rtl = true;
                savePref();
                Ui.toast(ReaderActivity.this, "从右往左");
                dlg.dismiss();
            }
        });

        box.addView(sectionLabel("画面方向（横图竖着看不满时转 90°）"));
        LinearLayout rotRow = new LinearLayout(this);
        rotRow.setOrientation(LinearLayout.HORIZONTAL);
        final int[] degs = {0, 90, 180, 270};
        final String[] labels = {"0°", "90°", "180°", "270°"};
        final TextView[] rotBtns = new TextView[4];
        for (int k = 0; k < 4; k++) {
            final int deg = degs[k];
            TextView b = bigChoice(labels[k], rotation == deg);
            b.setTextSize(13);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(this, 44), 1f);
            if (k < 3) {
                lp.rightMargin = Ui.dp(this, 6);
            }
            rotBtns[k] = b;
            rotRow.addView(b, lp);
            b.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    rotation = deg;
                    if (deg != 0 && !hz) {
                        hz = true;
                        setModeUi();
                        savePref();
                    }
                    savePref();
                    for (int j = 0; j < 4; j++) {
                        rotBtns[j].setBackground(Ui.rounded(degs[j] == rotation
                                ? Ui.ACCENT : Ui.CARD2, 12, ReaderActivity.this));
                        rotBtns[j].setTextColor(degs[j] == rotation ? Color.WHITE : Ui.TEXT);
                    }
                    applyZoom();
                    if (hz) {
                        loadSingle(current);
                    }
                    Ui.toast(ReaderActivity.this, "画面方向 " + deg + "°");
                }
            });
        }
        box.addView(rotRow);

        box.addView(sectionLabel("缩放（竖着滑动也能用）"));
        LinearLayout zoomRow = new LinearLayout(this);
        zoomRow.setOrientation(LinearLayout.HORIZONTAL);
        final float[] zs = {1f, 1.5f, 2f, 2.5f, 3f};
        final String[] zl = {"1x", "1.5x", "2x", "2.5x", "3x"};
        for (int k = 0; k < zs.length; k++) {
            final float z = zs[k];
            TextView b = bigChoice(zl[k], Math.abs(zoom - z) < 0.05f);
            b.setTextSize(12);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(this, 42), 1f);
            if (k < zs.length - 1) {
                lp.rightMargin = Ui.dp(this, 4);
            }
            zoomRow.addView(b, lp);
            b.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    zoom = z;
                    panX = 0f;
                    panY = 0f;
                    applyZoom();
                    if (hz) {
                        bitmaps.remove(Integer.valueOf(current));
                        loadSingle(current);
                    } else if (single != null) {
                        single.setZoom(z);
                    }
                    Ui.toast(ReaderActivity.this, "缩放 " + z + "x");
                }
            });
        }
        box.addView(zoomRow, actionLp(6));

        box.addView(sectionLabel("诊断"));
        TextView diagBtn = bigAction(diagOn ? "手势提示：开（点此关闭）" : "手势提示：关（点此开启）");
        diagBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                diagOn = !diagOn;
                savePref();
                dlg.dismiss();
                Ui.toast(ReaderActivity.this, diagOn ? "手势提示已开启" : "手势提示已关闭");
            }
        });
        box.addView(diagBtn, actionLp(6));

        box.addView(sectionLabel("亮度（压暗）"));
        SeekBar bar = new SeekBar(this);
        bar.setMax(70);
        bar.setProgress(dim);
        box.addView(bar);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                dim = p;
                applyDim();
            }

            public void onStartTrackingTouch(SeekBar s) {
            }

            public void onStopTrackingTouch(SeekBar s) {
                savePref();
            }
        });

        TextView dragOrderBtn = bigAction("拖动调整页序…");
        TextView orderBtn = bigAction("页面顺序…");
        TextView jumpBtn = bigAction("跳转到指定页…");
        TextView saveBtn = bigAction("保存本页图片（第 " + current + " 页）");

        box.addView(dragOrderBtn, actionLp(12));
        box.addView(orderBtn, actionLp(8));
        box.addView(jumpBtn, actionLp(8));
        box.addView(saveBtn, actionLp(8));

        dragOrderBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dlg.dismiss();
                openPageEditor();
            }
        });
        orderBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dlg.dismiss();
                showOrderDialog();
            }
        });
        jumpBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dlg.dismiss();
                showJumpDialog();
            }
        });
        saveBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                final int page = current;
                dlg.dismiss();
                new AlertDialog.Builder(ReaderActivity.this)
                        .setTitle("保存第 " + page + " 页到")
                        .setItems(new String[]{"相册（Pictures/天鹅绒房间）",
                                "Download/天鹅绒房间"}, new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface dd, int which) {
                                savePage(page, which == 1);
                            }
                        })
                        .setNegativeButton("取消", null)
                        .show();
            }
        });

        dlg.setContentView(box);
        dlg.setOnDismissListener(new DialogInterface.OnDismissListener() {
            public void onDismiss(DialogInterface d) {
                showUi();
            }
        });
        dlg.show();
        Window win = dlg.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            win.setGravity(Gravity.BOTTOM);
            win.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams attrs = win.getAttributes();
            attrs.dimAmount = 0.45f;
            win.setAttributes(attrs);
        }
    }

    private TextView sectionLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Ui.TEXT3);
        tv.setTextSize(11);
        tv.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 6));
        return tv;
    }

    private TextView bigChoice(String text, boolean on) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(15);
        tv.setGravity(Gravity.CENTER);
        tv.setTextColor(on ? Color.WHITE : Ui.TEXT);
        tv.setBackground(Ui.rounded(on ? Ui.ACCENT : Ui.CARD2, 12, this));
        return tv;
    }

    private TextView bigAction(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(15);
        tv.setGravity(Gravity.CENTER);
        tv.setTextColor(Ui.TEXT);
        tv.setBackground(Ui.rounded(Ui.CARD2, 12, this));
        return tv;
    }

    private LinearLayout.LayoutParams actionLp(int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 52));
        lp.topMargin = Ui.dp(this, topDp);
        return lp;
    }

    /** 整页缩略图网格，长按拖动，保存为固定页序 */
    private void openPageEditor() {
        if (isPdf()) {
            Ui.toast(this, "PDF 暂不支持拖动页序");
            return;
        }
        if (pages.isEmpty()) {
            return;
        }
        editOrder.clear();
        for (int k = 1; k <= pages.size(); k++) {
            editOrder.add(Integer.valueOf(k));
        }
        if (editor == null) {
            editor = buildEditor();
        }
        editorAdapter.notifyDataSetChanged();
        editor.setVisibility(View.VISIBLE);
        hideUi();
    }

    private FrameLayout buildEditor() {
        FrameLayout overlay = new FrameLayout(this);
        overlay.setBackgroundColor(Color.parseColor("#08090B"));

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 8));

        TextView cancel = new TextView(this);
        cancel.setText("取消");
        cancel.setTextColor(Ui.TEXT2);
        cancel.setTextSize(15);
        cancel.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6));
        cancel.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                editor.setVisibility(View.GONE);
                showUi();
            }
        });

        TextView label = new TextView(this);
        label.setText("长按缩略图拖动");
        label.setTextColor(Ui.TEXT2);
        label.setTextSize(13);
        label.setGravity(Gravity.CENTER);

        TextView save = new TextView(this);
        save.setText("保存");
        save.setTextColor(Color.WHITE);
        save.setTextSize(15);
        save.setBackground(Ui.rounded(Ui.ACCENT, 10, this));
        save.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8));
        save.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                store.setManualOrder(index, editOrder);
                pages = store.seqOf(index);
                current = 1;
                bitmaps.evictAll();
                if (single != null) {
                    single.invalidate();
                }
                showPage(1, true);
                if (hz) {
                    loadSingle(1);
                }
                editor.setVisibility(View.GONE);
                showUi();
                Ui.toast(ReaderActivity.this, "页序已保存");
            }
        });

        bar.addView(cancel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        bar.addView(label, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        bar.addView(save);
        box.addView(bar);

        editorGrid = new GridView(this);
        editorGrid.setNumColumns(4);
        editorGrid.setHorizontalSpacing(Ui.dp(this, 4));
        editorGrid.setVerticalSpacing(Ui.dp(this, 4));
        editorGrid.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 8), Ui.dp(this, 24));
        editorGrid.setClipToPadding(false);
        editorGrid.setBackgroundColor(Color.parseColor("#08090B"));

        editorAdapter = new BaseAdapter() {
            public int getCount() {
                return editOrder.size();
            }

            public Object getItem(int position) {
                return editOrder.get(position);
            }

            public long getItemId(int position) {
                return position;
            }

            public View getView(int position, View convertView, ViewGroup parent) {
                final int pageNo = editOrder.get(position).intValue();
                FrameLayout cell;
                ImageView iv;
                TextView num;
                if (convertView == null) {
                    cell = new FrameLayout(ReaderActivity.this);
                    iv = new ImageView(ReaderActivity.this);
                    iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    iv.setBackgroundColor(Ui.CARD2);
                    cell.addView(iv, new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                    num = new TextView(ReaderActivity.this);
                    num.setTextColor(Color.parseColor("#101010"));
                    num.setTextSize(10);
                    num.setBackgroundColor(Color.parseColor("#D9FFFFFF"));
                    cell.addView(num, new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                    cell.setTag(new Object[]{iv, num});
                } else {
                    cell = (FrameLayout) convertView;
                    Object[] tags = (Object[]) cell.getTag();
                    iv = (ImageView) tags[0];
                    num = (TextView) tags[1];
                }
                num.setText(String.valueOf(position + 1));
                iv.setTag(Integer.valueOf(pageNo));
                final ImageView target = iv;
                pool.execute(new Runnable() {
                    public void run() {
                        File f = store.miniFile(index, pageNo);
                        Bitmap bm = null;
                        if (f != null) {
                            BitmapFactory.Options o = new BitmapFactory.Options();
                            o.inPreferredConfig = Bitmap.Config.RGB_565;
                            bm = BitmapFactory.decodeFile(f.getPath(), o);
                        }
                        final Bitmap fb = bm;
                        ui.post(new Runnable() {
                            public void run() {
                                if (fb != null && target.getTag() != null
                                        && ((Integer) target.getTag()).intValue() == pageNo) {
                                    target.setImageBitmap(fb);
                                }
                            }
                        });
                    }
                });
                return cell;
            }
        };
        editorGrid.setAdapter(editorAdapter);

        editorGrid.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            public boolean onItemLongClick(AdapterView<?> p, View v, int position, long id) {
                ClipData data = ClipData.newPlainText("pos", String.valueOf(position));
                View.DragShadowBuilder shadow = new View.DragShadowBuilder(v);
                v.startDragAndDrop(data, shadow, Integer.valueOf(position), 0);
                return true;
            }
        });
        editorGrid.setOnDragListener(new View.OnDragListener() {
            public boolean onDrag(View v, DragEvent ev) {
                if (ev.getAction() == DragEvent.ACTION_DROP) {
                    Object local = ev.getLocalState();
                    if (!(local instanceof Integer)) {
                        return true;
                    }
                    int from = ((Integer) local).intValue();
                    int to = editorGrid.pointToPosition((int) ev.getX(), (int) ev.getY());
                    if (from >= 0 && from < editOrder.size() && to >= 0 && to < editOrder.size()
                            && from != to) {
                        Integer moved = editOrder.remove(from);
                        editOrder.add(to, moved);
                        editorAdapter.notifyDataSetChanged();
                    }
                    return true;
                }
                return true;
            }
        });

        box.addView(editorGrid, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        overlay.addView(box, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlay.setVisibility(View.GONE);
        root.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return overlay;
    }

    private void showOrderDialog() {
        final String[] items = {"文件名 ↑", "文件名 ↓", "时间 ↑", "时间 ↓", "恢复默认", "固化当前顺序"};
        new AlertDialog.Builder(this).setTitle("页面顺序")
                .setItems(items, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        if (which == 0) {
                            store.setSort(index, "name", false);
                        } else if (which == 1) {
                            store.setSort(index, "name", true);
                        } else if (which == 2) {
                            store.setSort(index, "mtime", false);
                        } else if (which == 3) {
                            store.setSort(index, "mtime", true);
                        } else if (which == 4) {
                            store.resetSort(index);
                        } else {
                            store.freezeOrder(index);
                        }
                        if (!isPdf()) {
                            pages = store.seqOf(index);
                            current = 1;
                            bitmaps.evictAll();
                            if (single != null) {
                                single.invalidate();
                            }
                            showPage(1, true);
                            if (hz) {
                                loadSingle(1);
                            }
                        }
                        Ui.toast(ReaderActivity.this, "顺序已更新");
                    }
                }).show();
    }

    private void showJumpDialog() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setText(String.valueOf(current));
        LinearLayout box = new LinearLayout(this);
        box.setPadding(Ui.dp(this, 18), Ui.dp(this, 10), Ui.dp(this, 18), 0);
        box.addView(input);
        new AlertDialog.Builder(this)
                .setTitle("跳到第几页（共 " + pages.size() + " 页）")
                .setView(box)
                .setPositiveButton("跳转", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        try {
                            go(Integer.parseInt(input.getText().toString().trim()));
                        } catch (Exception ignored) {
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void savePage(int n) {
        savePage(n, false);
    }

    /** toDownload=true 写 /sdcard/Download/天鹅绒房间，否则进相册 */
    private void savePage(int n, boolean toDownload) {
        if (isPdf()) {
            Bitmap bm = decodePdf(n);
            if (bm == null) {
                Ui.toast(this, "这一页读不到");
                return;
            }
            try {
                String name = String.format(Locale.ROOT, "%03d_", n)
                        + book.title.replaceAll("[\\\\/:*?\"<>|]", "_") + ".jpg";
                if (toDownload) {
                    File dir = new File("/sdcard/Download/天鹅绒房间");
                    if (!dir.isDirectory() && !dir.mkdirs()) {
                        Ui.toast(this, "建不了 Download 目录");
                        return;
                    }
                    File out = new File(dir, name);
                    FileOutputStream fo = new FileOutputStream(out);
                    bm.compress(Bitmap.CompressFormat.JPEG, 90, fo);
                    fo.close();
                    bm.recycle();
                    Ui.toast(this, "已存到：" + out.getAbsolutePath());
                    return;
                }
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Images.Media.DISPLAY_NAME, name);
                cv.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                cv.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/天鹅绒房间");
                Uri uri = getContentResolver()
                        .insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                if (uri == null) {
                    Ui.toast(this, "保存失败");
                    return;
                }
                OutputStream os = getContentResolver().openOutputStream(uri);
                bm.compress(Bitmap.CompressFormat.JPEG, 90, os);
                os.close();
                bm.recycle();
                Ui.toast(this, "已存到相册：Pictures/天鹅绒房间/" + name);
            } catch (Exception e) {
                Ui.toast(this, "保存失败：" + e.getClass().getSimpleName());
            }
            return;
        }
        File src = store.imageFile(index, n);
        if (src == null) {
            Ui.toast(this, "这一页读不到");
            return;
        }
        String name = String.format(Locale.ROOT, "%03d_", n) + src.getName();
        String lower = name.toLowerCase(Locale.ROOT);
        String mime = lower.endsWith(".png") ? "image/png"
                : lower.endsWith(".webp") ? "image/webp" : "image/jpeg";
        if (toDownload) {
            try {
                File dir = new File("/sdcard/Download/天鹅绒房间");
                if (!dir.isDirectory() && !dir.mkdirs()) {
                    Ui.toast(this, "建不了 Download 目录");
                    return;
                }
                File out = new File(dir, name);
                FileInputStream fi = new FileInputStream(src);
                FileOutputStream fo = new FileOutputStream(out);
                byte[] buf = new byte[64 * 1024];
                int r;
                while ((r = fi.read(buf)) > 0) {
                    fo.write(buf, 0, r);
                }
                fi.close();
                fo.close();
                Ui.toast(this, "已存到：" + out.getAbsolutePath());
            } catch (Exception e) {
                Ui.toast(this, "保存失败：" + e.getClass().getSimpleName());
            }
            return;
        }
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Images.Media.DISPLAY_NAME, name);
                cv.put(MediaStore.Images.Media.MIME_TYPE, mime);
                cv.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/天鹅绒房间");
                Uri uri = getContentResolver()
                        .insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                if (uri != null) {
                    OutputStream os = getContentResolver().openOutputStream(uri);
                    if (os != null) {
                        copy(src, os);
                        os.close();
                        Ui.toast(this, "已存到相册：Pictures/天鹅绒房间/" + name);
                        return;
                    }
                }
            }
            File dir = new File("/sdcard/Pictures/天鹅绒房间");
            if (!dir.isDirectory() && !dir.mkdirs()) {
                Ui.toast(this, "没有写权限");
                return;
            }
            File dst = new File(dir, name);
            FileOutputStream fos = new FileOutputStream(dst);
            copy(src, fos);
            fos.close();
            MediaScannerConnection.scanFile(this,
                    new String[]{dst.getAbsolutePath()}, new String[]{mime}, null);
            Ui.toast(this, "已存到相册：Pictures/天鹅绒房间/" + name);
        } catch (Exception e) {
            Ui.toast(this, "保存失败：" + e.getClass().getSimpleName());
        }
    }

    private static void copy(File src, OutputStream out) throws Exception {
        FileInputStream in = new FileInputStream(src);
        byte[] buf = new byte[65536];
        int r;
        while ((r = in.read(buf)) > 0) {
            out.write(buf, 0, r);
        }
        in.close();
    }

    // ---------------- 按键 ----------------

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            go(current + 1);
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
            go(current - 1);
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }

    @Override
    protected void onPause() {
        super.onPause();
        store.setProgress(index, current);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        ui.removeCallbacksAndMessages(null);
        if (pool != null) {
            pool.shutdownNow();
        }
        if (bitmaps != null) {
            bitmaps.evictAll();
        }
        synchronized (this) {
            try {
                if (pdfRenderer != null) {
                    pdfRenderer.close();
                }
            } catch (Exception ignored) {
            }
            try {
                if (pdfPfd != null) {
                    pdfPfd.close();
                }
            } catch (Exception ignored) {
            }
        }
    }
}
