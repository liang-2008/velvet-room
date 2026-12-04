package com.yg.shelf;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.database.Cursor;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.LruCache;
import android.content.ClipData;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.GridView;
import android.widget.ProgressBar;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 书架：网格 + 搜索 + 侧栏分组 + 标签 */
public class MainActivity extends Activity {

    private static final String[] AXES = {"all", "recent", "fav", "author", "tag", "parody",
            "lang", "uploader", "src", "year", "pages"};
    private static final String[] AXES_LABEL = {"全部", "最近", "收藏", "作者", "标签", "原作",
            "语言", "上传者", "来源", "月份", "页数"};
    private static final String[] SORT_KEYS = {"shelf", "name", "author", "pages", "mtime",
            "same"};
    private static final String[] SORT_LABEL = {"书架顺序", "名称（中文排序）", "作者", "页数", "时间",
            "同名合并"};

    private Store store;
    private FrameLayout rootFrame;
    private GridView grid;
    private EditText search;
    private TextView stat, groupBtn, jmBtn, likeBtn, netBtn;
    private ImageView sortBtn, listBtn, histBtn, moreBtn, clearBtn;
    private LinearLayout searchBar;
    private View headerBox;
    private boolean keepScroll;
    private boolean settingsVisible;
    private LinearLayout emptyBox;
    private TextView emptyTitle, emptySub;
    private boolean downInHeader;
    private LinearLayout axisRow, panel, panelBody;
    private View scrim;

    private final List<Book> list = new ArrayList<Book>();
    private int shown = 0;
    private String axis = "all";
    private String group = "";
    private String sort = "shelf";
    private String q = "";

    private int colW, colH, panelW, finalCols;
    private boolean drawerOpen;
    private boolean dragMode;
    private boolean listMode;
    private LinearLayout contentRoot;
    private boolean jmMode;
    private boolean ehMode;
    private int previewAid;
    private boolean selectMode;
    private final java.util.Set<String> selected = new java.util.HashSet<String>();
    private LinearLayout selectBar;
    private boolean jmSortLikes;
    private int jmMainTag;
    private int jmPage = 1;
    private String jmQuery = "";
    private final List<JmClient.Item> jmItems = new ArrayList<JmClient.Item>();
    private JmAdapter jmAdapter;
    private final List<org.json.JSONObject> jmFavs = new ArrayList<org.json.JSONObject>();
    private LruCache<String, Bitmap> netCovers;
    private GridAdapter adapter;
    private LruCache<String, Bitmap> covers;
    private ExecutorService pool;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private static final int REQ_IMPORT = 4201;
    private static final int REQ_BACKUP = 4202;
    private static final int REQ_TREE = 4203;
    private static final int REQ_EH = 4204;
    private Runnable pendingReload;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = Store.get(this);
        Ui.applyTheme(store.lightTheme());
        styleWindow();
        Tr.load(this);

        int maxKb = (int) (Runtime.getRuntime().maxMemory() / 1024 / 8);
        covers = new LruCache<String, Bitmap>(maxKb) {
            @Override
            protected int sizeOf(String key, Bitmap value) {
                return Math.max(1, value.getByteCount() / 1024);
            }
        };
        pool = Executors.newFixedThreadPool(2);

        listMode = getSharedPreferences("ui", MODE_PRIVATE).getBoolean("list", false);
        buildUi();
        askStorage();
        reload();
        Ui.setNetCookie(store.jmCookie());
        Ui.setNetBase(curBase());
        DlService.addListener(dlListener);
        handleOpen(getIntent());
        askNotify();
    }

    private boolean resumedOnce;

    /** 通知栏点进来直接开下载页 */
    private void handleOpen(Intent i) {
        if (i != null && "downloads".equals(i.getStringExtra("open"))) {
            DlPage.show(this);
            i.removeExtra("open");
        }
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        handleOpen(i);
    }

    @Override
    protected void onDestroy() {
        DlService.removeListener(dlListener);
        super.onDestroy();
    }

    /** Android 13+ 前台下载通知要 POST_NOTIFICATIONS；没授权下载照跑，只是看不见通知 */
    private void askNotify() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                != PackageManager.PERMISSION_GRANTED) {
            try {
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 9);
            } catch (Exception ignored) {
            }
        }
    }

    private int lastDoneCount = -1;
    private final DlService.Listener dlListener = new DlService.Listener() {
        public void onDlChanged() {
            int done = 0;
            for (DlService.Task t : DlService.TASKS.values()) {
                if (t.state == DlService.ST_DONE) {
                    done++;
                }
            }
            if (lastDoneCount >= 0 && done > lastDoneCount) {
                covers.evictAll();
                reload();
            }
            lastDoneCount = done;
        }
    };

    /** 全库整理：重扫索引 → 套用 JM/EH 元数据（作者/标签）→ 按中文名称规则重排 */
    private void tidyAll() {
        Ui.toast(this, "全库整理中…");
        sort = "name";
        store.startScan(new Store.ScanCallback() {
            public void onDone(int count) {
                int touched = store.applyMeta();
                ui.post(new Runnable() {
                    public void run() {
                        covers.evictAll();
                        reload();
                        Ui.toast(MainActivity.this, "整理完成：" + store.books.size()
                                + " 套，补全作者 " + touched + " 本，已按名称重排");
                    }
                });
            }
        });
    }

    /** 下载限速：不限 / 200 / 500 / 1000 / 2000 KB/s */
    private void pickLimit() {
        final int[] vals = {0, 200, 500, 1000, 2000};
        String[] labels = {"不限速", "200 KB/s", "500 KB/s", "1 MB/s", "2 MB/s"};
        new AlertDialog.Builder(this)
                .setTitle("下载限速")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        store.setDlLimitKb(vals[which]);
                        Ui.toast(MainActivity.this, labels[which]);
                        showSettings();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private final Runnable histTask = new Runnable() {
        public void run() {
            String k = q == null ? "" : q.trim();
            if (k.length() >= 2) {
                java.util.ArrayList<String> old = new java.util.ArrayList<String>();
                org.json.JSONArray h = store.searchHistory();
                for (int i = 0; i < h.length(); i++) {
                    old.add(h.optString(i, ""));
                }
                if (old.isEmpty() || !k.equals(old.get(0))) {
                    store.addHistory(k);   // 只在停手后写一次
                }
            }
        }
    };

    /** 阅读历史整页：按最近阅读时间倒序，整页从右侧滑入 */
    private void showHistoryPage() {
        final List<Book> his = new ArrayList<Book>();
        for (Book b : store.books) {
            if (store.recentOf(b) > 0) {
                his.add(b);
            }
        }
        java.util.Collections.sort(his, new java.util.Comparator<Book>() {
            public int compare(Book a, Book b) {
                return Long.compare(store.recentOf(b), store.recentOf(a));
            }
        });

        final android.app.Dialog dlg = new android.app.Dialog(this);
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        root.setPadding(Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12), 0);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = new TextView(this);
        t.setText("阅读历史（" + his.size() + "）");
        t.setTextColor(Ui.TEXT);
        t.setTextSize(20);
        head.addView(t, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView clear = textButton("清空");
        clear.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                store.clearRecent();
                slideOut(root, dlg);
            }
        });
        head.addView(clear);
        TextView close = textButton("关闭");
        close.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                slideOut(root, dlg);
            }
        });
        head.addView(close, marginLeft(6));
        root.addView(head);

        ScrollView sc = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 24));
        sc.addView(list);
        root.addView(sc, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        if (his.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("还没读过书。打开一本之后这里会出现记录。");
            empty.setTextColor(Ui.TEXT3);
            empty.setTextSize(12);
            empty.setPadding(0, Ui.dp(this, 10), 0, 0);
            list.addView(empty);
        }
        final java.text.SimpleDateFormat fmt =
                new java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA);
        for (final Book b : his) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Ui.dp(this, 9), Ui.dp(this, 9), Ui.dp(this, 9), Ui.dp(this, 9));
            row.setBackground(Ui.rounded(Ui.CARD, 12, this));
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setBackgroundColor(Ui.CARD2);
            int w = Ui.dp(this, 58);
            row.addView(iv, new LinearLayout.LayoutParams(w, w * 4 / 3));
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(Ui.dp(this, 10), 0, 0, 0);
            TextView t1 = new TextView(this);
            t1.setText(b.title);
            t1.setTextColor(Ui.TEXT);
            t1.setTextSize(14);
            t1.setMaxLines(2);
            t1.setEllipsize(TextUtils.TruncateAt.END);
            TextView t2 = new TextView(this);
            t2.setText("第 " + store.progressOf(b.i) + " / " + b.pages + " 页 · "
                    + fmt.format(new java.util.Date(store.recentOf(b))));
            t2.setTextColor(Ui.TEXT2);
            t2.setTextSize(11);
            t2.setPadding(0, Ui.dp(this, 3), 0, 0);
            TextView t3 = new TextView(this);
            t3.setText((b.author.length() > 0 ? Tr.artist(b.author) : "未知") + " · "
                    + b.pages + " 页");
            t3.setTextColor(Ui.TEXT3);
            t3.setTextSize(10);
            t3.setPadding(0, Ui.dp(this, 2), 0, 0);
            col.addView(t1);
            col.addView(t2);
            col.addView(t3);
            row.addView(col, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    slideOut(root, dlg);
                    ui.postDelayed(new Runnable() {
                        public void run() {
                            openLocalBook(b);
                        }
                    }, 180);
                }
            });
            loadCover(b, iv, null);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = Ui.dp(this, 7);
            list.addView(row, lp);
        }

        dlg.setContentView(root);
        dlg.show();
        android.view.Window win = dlg.getWindow();
        if (win != null) {
            win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            win.setBackgroundDrawableResource(android.R.color.transparent);
        }
        int wpx = getResources().getDisplayMetrics().widthPixels;
        root.setTranslationX(wpx);
        root.animate().translationX(0f).setDuration(240)
                .setInterpolator(new DecelerateInterpolator()).start();
    }

    /** 关闭时滑回去，再 dismiss */
    private void slideOut(final View v, final android.app.Dialog dlg) {
        int w = getResources().getDisplayMetrics().widthPixels;
        v.animate().translationX(w).setDuration(200).withEndAction(new Runnable() {
            public void run() {
                dlg.dismiss();
            }
        }).start();
    }

    /** 长按搜索框：历史关键词 */
    private void showHistory() {
        final org.json.JSONArray h = store.searchHistory();
        if (h.length() == 0) {
            Ui.toast(this, "还没有搜索记录");
            return;
        }
        final String[] items = new String[h.length()];
        for (int i = 0; i < h.length(); i++) {
            items[i] = h.optString(i, "");
        }
        new AlertDialog.Builder(this)
                .setTitle("搜索历史")
                .setItems(items, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        search.setText(items[which]);
                        search.setSelection(search.getText().length());
                    }
                })
                .setNeutralButton("清空", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        store.clearHistory();
                        Ui.toast(MainActivity.this, "已清空");
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    /** 旧下载没有 jm_meta：逐个打开专辑页，把作者/标签补进元数据 */
    private void fetchMissingMeta() {
        Ui.toast(this, "开始补全作者与分类…");
        pool.execute(new Runnable() {
            public void run() {
                int done = 0;
                int fail = 0;
                try {
                    JmClient c = new JmClient();
                    c.setCookie(store.jmCookie());
                    String[] names = new File("/sdcard/天鹅绒房间/jm").list();
                    if (names != null) {
                        for (String n : names) {
                            int dash = n.indexOf('-');
                            String id = dash > 0 ? n.substring(0, dash) : n;
                            if (!id.matches("\\d+") || store.hasMeta(id)) {
                                continue;
                            }
                            JmClient.Item m = c.albumMeta(id);
                            if (m.author.length() > 0 || m.tags.length() > 0) {
                                store.putMeta(id, m.title, m.author, m.tags);
                                done++;
                            } else {
                                fail++;
                            }
                        }
                    }
                } catch (Exception e) {
                    Dbg.ex("fetchMissingMeta", e);
                }
                final int d = done;
                final int f = fail;
                ui.post(new Runnable() {
                    public void run() {
                        store.startScan(new Store.ScanCallback() {
                            public void onDone(int count) {
                                ui.post(new Runnable() {
                                    public void run() {
                                        reload();
                                    }
                                });
                            }
                        });
                        Ui.toast(MainActivity.this, "补全完成：" + d + " 本，跳过 " + f + " 本");
                    }
                });
            }
        });
    }

    /** 修复早期版本下载的「被切」图片（站点打乱，未还原的那些） */
    private void repairScrambled() {
        Ui.toast(this, "开始修复，图片多会慢一些…");
        pool.execute(new Runnable() {
            public void run() {
                int fixed = 0;
                int skipped = 0;
                try {
                    File base = new File("/sdcard/天鹅绒房间/jm");
                    File[] dirs = base.listFiles();
                    if (dirs != null) {
                        for (File d : dirs) {
                            if (d == null || !d.isDirectory()) {
                                continue;
                            }
                            int aid = JmUnscramble.aidOf(d);
                            File[] fs = d.listFiles();
                            if (fs == null) {
                                continue;
                            }
                            for (File f : fs) {
                                String n = f.getName().toLowerCase(java.util.Locale.ROOT);
                                if (!(n.endsWith(".webp") || n.endsWith(".jpg")
                                        || n.endsWith(".png"))) {
                                    continue;
                                }
                                int page = JmUnscramble.pageOf(f.getName());
                                if (JmUnscramble.fixFile(f, aid, page)) {
                                    fixed++;
                                } else {
                                    skipped++;
                                }
                            }
                        }
                    }
                } catch (Exception e) {
                    Dbg.ex("repairScrambled", e);
                }
                final int a = fixed;
                final int b = skipped;
                ui.post(new Runnable() {
                    public void run() {
                        covers.evictAll();
                        reload();
                        Ui.toast(MainActivity.this, "修复完成：还原 " + a + " 张，跳过 " + b + " 张");
                    }
                });
            }
        });
    }

    /** 相同漫画合并：按归一标题分组，选一本保留，其余并入（标签/收藏/进度/感想一起合） */
    private void showSameMerge() {
        final Map<String, List<Book>> groups = store.sameGroups();
        if (groups.isEmpty()) {
            Ui.toast(this, "没有发现重复的漫画"
                    + (store.mergedCount() > 0 ? "（已合并 " + store.mergedCount() + " 本）" : ""));
            return;
        }
        final List<String> keys = new ArrayList<String>(groups.keySet());
        String[] labels = new String[keys.size()];
        for (int i = 0; i < keys.size(); i++) {
            List<Book> l = groups.get(keys.get(i));
            labels[i] = l.get(0).title + "（" + l.size() + " 本）";
        }
        new AlertDialog.Builder(this)
                .setTitle("相同漫画 " + groups.size() + " 组")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        pickKeep(groups.get(keys.get(which)));
                    }
                })
                .setNeutralButton("恢复全部", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        store.unmergeAll();
                        reload();
                        Ui.toast(MainActivity.this, "已取消所有合并");
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void pickKeep(final List<Book> group) {
        final String[] items = new String[group.size()];
        for (int i = 0; i < group.size(); i++) {
            Book b = group.get(i);
            String dir = b.dir;
            int k = dir.lastIndexOf('/');
            items[i] = b.pages + " 页 · " + (k > 0 ? dir.substring(k + 1) : dir);
        }
        new AlertDialog.Builder(this)
                .setTitle("保留哪一本？其余合并进来")
                .setItems(items, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int keep) {
                        Book master = group.get(keep);
                        List<Book> drops = new ArrayList<Book>(group);
                        drops.remove(keep);
                        int n = store.mergeBooks(master, drops);
                        reload();
                        Ui.toast(MainActivity.this, "已合并 " + n + " 本到「" + master.title
                                + "」，标签/收藏/进度/感想已合并");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 网页搜索里点了某个专辑：补全标题/作者再开详情 */
    void openJmById(final String id) {
        if (id == null || id.length() == 0) {
            return;
        }
        if (readIfDownloaded(id)) {
            return;
        }
        JmClient.Item quick = new JmClient.Item();
        quick.id = id;
        quick.title = "JM " + id;
        showJmDetail(quick);
        pool.execute(new Runnable() {
            public void run() {
                try {
                    JmClient c = new JmClient();
                    c.setCookie(store.jmCookie());
                    JmClient.Item full = c.albumById(id, new StringBuilder());
                    if (full.title != null && full.title.length() > 0) {
                        store.addJmFav(id, full.title, full.author, full.cover);
                    }
                } catch (Exception ignored) {
                }
            }
        });
    }

    /** 预览诊断：从收藏或当前搜索结果里挑一个作品 */
    private void diagPick() {
        final java.util.List<String> ids = new java.util.ArrayList<String>();
        final java.util.List<String> names = new java.util.ArrayList<String>();
        for (JmClient.Item it : jmItems) {
            ids.add(it.id);
            names.add(it.title + "  (" + it.id + ")");
        }
        org.json.JSONArray favs = store.jmFav();
        for (int i = 0; i < favs.length(); i++) {
            org.json.JSONObject o = favs.optJSONObject(i);
            if (o == null) {
                continue;
            }
            String id = o.optString("id", "");
            if (id.length() == 0 || ids.contains(id)) {
                continue;
            }
            ids.add(id);
            names.add("★ " + o.optString("title", id) + "  (" + id + ")");
        }
        if (ids.isEmpty()) {
            Ui.toast(this, "先搜一个作品，或收藏几个再诊断");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("对哪个作品做预览诊断？")
                .setItems(names.toArray(new String[0]), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        JmDiag.show(MainActivity.this, ids.get(which), names.get(which));
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void askStorage() {
        if (Build.VERSION.SDK_INT >= 30) {
            if (!Environment.isExternalStorageManager()) {
                try {
                    startActivity(new Intent(
                            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:" + getPackageName())));
                } catch (Exception e) {
                    try {
                        startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                    } catch (Exception ignored) {
                    }
                }
            }
        } else if (Build.VERSION.SDK_INT >= 23) {
            if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, 1);
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!resumedOnce) {
            resumedOnce = true;
            // 放在 onResume：此时窗口已可见，起前台 Service 一定被允许
            DlService.resumePending(this);
        }
        boolean ok = Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager();
        if (ok && (list.isEmpty() || list.size() < store.books.size() / 2)) {
            reload();
        }
    }

    // ---------------- 界面 ----------------

    private float swipeX, swipeY;
    private long swipeT;
    private boolean swipeDragging;
    private View swipeDim;
    private boolean swipeConsumed;
    private float dragBase;
    private final java.util.Map<String, DlTask> tasks =
            new java.util.concurrent.ConcurrentHashMap<String, DlTask>();

    static class DlTask {
        String id = "";
        String title = "";
        String cover = "";
        int done;
        int total;
        boolean paused;
        boolean running;
        String state = "等待";
    }
    private FrameLayout settingsPanel;
    private LinearLayout settingsBody;

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent ev) {
        int a = ev.getActionMasked();
        if (a == android.view.MotionEvent.ACTION_DOWN) {
            swipeX = ev.getX();
            swipeY = ev.getY();
            swipeT = System.currentTimeMillis();
            swipeDragging = false;
            swipeConsumed = false;
            downInHeader = headerBox != null && ev.getY() < headerBox.getBottom();
        } else if (a == android.view.MotionEvent.ACTION_MOVE) {
            float dx = ev.getX() - swipeX;
            float dy = ev.getY() - swipeY;
            if (drawerOpen || downInHeader) {
                // 抽屉开着 / 按在头部（分类轴要横向滚）：都别抢手势
                return super.dispatchTouchEvent(ev);
            }
            if (!swipeDragging) {
                boolean horizontal = Math.abs(dx) > Ui.dp(this, 14)
                        && Math.abs(dx) > Math.abs(dy) * 1.4f;
                if (!horizontal || settingsPanel == null) {
                    return super.dispatchTouchEvent(ev);
                }
                int pw0 = panelWidth();
                boolean opened = settingsPanel.getTranslationX() < pw0 - 1f;
                if (opened && dx > 0) {
                    swipeDragging = true;
                    dragBase = settingsPanel.getTranslationX();
                    cancelChildren(ev);
                } else if (!opened && dx < 0) {
                    swipeDragging = true;
                    swipeConsumed = true;
                    dragBase = pw0;
                    cancelChildren(ev);
                } else {
                    return super.dispatchTouchEvent(ev);
                }
            }
            int pw = panelWidth();
            float tx = Math.max(0f, Math.min(pw, dragBase + dx));
            if (settingsPanel != null) {
                settingsPanel.setTranslationX(tx);
            }
            if (swipeDim != null) {
                swipeDim.setAlpha((1f - tx / Math.max(1, pw)) * 0.4f);
            }
            return true;
        } else if (a == android.view.MotionEvent.ACTION_UP
                || a == android.view.MotionEvent.ACTION_CANCEL) {
            float dx = ev.getX() - swipeX;
            float dy = ev.getY() - swipeY;
            long dt = System.currentTimeMillis() - swipeT;
            if (swipeDragging) {
                swipeDragging = false;
                int pw = panelWidth();
                float tx = settingsPanel == null ? pw : settingsPanel.getTranslationX();
                boolean fling = dt < 260 && Math.abs(dx) > Ui.dp(this, 36);
                boolean open = fling ? (dx < 0) : (tx < pw * 0.5f);
                if (open) {
                    openSettingsPanel();
                } else {
                    closeSettingsPanel();
                }
                return true;
            }
            if (downInHeader || selectMode) {
                return super.dispatchTouchEvent(ev);
            }
            if (drawerOpen) {
                if (dt < 600 && Math.abs(dx) > Ui.dp(this, 60)) {
                    closeDrawer();
                    return true;
                }
                return super.dispatchTouchEvent(ev);
            }
            if (dt < 600 && Math.abs(dx) > Ui.dp(this, 90)
                    && Math.abs(dx) > Math.abs(dy) * 1.6f) {
                if (settingsOpened()) {
                    closeSettingsPanel();
                    return true;
                }
                if (dx < 0) {
                    openSettingsPanel();
                    return true;
                }
                // 右滑开分组：在线搜结果时没有分组，书架滚动过也别打断
                if (jmMode || ehMode) {
                    return super.dispatchTouchEvent(ev);
                }
                if (grid != null && grid.getFirstVisiblePosition() > 0) {
                    return super.dispatchTouchEvent(ev);
                }
                openDrawer();
                return true;
            }
        }
        return super.dispatchTouchEvent(ev);
    }

    private void cancelChildren(android.view.MotionEvent ev) {
        android.view.MotionEvent cancel = android.view.MotionEvent.obtain(ev);
        cancel.setAction(android.view.MotionEvent.ACTION_CANCEL);
        super.dispatchTouchEvent(cancel);
        cancel.recycle();
    }

    /** 按当前屏幕算一次栅格尺寸（竖屏/横屏、折叠屏都走这里） */
    private void applyMetrics() {
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int gap = Ui.dp(this, 10);
        int cols = Math.max(3, (screenW - gap) / Ui.dp(this, 118));
        if (cols > 6) {
            cols = 6;
        }
        finalCols = cols;
        colW = (screenW - gap * 2 - gap * (cols - 1)) / cols;
        colH = colW * 4 / 3;
        panelW = (int) (screenW * 0.80f);
    }

    /** 转屏：Activity 声明了 configChanges，不会重建，栅格和侧栏必须自己重算 */
    @Override
    public void onConfigurationChanged(android.content.res.Configuration cfg) {
        super.onConfigurationChanged(cfg);
        ui.post(new Runnable() {
            public void run() {
                relayoutAfterRotation();
            }
        });
    }

    private void relayoutAfterRotation() {
        applyMetrics();
        if (grid != null && contentRoot != null && grid.getParent() != null) {
            int first = grid.getFirstVisiblePosition();
            View topChild = grid.getChildCount() == 0 ? null : grid.getChildAt(0);
            int off = topChild == null ? 0 : topChild.getTop();
            rebuildGrid();
            final int f = first;
            final int o = off;
            grid.post(new Runnable() {
                public void run() {
                    try {
                        grid.setSelectionFromTop(f, o);
                    } catch (Exception ignored) {
                    }
                }
            });
        }
        if (panel != null) {
            FrameLayout.LayoutParams plp = (FrameLayout.LayoutParams) panel.getLayoutParams();
            plp.width = panelW;
            panel.setLayoutParams(plp);
            panel.setTranslationX(drawerOpen ? 0f : -panelW);
        }
        if (settingsPanel != null) {
            int sw = (int) (getResources().getDisplayMetrics().widthPixels * 0.88f);
            FrameLayout.LayoutParams slp = (FrameLayout.LayoutParams) settingsPanel.getLayoutParams();
            slp.width = sw;
            settingsPanel.setLayoutParams(slp);
            settingsPanel.setTranslationX(settingsVisible ? 0f : sw);
        }
        updateGroupBtn();
    }

    /** 只同步「来源 / 按钮可见性」这些外观，不触发搜索 */
    private void syncScopeUi() {
        if (jmBtn != null) {
            jmBtn.setText(ehMode ? "EH" : jmMode ? "JM" : "本地");
            boolean online = jmMode || ehMode;
            jmBtn.setTextColor(online ? Ui.ACCENT : Ui.TEXT3);
            jmBtn.setBackground(Ui.rounded(online ? Ui.ACCENT_BG : Ui.CARD2, 12, this));
        }
        if (netBtn != null) {
            netBtn.setVisibility(jmMode || ehMode ? View.VISIBLE : View.GONE);
        }
        if (likeBtn != null) {
            likeBtn.setVisibility(jmMode ? View.VISIBLE : View.GONE);
        }
        if (sortBtn != null) {
            sortBtn.setVisibility(jmMode || ehMode ? View.GONE : View.VISIBLE);
        }
        if (groupBtn != null) {
            groupBtn.setVisibility(jmMode || ehMode ? View.GONE : View.VISIBLE);
        }
        if (search != null) {
            search.setHint(jmMode || ehMode ? "站内搜标题 / 作者 / 标签" : "搜标题 / 作者 / 标签");
        }
    }

    /** 切来源：本地 → JM → EH → 本地（同一个按钮循环，不再把入口散在标题栏里） */
    private void switchScope() {
        if (!jmMode && !ehMode) {
            jmMode = true;
            ehMode = false;
        } else if (jmMode) {
            jmMode = false;
            ehMode = true;
        } else {
            jmMode = false;
            ehMode = false;
        }
        applyScopeUi();
        Ui.toast(this, jmMode ? "已切到 JM 搜索" : ehMode ? "已切到 EH 搜索" : "已回到本地书架");
    }

    private void applyScopeUi() {
        syncScopeUi();
        onScopeChanged();
    }

    /** 来源变了：重排分类轴与列表，然后把当前关键词在新来源里跑一遍 */
    private void onScopeChanged() {
        jmItems.clear();
        buildAxisChips();
        rebuildGrid();
        String kw = q == null ? "" : q.trim();
        if (jmMode || ehMode) {
            if (kw.length() > 0) {
                searchJm(q);
            } else {
                stat.setText(jmMode ? "JM 站内搜索 · 输入关键词后自动搜" : "EH 搜索 · 输入关键词后自动搜");
                if (jmAdapter != null) {
                    jmAdapter.notifyDataSetChanged();
                }
            }
        } else {
            reload();
        }
        refreshEmptyState();
    }

    /** 「⋯」里收着低频入口，标题栏只留高频动作 */
    private void showMoreMenu() {
        final Sites.Site active = Sites.activeSite(this);
        final List<String> menu = new ArrayList<String>();
        menu.add("下载队列");
        menu.add("收藏列表");
        if (jmMode || ehMode) {
            menu.add("用站点页面搜索");
        }
        int siteCount = Sites.count(this);
        menu.add(siteCount > 0 ? "自定义站点（" + siteCount + "）" : "自定义站点");
        if (active != null) {
            menu.add("继续浏览：" + active.label());
        }
        if (jmMode || ehMode) {
            menu.add("同步 JM 收藏");
        }
        menu.add("阅读历史");
        menu.add("设置");
        final String[] items = menu.toArray(new String[0]);
        new AlertDialog.Builder(this)
                .setItems(items, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        String pick = items[which];
                        if ("下载队列".equals(pick)) {
                            showDownloadManager();
                        } else if ("收藏列表".equals(pick)) {
                            showJmFavManager();
                        } else if ("用站点页面搜索".equals(pick)) {
                            netBtn.performClick();
                        } else if (pick.startsWith("自定义站点")) {
                            SitePage.show(MainActivity.this, q);
                        } else if (pick.startsWith("继续浏览")) {
                            BrowserShell.open(MainActivity.this, active, "", q);
                        } else if ("同步 JM 收藏".equals(pick)) {
                            syncJmFavorites();
                        } else if ("阅读历史".equals(pick)) {
                            showHistoryPage();
                        } else {
                            openSettingsPanel();
                        }
                    }
                })
                .show();
    }

    private void hideKeyboard() {
        try {
            android.view.inputmethod.InputMethodManager im =
                    (android.view.inputmethod.InputMethodManager)
                            getSystemService(INPUT_METHOD_SERVICE);
            if (im != null && getCurrentFocus() != null) {
                im.hideSoftInputFromWindow(getCurrentFocus().getWindowToken(), 0);
            }
            if (search != null) {
                search.clearFocus();
            }
        } catch (Throwable ignored) {
        }
    }

    private void updateListIcon() {
        if (listBtn != null) {
            listBtn.setImageDrawable(new Ui.Icon(listMode ? Ui.IC_LIST : Ui.IC_GRID,
                    Ui.TEXT2, Ui.dp(this, 1.7f)));
        }
    }

    /** 卡片底：选中时换成强调色描边 */
    private android.graphics.drawable.GradientDrawable selBg(boolean on) {
        android.graphics.drawable.GradientDrawable d =
                new android.graphics.drawable.GradientDrawable();
        d.setCornerRadius(Ui.dp(this, 14));
        d.setColor(on ? Ui.ACCENT_BG : Ui.CARD);
        d.setStroke(Math.max(1, Ui.dp(this, on ? 1.3f : 0.8f)), on ? Ui.ACCENT : Ui.LINE);
        return d;
    }

    private void buildUi() {
        applyMetrics();

        rootFrame = new FrameLayout(this);
        rootFrame.setBackgroundColor(Ui.BG);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setBackgroundColor(Ui.BG);

        // ---------- 头部：一行搜索胶囊 + 一组高频图标 ----------
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setBackgroundColor(Ui.BG);
        headerBox = header;

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setGravity(Gravity.CENTER_VERTICAL);
        row1.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 8), 0);

        searchBar = new LinearLayout(this);
        searchBar.setOrientation(LinearLayout.HORIZONTAL);
        searchBar.setGravity(Gravity.CENTER_VERTICAL);
        searchBar.setBackground(Ui.card(this, 21));
        searchBar.setPadding(Ui.dp(this, 5), Ui.dp(this, 3), Ui.dp(this, 4), Ui.dp(this, 3));

        jmBtn = new TextView(this);
        jmBtn.setText("本地");
        jmBtn.setTextSize(11);
        jmBtn.setTextColor(Ui.TEXT3);
        jmBtn.setGravity(Gravity.CENTER);
        jmBtn.setSingleLine(true);
        jmBtn.setPadding(Ui.dp(this, 10), Ui.dp(this, 5), Ui.dp(this, 10), Ui.dp(this, 5));
        jmBtn.setBackground(Ui.rounded(Ui.CARD2, 12, this));
        searchBar.addView(jmBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        ImageView searchIcon = new ImageView(this);
        searchIcon.setImageDrawable(new Ui.Icon(Ui.IC_SEARCH, Ui.TEXT3, Ui.dp(this, 1.8f)));
        int ip = Ui.dp(this, 6);
        searchIcon.setPadding(ip, ip, ip, ip);
        searchBar.addView(searchIcon, new LinearLayout.LayoutParams(
                Ui.dp(this, 30), Ui.dp(this, 30)));

        search = new EditText(this);
        search.setSingleLine(true);
        search.setHint("搜标题 / 作者 / 标签");
        search.setHintTextColor(Ui.TEXT3);
        search.setTextColor(Ui.TEXT);
        search.setTextSize(15);
        search.setBackground(null);
        search.setPadding(Ui.dp(this, 2), Ui.dp(this, 10), Ui.dp(this, 2), Ui.dp(this, 10));
        search.setInputType(InputType.TYPE_CLASS_TEXT);
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        search.setSelectAllOnFocus(false);
        searchBar.addView(search, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        clearBtn = Ui.iconButton(this, Ui.IC_CLOSE, 30, Ui.TEXT3, false);
        clearBtn.setVisibility(View.GONE);
        searchBar.addView(clearBtn, new LinearLayout.LayoutParams(
                Ui.dp(this, 30), Ui.dp(this, 30)));

        row1.addView(searchBar, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageView setBtn = Ui.iconButton(this, Ui.IC_SETTINGS, 40, Ui.TEXT2, true);
        LinearLayout.LayoutParams setLp = new LinearLayout.LayoutParams(
                Ui.dp(this, 40), Ui.dp(this, 40));
        setLp.leftMargin = Ui.dp(this, 8);
        row1.addView(setBtn, setLp);
        header.addView(row1);

        // 分类轴
        HorizontalScrollView axisScroll = new HorizontalScrollView(this);
        axisScroll.setHorizontalScrollBarEnabled(false);
        axisRow = new LinearLayout(this);
        axisRow.setOrientation(LinearLayout.HORIZONTAL);
        axisRow.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), 0);
        axisScroll.addView(axisRow);
        header.addView(axisScroll);

        // 分组 + 操作
        LinearLayout row3 = new LinearLayout(this);
        row3.setOrientation(LinearLayout.HORIZONTAL);
        row3.setGravity(Gravity.CENTER_VERTICAL);
        row3.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 6), 0);

        groupBtn = new TextView(this);
        groupBtn.setTextColor(Ui.TEXT2);
        groupBtn.setTextSize(12);
        groupBtn.setSingleLine(true);
        groupBtn.setEllipsize(TextUtils.TruncateAt.END);
        groupBtn.setBackground(Ui.inset(this, 12));
        groupBtn.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        Ui.Icon chev = new Ui.Icon(Ui.IC_CHEVRON, Ui.TEXT2, Ui.dp(this, 1.6f));
        chev.setBounds(0, 0, Ui.dp(this, 12), Ui.dp(this, 12));
        groupBtn.setCompoundDrawables(null, null, chev, null);
        groupBtn.setCompoundDrawablePadding(Ui.dp(this, 5));
        Ui.press(groupBtn);
        row3.addView(groupBtn, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        likeBtn = new TextView(this);
        likeBtn.setText("♥ 热度");
        likeBtn.setTextSize(11);
        likeBtn.setTextColor(Ui.TEXT2);
        likeBtn.setBackground(Ui.inset(this, 12));
        likeBtn.setPadding(Ui.dp(this, 10), Ui.dp(this, 7), Ui.dp(this, 10), Ui.dp(this, 7));
        likeBtn.setVisibility(View.GONE);
        Ui.press(likeBtn);
        row3.addView(likeBtn, marginLeft(8));

        netBtn = textButton("网页");
        netBtn.setTextSize(11);
        netBtn.setVisibility(View.GONE);
        row3.addView(netBtn, marginLeft(6));

        sortBtn = Ui.iconButton(this, Ui.IC_SORT, 34, Ui.TEXT2, false);
        row3.addView(sortBtn, marginLeft(2));
        listBtn = Ui.iconButton(this, Ui.IC_GRID, 34, Ui.TEXT2, false);
        row3.addView(listBtn, marginLeft(2));
        histBtn = Ui.iconButton(this, Ui.IC_HISTORY, 34, Ui.TEXT2, false);
        row3.addView(histBtn, marginLeft(2));
        moreBtn = Ui.iconButton(this, Ui.IC_MORE, 34, Ui.TEXT2, false);
        row3.addView(moreBtn, marginLeft(2));
        header.addView(row3);

        stat = new TextView(this);
        stat.setTextColor(Ui.TEXT3);
        stat.setTextSize(11);
        stat.setPadding(Ui.dp(this, 14), Ui.dp(this, 7), Ui.dp(this, 14), Ui.dp(this, 6));
        header.addView(stat);

        selectBar = new LinearLayout(this);
        selectBar.setOrientation(LinearLayout.HORIZONTAL);
        selectBar.setGravity(Gravity.CENTER_VERTICAL);
        selectBar.setPadding(Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 4));
        selectBar.setVisibility(View.GONE);
        TextView selCount = new TextView(this);
        selCount.setTextColor(Ui.TEXT2);
        selCount.setTextSize(12);
        selCount.setTag("count");
        selectBar.addView(selCount, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView selAll = textButton("全选");
        selAll.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                for (Book b : list) {
                    selected.add(b.dir);
                }
                refreshSelectBar();
                adapter.notifyDataSetChanged();
            }
        });
        selectBar.addView(selAll, marginLeft(0));
        TextView selDel = textButton("删除");
        selDel.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                batchDelete();
            }
        });
        selectBar.addView(selDel, marginLeft(6));
        TextView selTag = textButton("加标签");
        selTag.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                batchTag();
            }
        });
        selectBar.addView(selTag, marginLeft(6));
        TextView selExit = textButton("退出");
        selExit.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                exitSelectMode();
            }
        });
        selectBar.addView(selExit, marginLeft(6));
        header.addView(selectBar);

        View sep = new View(this);
        sep.setBackgroundColor(Ui.LINE);
        LinearLayout.LayoutParams sepLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(this, 0.8f)));
        sepLp.topMargin = Ui.dp(this, 8);
        header.addView(sep, sepLp);

        content.addView(header);

        // ---- 网格 ----
        grid = createGrid();
        content.addView(grid, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        contentRoot = content;

        swipeDim = new View(this);
        swipeDim.setBackgroundColor(Color.BLACK);
        swipeDim.setAlpha(0f);
        swipeDim.setClickable(false);
        rootFrame.addView(swipeDim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        rootFrame.addView(content, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // ---- 空状态（不可点区域会把触摸放行给下面的网格/头部） ----
        emptyBox = new LinearLayout(this);
        emptyBox.setOrientation(LinearLayout.VERTICAL);
        emptyBox.setGravity(Gravity.CENTER);
        emptyBox.setPadding(Ui.dp(this, 34), Ui.dp(this, 40), Ui.dp(this, 34), Ui.dp(this, 70));
        emptyBox.setVisibility(View.GONE);

        ImageView emptyIcon = Ui.iconButton(this, Ui.IC_CLOUD, 56,
                Ui.alpha(Ui.TEXT2, 0.75f), false);
        emptyIcon.setClickable(false);
        emptyBox.addView(emptyIcon, new LinearLayout.LayoutParams(
                Ui.dp(this, 56), Ui.dp(this, 56)));

        emptyTitle = new TextView(this);
        emptyTitle.setText("书架还是空的");
        emptyTitle.setTextColor(Ui.TEXT);
        emptyTitle.setTextSize(16);
        emptyTitle.setGravity(Gravity.CENTER);
        emptyTitle.setPadding(0, Ui.dp(this, 16), 0, 0);
        emptyBox.addView(emptyTitle);

        emptySub = new TextView(this);
        emptySub.setText("设置里加一个漫画目录，\n或者把旧手机的 /sdcard/天鹅绒房间/ 拷过来");
        emptySub.setTextColor(Ui.TEXT2);
        emptySub.setTextSize(12);
        emptySub.setGravity(Gravity.CENTER);
        emptySub.setLineSpacing(0, 1.4f);
        emptySub.setPadding(Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6), 0);
        emptyBox.addView(emptySub);

        TextView emptyBtn = Ui.button(this, "打开设置", true);
        emptyBtn.setTextSize(13);
        emptyBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                openSettingsPanel();
            }
        });
        LinearLayout.LayoutParams eblp = new LinearLayout.LayoutParams(
                Ui.dp(this, 148), ViewGroup.LayoutParams.WRAP_CONTENT);
        eblp.topMargin = Ui.dp(this, 20);
        emptyBox.addView(emptyBtn, eblp);

        rootFrame.addView(emptyBox, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // ---- 侧栏（分组） ----
        scrim = new View(this);
        scrim.setBackgroundColor(Ui.SCRIM);
        scrim.setAlpha(0f);
        scrim.setVisibility(View.GONE);
        scrim.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                closeDrawer();
            }
        });
        rootFrame.addView(scrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(Ui.SURFACE);
        panel.setVisibility(View.GONE);
        panel.setTranslationX(-panelW);

        LinearLayout panelHead = new LinearLayout(this);
        panelHead.setOrientation(LinearLayout.HORIZONTAL);
        panelHead.setGravity(Gravity.CENTER_VERTICAL);
        panelHead.setPadding(Ui.dp(this, 16), Ui.dp(this, 18), Ui.dp(this, 10), Ui.dp(this, 10));

        TextView panelTitle = new TextView(this);
        panelTitle.setText("分组");
        panelTitle.setTextColor(Ui.TEXT);
        panelTitle.setTextSize(17);
        LinearLayout.LayoutParams ptw = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        panelHead.addView(panelTitle, ptw);

        TextView panelClose = new TextView(this);
        panelClose.setText("关闭");
        panelClose.setTextColor(Ui.TEXT2);
        panelClose.setTextSize(13);
        panelClose.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6));
        panelClose.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                closeDrawer();
            }
        });
        panelHead.addView(panelClose);
        panel.addView(panelHead);

        View line = new View(this);
        line.setBackgroundColor(Ui.LINE);
        panel.addView(line, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(this, 0.8f))));

        ScrollView scroll = new ScrollView(this);
        panelBody = new LinearLayout(this);
        panelBody.setOrientation(LinearLayout.VERTICAL);
        panelBody.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 30));
        scroll.addView(panelBody);
        panel.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(
                panelW, ViewGroup.LayoutParams.MATCH_PARENT);
        rootFrame.addView(panel, plp);

        settingsPanel = new FrameLayout(this);
        settingsPanel.setBackgroundColor(Ui.BG);
        ScrollView ssc = new ScrollView(this);
        settingsBody = new LinearLayout(this);
        settingsBody.setOrientation(LinearLayout.VERTICAL);
        settingsBody.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 24));
        ssc.addView(settingsBody);
        settingsPanel.addView(ssc, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(
                (int) (getResources().getDisplayMetrics().widthPixels * 0.88f),
                ViewGroup.LayoutParams.MATCH_PARENT);
        slp.gravity = Gravity.RIGHT;
        rootFrame.addView(settingsPanel, slp);
        settingsPanel.post(new Runnable() {
            public void run() {
                settingsPanel.setTranslationX(settingsPanel.getWidth());
            }
        });

        setContentView(rootFrame);

        buildAxisChips();
        updateGroupBtn();
        updateListIcon();
        syncScopeUi();
        hideFromGallery();

        // ---------- 交互 ----------
        jmBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                switchScope();
            }
        });
        jmBtn.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) {
                SitePage.show(MainActivity.this, q);
                return true;
            }
        });
        searchBar.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                search.requestFocus();
                search.setSelection(search.getText().length());
                try {
                    android.view.inputmethod.InputMethodManager im =
                            (android.view.inputmethod.InputMethodManager)
                                    getSystemService(INPUT_METHOD_SERVICE);
                    if (im != null) {
                        im.showSoftInput(search, 0);
                    }
                } catch (Throwable ignored) {
                }
            }
        });
        clearBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                search.setText("");
                q = "";
                if (jmMode || ehMode) {
                    searchJm("");
                } else {
                    reload();
                }
                search.requestFocus();
            }
        });
        likeBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                jmSortLikes = !jmSortLikes;
                likeBtn.setText(jmSortLikes ? "♥ 热度↓" : "♥ 热度");
                likeBtn.setTextColor(jmSortLikes ? Ui.ACCENT : Ui.TEXT2);
                if (jmMode && !jmItems.isEmpty()) {
                    sortJmItems();
                    if (jmAdapter != null) {
                        jmAdapter.notifyDataSetChanged();
                    }
                    stat.setText("JM 结果 " + jmItems.size() + " 条"
                            + (jmSortLikes ? "（按爱心排序）" : ""));
                }
            }
        });
        sortBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                showSortDialog();
            }
        });
        histBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                showHistoryPage();
            }
        });
        netBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                String kw = q == null ? "" : q.trim();
                if (kw.length() == 0) {
                    Ui.toast(MainActivity.this, "先在搜索框里输入关键词");
                    return;
                }
                JmWeb.openSearch(MainActivity.this, curBase(), kw);
            }
        });
        moreBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                showMoreMenu();
            }
        });
        setBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                openSettingsPanel();
            }
        });
        groupBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                openDrawer();
            }
        });
        listBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                try {
                    final int first = grid == null ? 0 : grid.getFirstVisiblePosition();
                    final View topChild = grid == null || grid.getChildCount() == 0
                            ? null : grid.getChildAt(0);
                    final int top = topChild == null ? 0 : topChild.getTop();
                    listMode = !listMode;
                    getSharedPreferences("ui", MODE_PRIVATE).edit()
                            .putBoolean("list", listMode).apply();
                    updateListIcon();
                    rebuildGrid();
                    reload();
                    grid.setAlpha(0f);
                    grid.animate().alpha(1f).setDuration(160).start();
                    final GridView g = grid;
                    g.post(new Runnable() {
                        public void run() {
                            try {
                                g.setSelectionFromTop(first, top);
                            } catch (Exception ignored) {
                            }
                        }
                    });
                } catch (Throwable t) {
                    Dbg.ex("switchShelf", t);
                    Ui.toast(MainActivity.this, "切换失败：" + t.getClass().getSimpleName());
                }
            }
        });

        search.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) {
                if (search.getText().toString().trim().length() > 0) {
                    return false;   // 有输入时保留系统的选中/复制
                }
                showHistory();
                return true;
            }
        });
        search.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int actionId, KeyEvent e) {
                boolean go = actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                        || actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE
                        || (e != null && e.getKeyCode() == KeyEvent.KEYCODE_ENTER);
                if (!go) {
                    return false;
                }
                hideKeyboard();
                q = search.getText().toString();
                if (pendingReload != null) {
                    ui.removeCallbacks(pendingReload);
                }
                if (jmMode || ehMode) {
                    searchJm(q);
                } else {
                    reload();
                }
                ui.removeCallbacks(histTask);
                ui.postDelayed(histTask, 900);
                return true;
            }
        });
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            public void afterTextChanged(Editable s) {
                q = s.toString();
                if (clearBtn != null) {
                    clearBtn.setVisibility(q.length() > 0 ? View.VISIBLE : View.GONE);
                }
                if (pendingReload != null) {
                    ui.removeCallbacks(pendingReload);
                }
                pendingReload = new Runnable() {
                    public void run() {
                        ui.removeCallbacks(histTask);
                        ui.postDelayed(histTask, 1500);
                        // 输入时不把列表弹回顶部，否则每敲一个字都跳一下
                        keepScroll = true;
                        if (jmMode || ehMode) {
                            searchJm(q);
                        } else {
                            reload();
                        }
                        keepScroll = false;
                    }
                };
                ui.postDelayed(pendingReload, 280);
            }
        });
    }


    /** 状态栏 / 导航栏跟着主题走，深色界面不再顶一条亮边 */
    private void styleWindow() {
        try {
            getWindow().setStatusBarColor(Ui.BG);
            getWindow().setNavigationBarColor(Ui.BG);
            if (Build.VERSION.SDK_INT >= 23) {
                View dv = getWindow().getDecorView();
                int flags = dv.getSystemUiVisibility();
                boolean light = store != null && store.lightTheme();
                if (light) {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                } else {
                    flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                }
                if (Build.VERSION.SDK_INT >= 26) {
                    if (light) {
                        flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                    } else {
                        flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                    }
                }
                dv.setSystemUiVisibility(flags);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 新建一个网格（切换排列时整只重建，GridView 运行中改列数会失效） */
    private void rebuildGrid() {
        int idx = contentRoot.indexOfChild(grid);
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) grid.getLayoutParams();
        contentRoot.removeView(grid);
        grid = createGrid();
        contentRoot.addView(grid, idx, lp);
    }

    private GridView createGrid() {
        int cols = (jmMode || ehMode || listMode) ? 1 : finalCols;
        GridView g = new GridView(this);
        g.setNumColumns(cols);
        g.setHorizontalSpacing(Ui.dp(this, 10));
        g.setVerticalSpacing(Ui.dp(this, 10));
        g.setPadding(Ui.dp(this, 10), Ui.dp(this, 4), Ui.dp(this, 10), Ui.dp(this, 24));
        g.setClipToPadding(false);
        g.setBackgroundColor(Ui.BG);
        g.setVerticalScrollBarEnabled(false);
        g.setScrollingCacheEnabled(true);
        g.setSmoothScrollbarEnabled(true);
        g.setAnimationCacheEnabled(false);
        g.setOverScrollMode(View.OVER_SCROLL_NEVER);
        g.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        if (jmMode || ehMode) {
            jmAdapter = new JmAdapter();
            g.setAdapter(jmAdapter);
            g.setOnItemClickListener(new AdapterView.OnItemClickListener() {
                public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                    openJmItem(position);
                }
            });
        } else {
            adapter = new GridAdapter();
            g.setAdapter(adapter);
            g.setOnItemClickListener(new AdapterView.OnItemClickListener() {
                public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                    Object obj = parent.getItemAtPosition(position);
                    if (selectMode && obj instanceof Book) {
                        Book sb = (Book) obj;
                        if (selected.contains(sb.dir)) {
                            selected.remove(sb.dir);
                        } else {
                            selected.add(sb.dir);
                        }
                        refreshSelectBar();
                        adapter.notifyDataSetChanged();
                        return;
                    }
                    if (obj instanceof org.json.JSONObject) {
                        openJmFavCard((org.json.JSONObject) obj);
                        return;
                    }
                    openBook(position - jmFavs.size());
                }
            });
        }
        g.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            public boolean onItemLongClick(AdapterView<?> parent, View view, int position, long id) {
                if (position >= list.size() || selectMode || jmMode || ehMode) {
                    return true;   // 在线结果是另一套索引，别拿它去开本地长按菜单
                }
                if (dragMode && !listMode) {
                    ClipData data = ClipData.newPlainText("pos", String.valueOf(position));
                    View.DragShadowBuilder shadow = new View.DragShadowBuilder(view);
                    view.startDragAndDrop(data, shadow, Integer.valueOf(position), 0);
                    return true;
                }
                openCardMenu(list.get(position));
                return true;
            }
        });
        g.setOnDragListener(new View.OnDragListener() {
            public boolean onDrag(View v, DragEvent ev) {
                if (ev.getAction() == DragEvent.ACTION_DROP) {
                    Object local = ev.getLocalState();
                    if (!(local instanceof Integer)) {
                        return true;
                    }
                    int from = ((Integer) local).intValue();
                    int to = grid.pointToPosition((int) ev.getX(), (int) ev.getY());
                    if (from >= 0 && from < list.size() && to >= 0 && to < list.size() && from != to) {
                        reorderTo(list.get(from), list.get(to));
                    }
                    return true;
                }
                return true;
            }
        });
        g.setOnScrollListener(new android.widget.AbsListView.OnScrollListener() {
            public void onScrollStateChanged(android.widget.AbsListView v, int st) {
                boolean was = gridScrolling;
                gridScrolling = st != android.widget.AbsListView.OnScrollListener.SCROLL_STATE_IDLE;
                if (was && !gridScrolling) {
                    if ((jmMode || ehMode) && jmAdapter != null) {
                        jmAdapter.notifyDataSetChanged();
                    } else if (adapter != null) {
                        adapter.notifyDataSetChanged();
                    }
                }
            }

            public void onScroll(android.widget.AbsListView v, int first, int visible, int total) {
                if (jmMode || ehMode) {
                    if (jmMode && first + visible >= total - 3 && total > 0 && !jmLoading) {
                        loadMoreJm();
                    }
                    return;
                }
                if (shown < list.size() && first + visible >= shown - 6) {
                    shown = Math.min(list.size(), shown + 60);
                    adapter.notifyDataSetChanged();
                }
            }
        });
        return g;
    }

    private LinearLayout.LayoutParams marginLeft(int dp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.leftMargin = Ui.dp(this, dp);
        return p;
    }

    private TextView textButton(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Ui.TEXT);
        tv.setTextSize(13);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(Ui.inset(this, 12));
        tv.setPadding(Ui.dp(this, 14), Ui.dp(this, 9), Ui.dp(this, 14), Ui.dp(this, 9));
        Ui.press(tv);
        return tv;
    }

    private void buildAxisChips() {
        axisRow.removeAllViews();
        final String[] names;
        final String[] keys;
        if (jmMode || ehMode) {
            names = new String[]{"站内", "作品", "作者", "标签", "角色"};
            keys = null;
        } else {
            names = AXES_LABEL;
            keys = AXES;
        }
        for (int k = 0; k < names.length; k++) {
            final int idx = k;
            boolean on = keys == null ? (jmMode && jmMainTag == k) : axis.equals(keys[k]);
            TextView chip = Ui.chip(this, names[k], on);
            chip.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if (keys == null) {
                        jmMainTag = idx;
                        buildAxisChips();
                        if (jmQuery.length() > 0) {
                            jmPage = 1;
                            searchJm(jmQuery);
                        }
                    } else {
                        axis = keys[idx];
                        group = "";
                        buildAxisChips();
                        updateGroupBtn();
                        reload();
                    }
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = Ui.dp(this, 7);
            axisRow.addView(chip, lp);
        }
    }

    private String axisLabel() {
        for (int k = 0; k < AXES.length; k++) {
            if (AXES[k].equals(axis)) {
                return AXES_LABEL[k];
            }
        }
        return AXES_LABEL[0];
    }

    /** 列表为空时给一句人话，而不是一片黑 */
    private void refreshEmptyState() {
        if (emptyBox == null) {
            return;
        }
        boolean online = jmMode || ehMode;
        boolean empty = online
                ? (jmItems.isEmpty() && !jmLoading)
                : (list.isEmpty() && jmFavs.isEmpty());
        if (!empty) {
            emptyBox.setVisibility(View.GONE);
            return;
        }
        if (online) {
            emptyTitle.setText(jmMode ? "JM 站内搜索" : "EH 搜索");
            emptySub.setText("输入关键词，结果会出现在这里。\n"
                    + "点左上角的来源标签可以切回本地书架。");
        } else if (q != null && q.trim().length() > 0) {
            emptyTitle.setText("没有搜到");
            emptySub.setText("换个关键词试试：作者名、标签、或者数字 ID。");
        } else {
            emptyTitle.setText("书架还是空的");
            emptySub.setText("设置里加一个漫画目录，\n或者把旧手机的 /sdcard/天鹅绒房间/ 拷过来");
        }
        emptyBox.setVisibility(View.VISIBLE);
    }

    /** 分组条：看起来像状态，点开就是抽屉 */
    private void updateGroupBtn() {
        if (groupBtn == null) {
            return;
        }
        String sub;
        if ("all".equals(axis)) {
            sub = "全部";
        } else if (group.length() == 0) {
            sub = "不限";
        } else if ("__none__".equals(group)) {
            sub = "未标签";
        } else {
            sub = store.labelFor(axis, group);
        }
        boolean narrowed = !"all".equals(axis) && group.length() > 0;
        if ("all".equals(axis)) {
            groupBtn.setText("全部分组");
            groupBtn.setTextColor(Ui.TEXT2);
        } else {
            groupBtn.setText(axisLabel() + " · " + sub);
            groupBtn.setTextColor(narrowed ? Ui.ACCENT : Ui.TEXT2);
        }
    }

    // ---------------- 侧栏 ----------------

    /** 设置面板是否处于打开/半开状态 */
    private boolean settingsOpened() {
        return settingsVisible;
    }

    private void openDrawer() {
        if (drawerOpen) {
            return;
        }
        drawerOpen = true;
        buildPanelBody();
        panel.setTranslationX(-panelW);
        panel.setVisibility(View.VISIBLE);
        panel.animate().translationX(0f).setDuration(200)
                .setInterpolator(new DecelerateInterpolator()).start();
        scrim.setVisibility(View.VISIBLE);
        scrim.animate().alpha(1f).setDuration(200).start();
    }

    private void closeDrawer() {
        if (!drawerOpen) {
            return;
        }
        drawerOpen = false;
        panel.animate().translationX(-panelW).setDuration(180)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(new Runnable() {
                    public void run() {
                        panel.setVisibility(View.GONE);
                    }
                }).start();
        scrim.animate().alpha(0f).setDuration(180).withEndAction(new Runnable() {
            public void run() {
                scrim.setVisibility(View.GONE);
            }
        }).start();
    }

    /** 标签管理：重命名 / 删除 */
    private void showTagManager() {
        final java.util.List<String> tags = new ArrayList<String>(new java.util.TreeSet<String>(store.tagsAll(null)));
        if (tags.isEmpty()) {
            Ui.toast(this, "还没有标签");
            return;
        }
        final String[] names = tags.toArray(new String[0]);
        final int[] counts = new int[names.length];
        for (int i = 0; i < names.length; i++) {
            int n = 0;
            for (Book b : store.books) {
                if (store.tagsAll(b).contains(names[i])) {
                    n++;
                }
            }
            counts[i] = n;
        }
        String[] labels = new String[names.length];
        for (int i = 0; i < names.length; i++) {
            labels[i] = Tr.tag(names[i]) + "  (" + counts[i] + ")";
        }
        new AlertDialog.Builder(this)
                .setTitle("标签（" + names.length + "）")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, final int which) {
                        new AlertDialog.Builder(MainActivity.this)
                                .setTitle(names[which])
                                .setItems(new String[]{"重命名", "删除"}, new DialogInterface.OnClickListener() {
                                    public void onClick(DialogInterface dd, int w) {
                                        if (w == 0) {
                                            final EditText et = new EditText(MainActivity.this);
                                            et.setText(names[which]);
                                            new AlertDialog.Builder(MainActivity.this)
                                                    .setTitle("重命名为")
                                                    .setView(et)
                                                    .setPositiveButton("确定", new DialogInterface.OnClickListener() {
                                                        public void onClick(DialogInterface d3, int w3) {
                                                            String nn = et.getText().toString().trim();
                                                            if (nn.length() > 0) {
                                                                store.renameTag(names[which], nn);
                                                                reload();
                                                            }
                                                        }
                                                    })
                                                    .setNegativeButton("取消", null)
                                                    .show();
                                        } else {
                                            store.deleteTag(names[which]);
                                            reload();
                                            Ui.toast(MainActivity.this, "已删除标签");
                                        }
                                    }
                                })
                                .show();
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void buildPanelBody() {
        panelBody.removeAllViews();

        TextView editTagsRow = panelRow("编辑标签…", false);
        editTagsRow.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                closeDrawer();
                showTagManager();
            }
        });
        panelBody.addView(editTagsRow);
        panelBody.addView(section("按什么分"));
        for (int k = 0; k < AXES.length; k++) {
            final String key = AXES[k];
            boolean on = axis.equals(key);
            TextView row = panelRow(AXES_LABEL[k] + (on ? "  ✓" : ""), on);
            row.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    axis = key;
                    group = "";
                    buildAxisChips();
                    updateGroupBtn();
                    buildPanelBody();
                    reload();
                }
            });
            panelBody.addView(row);
        }

        panelBody.addView(section(axisLabel() + " 分组"));
        TextView none = panelRow("不限", group.length() == 0);
        none.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                group = "";
                updateGroupBtn();
                closeDrawer();
                reload();
            }
        });
        panelBody.addView(none);

        if ("all".equals(axis)) {
            return;
        }
        Map<String, Integer> groups = store.groups(axis);
        List<Map.Entry<String, Integer>> items =
                new ArrayList<Map.Entry<String, Integer>>(groups.entrySet());
        Collections.sort(items, new Comparator<Map.Entry<String, Integer>>() {
            public int compare(Map.Entry<String, Integer> a, Map.Entry<String, Integer> b) {
                return b.getValue().intValue() - a.getValue().intValue();
            }
        });
        for (final Map.Entry<String, Integer> e : items) {
            String label = store.labelFor(axis, e.getKey());
            boolean on = group.equals(e.getKey());
            String note = store.groupNote(axis, e.getKey());
            final String show = label + "   " + e.getValue()
                    + (note.length() > 0 ? "\n（" + note + "）" : "");
            TextView row = panelRow(show, on);
            row.setSingleLine(false);
            row.setMaxLines(3);
            row.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    group = e.getKey();
                    updateGroupBtn();
                    closeDrawer();
                    reload();
                }
            });
            row.setOnLongClickListener(new View.OnLongClickListener() {
                public boolean onLongClick(View v) {
                    editGroupNote(e.getKey());
                    return true;
                }
            });
            panelBody.addView(row);
        }
    }

    /** 给某个作者/标签分组写感想（长按侧栏条目） */
    private void editGroupNote(final String key) {
        final String shown = "__none__".equals(key) ? "未标签" : key;
        final EditText input = new EditText(this);
        input.setText(store.groupNote(axis, key));
        input.setHint("写点关于这个分组的感想");
        input.setHintTextColor(Ui.TEXT3);
        input.setTextColor(Ui.TEXT);
        input.setTextSize(14);
        input.setMinLines(2);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setBackground(Ui.rounded(Ui.CARD2, 10, this));
        input.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);

        LinearLayout box = new LinearLayout(this);
        box.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 16), 0);
        box.addView(input);

        new AlertDialog.Builder(this)
                .setTitle("感想 · " + shown)
                .setView(box)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        store.setGroupNote(axis, key, input.getText().toString());
                        buildPanelBody();
                        Ui.toast(MainActivity.this, "已保存");
                    }
                })
                .setNeutralButton("清空", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        store.setGroupNote(axis, key, "");
                        buildPanelBody();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private TextView section(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Ui.TEXT3);
        tv.setTextSize(11);
        tv.setLetterSpacing(0.08f);
        tv.setPadding(Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 6));
        return tv;
    }

    private TextView panelRow(String text, boolean selected) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(14);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setTextColor(selected ? Ui.ACCENT : Ui.TEXT);
        tv.setPadding(Ui.dp(this, 12), Ui.dp(this, 11), Ui.dp(this, 12), Ui.dp(this, 11));
        tv.setBackground(Ui.rounded(selected ? Ui.ACCENT_BG : Color.TRANSPARENT, 11, this));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(this, 3);
        tv.setLayoutParams(lp);
        return tv;
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && drawerOpen) {
            closeDrawer();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_BACK && settingsOpened()) {
            closeSettingsPanel();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_BACK && selectMode) {
            exitSelectMode();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_BACK && search != null && search.hasFocus()) {
            hideKeyboard();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    // ---------------- 数据 ----------------

    private void reload() {
        list.clear();
        list.addAll(store.query(q, axis, group, sort));
        if ("name".equals(sort)) {
            final java.text.Collator col = java.text.Collator.getInstance(java.util.Locale.CHINA);
            col.setStrength(java.text.Collator.PRIMARY);
            java.util.Collections.sort(list, new java.util.Comparator<Book>() {
                public int compare(Book a, Book b) {
                    return col.compare(a.title, b.title);
                }
            });
        }
        jmFavs.clear();
        if (!jmMode && !ehMode) {   // 收藏卡常驻书架顶部；已经下载进书架的不再重复显示
            org.json.JSONArray favs = store.jmFav();
            for (int i = 0; i < favs.length(); i++) {
                org.json.JSONObject o = favs.optJSONObject(i);
                if (o == null) {
                    continue;
                }
                String fid = o.optString("id", "");
                if (fid.length() > 0 && (store.bookOfJm(fid) != null
                        || store.bookOfDir("/eh/" + fid + "-") != null)) {
                    continue;
                }
                jmFavs.add(o);
            }
        }
        // 「同名合并」排序：归一标题相同的只留一本（优先页数多的、其次是本地已有的）
        if ("same".equals(sort) && list.size() > 1) {
            java.util.LinkedHashMap<String, Book> keep =
                    new java.util.LinkedHashMap<String, Book>();
            for (Book b : list) {
                String k = Store.sameKey(b.title);
                if (k.length() == 0) {
                    k = b.dir;
                }
                Book old = keep.get(k);
                if (old == null || b.pages > old.pages) {
                    keep.put(k, b);
                }
            }
            list.clear();
            list.addAll(keep.values());
        }
        shown = Math.min(list.size(), 60);
        int pages = 0;
        for (Book b : list) {
            pages += b.pages;
        }
        if (q.trim().length() > 0) {
            stat.setText(list.isEmpty()
                    ? "没有匹配的漫画（已在全部分组里搜过）"
                    : "搜索到 " + list.size() + " 套 · " + pages + " 页（全部分组）");
        } else {
            stat.setText(list.size() + " 套 · " + pages + " 页 · " + sortLabel()
                    + (dragMode ? " · 拖动模式（长按卡片拖动）" : ""));
        }
        updateGroupBtn();
        adapter.notifyDataSetChanged();        updateGroupBtn();
        adapter.notifyDataSetChanged();
        if (!list.isEmpty() && !keepScroll) {
            grid.setSelection(0);
        }
        keepScroll = false;
        refreshEmptyState();
    }

    private String sortLabel() {
        for (int k = 0; k < SORT_KEYS.length; k++) {
            if (SORT_KEYS[k].equals(sort)) {
                return SORT_LABEL[k];
            }
        }
        return SORT_LABEL[0];
    }

    /** 直接打开一本已入库的书（JM 已下载的作品也走这里） */
    void openLocalBook(Book b) {
        if (b == null) {
            Ui.toast(this, "本地还没这本书");
            return;
        }
        store.markRead(b);
        Intent it = new Intent(this, ReaderActivity.class);
        it.putExtra("index", b.i);
        startActivity(it);
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    }

    /** 已经是下载好的 JM 作品就直接读，没有再给详情 */
    private boolean readIfDownloaded(String jmId) {
        Book b = store.bookOfJm(jmId);
        if (b != null) {
            openLocalBook(b);
            return true;
        }
        return false;
    }

    private void openBook(int position) {
        if (position >= list.size()) {
            return;
        }
        final Book b = list.get(position);
        if (!"pdf".equals(b.kind) && b.pages > 0 && store.imageFile(b.i, 1) == null) {
            new AlertDialog.Builder(this)
                    .setTitle("读不到图片")
                    .setMessage("确认已授予「所有文件访问权限」，并且这个文件夹里确实有图片：\n"
                            + b.dir)
                    .setPositiveButton("去授权", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) {
                            askStorage();
                        }
                    })
                    .setNegativeButton("关闭", null)
                    .show();
            return;
        }
        Intent it = new Intent(this, ReaderActivity.class);
        it.putExtra("index", b.i);
        startActivity(it);
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    }

    private int searchToken;

    /** 搜索入口：EH / 数字 ID 走原路径，普通关键词走站点搜索页（套壳，结果全、带缩略图） */
    private void searchJm(final String kw) {
        final String k = kw == null ? "" : kw.trim();
        if (k.length() == 0) {
            jmItems.clear();
            if (jmAdapter != null) {
                jmAdapter.notifyDataSetChanged();
            }
            stat.setText("输入关键词搜索（支持 标签A+标签B、作者名、数字ID）");
            return;
        }
        if (ehMode) {
            searchEh(k);
            return;
        }
        String digits = k.replaceAll("[^0-9]", "");
        boolean looksId = digits.length() >= 5 && digits.length() >= k.length() - 2;
        if (looksId) {
            searchJmHttp(k);          // 数字 ID 直接查专辑页更准
            return;
        }
        final int token = ++searchToken;
        jmQuery = k;
        jmItems.clear();
        if (jmAdapter != null) {
            jmAdapter.notifyDataSetChanged();
        }
        stat.setText("JM 搜索中（站点页面）…");
        JmWeb.search(this, curBase(), k, jmMainTag, 5, new JmWeb.SearchCb() {
            public void onPage(int page, List<JmClient.Item> items, boolean done, String note) {
                if (token != searchToken) {
                    return;
                }
                if (items != null && items.size() > 0) {
                    jmItems.addAll(items);
                    sortJmItems();
                    if (jmAdapter != null) {
                        jmAdapter.notifyDataSetChanged();
                    }
                }
                if (!done && page >= 1) {
                    stat.setText("JM 结果 " + jmItems.size() + " 条（正在取第 " + (page + 1) + " 页…）");
                }
                if (done) {
                    if (jmItems.isEmpty()) {
                        Dbg.log("web search empty -> http fallback: " + note);
                        searchJmHttp(k);
                    } else {
                        jmPage = page;
                        jmHasMore = false;
                        stat.setText("JM 结果 " + jmItems.size() + " 条（网页 " + page + " 页）");
                        grid.setSelection(0);
                    }
                }
            }
        });
    }

    /** HTTP 直连搜索（数字 ID / 网页搜索结果为空时兜底） */
    private void searchJmHttp(final String kw) {
        final String k = kw == null ? "" : kw.trim();
        if (k.length() == 0) {
            jmItems.clear();
            if (jmAdapter != null) {
                jmAdapter.notifyDataSetChanged();
            }
            stat.setText("输入关键词搜索 JM（支持 标签A+标签B、作者名、数字ID）");
            return;
        }
        jmQuery = k;
        jmHasMore = true;
        if (ehMode) {
            searchEh(k);
            return;
        }
        stat.setText("JM 搜索中…（站点：" + curBase() + "）");
        pool.execute(new Runnable() {
            public void run() {
                final StringBuilder err = new StringBuilder();
                final List<JmClient.Item> found = new ArrayList<JmClient.Item>();
                JmClient client = new JmClient();
                client.setCookie(store.jmCookie());
                final String norm = k.replaceAll("[，、/／|]", "+").replaceAll("\\s*\\+\\s*", "+");
                final String digits = k.replaceAll("[^0-9]", "");
                boolean looksId = digits.length() >= 5 && digits.length() >= k.length() - 2;
                if (looksId) {
                    JmClient.Item one = client.albumById(digits, err);
                    if (one.title.length() > 0) {
                        found.add(one);
                    } else {
                        found.addAll(client.search(norm, err));   // ID 查不到退回关键词
                    }
                } else {
                    // 多种写法依次尝试：原样 → 去空格 → 空格转加号 → 小写 → 逐词收窄
                    java.util.LinkedHashSet<String> variants = new java.util.LinkedHashSet<String>();
                    variants.add(norm);
                    variants.add(norm.replace(" ", "+"));
                    if (norm.contains(" ")) {
                        String[] w = norm.split(" ");
                        if (w.length > 1) {
                            variants.add(w[0]);
                        }
                    }
                    int[] tagOrder = jmMainTag == 3 ? new int[]{3, 0}
                            : jmMainTag == 2 ? new int[]{2, 0}
                            : new int[]{jmMainTag, 0};
                    outer:
                    for (String v : variants) {
                        if (v.trim().length() == 0) {
                            continue;
                        }
                        for (int tg : tagOrder) {
                            List<JmClient.Item> r = client.search(v, tg, 1, new StringBuilder());
                            if (!r.isEmpty()) {
                                found.addAll(r);
                                Dbg.log("jm hit variant=" + v + " tag=" + tg + " n=" + r.size());
                                break outer;
                            }
                        }
                    }
                }
                ui.post(new Runnable() {
                    public void run() {
                        jmItems.clear();
                        jmItems.addAll(found);
                        sortJmItems();
                        if (jmAdapter != null) {
                            jmAdapter.notifyDataSetChanged();
                        }
                        stat.setText(found.isEmpty()
                                ? ("JM：" + (err.length() > 0 ? err.toString() : "没有结果"))
                                : ("JM 结果 " + found.size() + " 条"
                                + (looksId ? "（ID " + digits + "）" : "")
                                + (jmSortLikes ? " · 按爱心" : "") + "（点按看详情）"));
                    }
                });
            }
        });
    }

    /** EH 搜索（EhViewer 那套站点），结果塞进同一个列表 */
    private void searchEh(final String k) {
        stat.setText("EH 搜索中…");
        pool.execute(new Runnable() {
            public void run() {
                final StringBuilder err = new StringBuilder();
                EhClient c = new EhClient();
                c.setCookie(store.ehCookie());
                final List<EhClient.Item> got = c.search(k, 0, err);
                ui.post(new Runnable() {
                    public void run() {
                        jmItems.clear();
                        for (EhClient.Item e : got) {
                            JmClient.Item it = new JmClient.Item();
                            it.src = "eh";
                            it.id = e.gid;
                            it.token = e.token;
                            it.title = e.title;
                            it.cover = e.thumb;
                            it.likes = e.pages;
                            it.tags = e.category;
                            jmItems.add(it);
                        }
                        if (jmAdapter != null) {
                            jmAdapter.notifyDataSetChanged();
                        }
                        stat.setText(jmItems.isEmpty()
                                ? "EH：没搜到" + (err.length() > 0 ? "（" + err + "）" : "")
                                : "EH 结果 " + jmItems.size() + " 条");
                        if (!jmItems.isEmpty()) {
                            grid.setSelection(0);
                        }
                    }
                });
            }
        });
    }

    private boolean jmLoading;
    /** 列表正在滑动：只显示已缓存封面，停下再补齐（滚动更顺，也不浪费流量） */
    private boolean gridScrolling;

    /** JM 结果翻页 */
    private boolean jmHasMore = true;

    private void loadMoreJm() {
        if (jmLoading || jmQuery.length() == 0 || !jmHasMore || jmItems.isEmpty()) {
            return;
        }
        jmLoading = true;
        final int next = jmPage + 1;
        pool.execute(new Runnable() {
            public void run() {
                final StringBuilder err = new StringBuilder();
                final List<JmClient.Item> more = new JmClient()
                        .search(jmQuery, jmMainTag, next, err);
                ui.post(new Runnable() {
                    public void run() {
                        jmLoading = false;
                        if (more.isEmpty()) {
                            jmHasMore = false;
                            stat.setText("JM 结果 " + jmItems.size() + " 条（已到底，共 "
                                    + jmPage + " 页）");
                            return;
                        }
                        jmPage = next;
                        jmItems.addAll(more);
                        sortJmItems();
                        if (jmAdapter != null) {
                            jmAdapter.notifyDataSetChanged();
                        }
                        stat.setText("JM 结果 " + jmItems.size() + " 条（第 " + jmPage
                                + " 页，继续下滑加载）");
                    }
                });
            }
        });
    }

    /** 爱心排序（JM 结果） */
    private void sortJmItems() {
        if (!jmSortLikes) {
            return;
        }
        java.util.Collections.sort(jmItems, new java.util.Comparator<JmClient.Item>() {
            public int compare(JmClient.Item a, JmClient.Item b) {
                long la = parseLong(a.likes), lb = parseLong(b.likes);
                return Long.compare(lb, la);
            }
        });
    }

    private static long parseLong(String s) {
        try {
            return Long.parseLong(s.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    /** 列表里没给封面地址时，去专辑页取 og:image（只在缺封面时用，避免每行一个请求） */
    private final java.util.Map<String, String> albumCoverCache =
            new java.util.concurrent.ConcurrentHashMap<String, String>();

    private void loadAlbumCover(final String id, final ImageView view) {
        if (id == null || id.length() == 0) {
            return;
        }
        final Object tag = view.getTag();
        String cachedUrl = albumCoverCache.get(id);
        if (cachedUrl != null && cachedUrl.length() > 0) {
            Ui.loadNet(this, cachedUrl, view);
            return;
        }
        pool.execute(new Runnable() {
            public void run() {
                String u = "";
                try {
                    JmClient c = new JmClient();
                    c.setCookie(store.jmCookie());
                    String html = c.get(c.baseUrl() + "/album/" + id + "/");
                    java.util.regex.Matcher m = java.util.regex.Pattern
                            .compile("property=\"og:image\"[^>]{0,40}content=\"([^\"]+)\"")
                            .matcher(html);
                    if (!m.find()) {
                        m = java.util.regex.Pattern
                                .compile("content=\"([^\"]+)\"[^>]{0,40}property=\"og:image\"")
                                .matcher(html);
                        m.find();
                    }
                    if (m.group(1) != null) {
                        u = m.group(1);
                    }
                    if (u == null || u.length() == 0) {
                        java.util.regex.Matcher m2 = java.util.regex.Pattern
                                .compile("(?:data-original|data-src|src)=\"([^\"]*/media/[^\"]+)\"")
                                .matcher(html);
                        if (m2.find()) {
                            u = m2.group(1);
                        }
                    }
                } catch (Exception e) {
                    Dbg.log("album cover ex " + e.getClass().getSimpleName() + " " + id);
                }
                final String url = u == null ? "" : u;
                Dbg.log("album cover " + id + " -> " + url);
                if (url.length() > 0) {
                    albumCoverCache.put(id, url);
                }
                ui.post(new Runnable() {
                    public void run() {
                        if (url.length() == 0) {
                            return;
                        }
                        if (tag == null ? view.getTag() == null : tag.equals(view.getTag())) {
                            Ui.loadNet(MainActivity.this, url, view);
                        }
                    }
                });
            }
        });
    }

    /** 网络封面：统一走 Ui.loadNet（内存 + 磁盘缓存、多域名兜底、失败冷却） */
    private void loadNetCover(final String url, final ImageView view) {
        if (url == null || url.length() == 0 || view == null) {
            return;
        }
        Ui.loadNet(this, url, view);
    }

    private void openJmItem(int position) {
        if (position < jmItems.size()) {
            showJmDetail(jmItems.get(position));
        }
    }

    private void openJmFavCard(org.json.JSONObject o) {
        String jid = o.optString("id", "");
        if (jid.length() > 0 && readIfDownloaded(jid)) {
            return;
        }
        JmClient.Item it = new JmClient.Item();
        it.id = o.optString("id", "");
        it.title = o.optString("title", "");
        it.author = o.optString("author", "");
        it.cover = o.optString("cover", "");
        showJmDetail(it);
    }

    /** JM 详情：原生整屏视图（JmDetailSheet），不再是对话框 + 图片流 */
    private void showJmDetail(final JmClient.Item it) {
        new JmDetailSheet(this, it).show();
    }

    // ---------- 给 JmDetailSheet 用的回调 ----------

    void xDownload(JmClient.Item it) {
        if ("eh".equals(it.src)) {
            DlService.enqueueEh(this, it.id, it.token, it.title, it.cover);
            Ui.toast(this, "EH 已加入下载队列");
            DlPage.show(this, it.id);
            return;
        }
        downloadJm(it);
    }

    /** EH 作品看图：直接开站点画廊页 */
    void xWebView(JmClient.Item it) {
        if ("eh".equals(it.src)) {
            JmWeb.openUrl(this, "https://e-hentai.org/g/" + it.id + "/" + it.token + "/",
                    it.title);
        } else {
            JmWeb.openPhoto(this, curBase(), it.id, new java.util.ArrayList<String>(), 0);
        }
    }

    /** 已下载的 EH 作品直接读 */
    void xReadEh(JmClient.Item it) {
        Book b = store.bookOfDir("/eh/" + it.id + "-");
        if (b == null) {
            Ui.toast(this, "本地还没有，先下载");
            return;
        }
        openLocalBook(b);
    }

    boolean xDownloadedEh(JmClient.Item it) {
        return store.bookOfDir("/eh/" + it.id + "-") != null;
    }

    /** 详情页里点「阅读」：本地有就直接开 */
    void xRead(JmClient.Item it) {
        if (!readIfDownloaded(it.id)) {
            Ui.toast(this, "这本还没下载完，先用「JM 看图」或下载");
        }
    }

    boolean xDownloaded(JmClient.Item it) {
        return store.bookOfJm(it.id) != null || JmPaths.countIn(JmPaths.dirOf(it.id)) > 0;
    }

    void xPreview(JmClient.Item it, String pid) {
        previewJm(it, pid);
    }

    void xToggleFav(JmClient.Item it) {
        if (store.isJmFav(it.id)) {
            store.removeJmFav(it.id);
            Ui.toast(this, "已移出书柜");
        } else {
            store.addJmFav(it.id, it.title, it.author, it.cover);
            Ui.toast(this, "已加入书柜（未下载）");
        }
        reload();
    }

    /** 从详情里点作者/标签：切到 JM 模式再搜 */
    void xSearch(String kw, int mainTag) {
        jmMainTag = mainTag;
        jmMode = true;
        ehMode = false;
        syncScopeUi();
        buildAxisChips();
        rebuildGrid();
        if (likeBtn != null) {
            likeBtn.setVisibility(mainTag == 0 || mainTag == 1 ? View.VISIBLE : View.GONE);
        }
        searchJm(kw);
    }

    /** 下载整本：交给前台 Service 承托，界面在下载页看状态机 */
    private void downloadJm(final JmClient.Item it) {
        DlService.enqueue(this, it.id, it.title, it.author, it.cover, it.tags);
        Ui.toast(this, "已加入下载队列（前台下载，退出也不断）");
        DlPage.show(this, it.id);
    }

    private android.app.NotificationManager nm() {
        return (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
    }

    private void notifyProgress(int id, String title, int pct, String text) {
        try {
            android.app.NotificationManager m = nm();
            if (m == null) {
                return;
            }
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                android.app.NotificationChannel ch = new android.app.NotificationChannel(
                        "jm_dl", "JM 下载", android.app.NotificationManager.IMPORTANCE_LOW);
                m.createNotificationChannel(ch);
            }
            android.app.Notification.Builder b = android.os.Build.VERSION.SDK_INT >= 26
                    ? new android.app.Notification.Builder(this, "jm_dl")
                    : new android.app.Notification.Builder(this);
            b.setContentTitle(title)
                    .setContentText(text)
                    .setSmallIcon(android.R.drawable.stat_sys_download)
                    .setProgress(100, pct, false)
                    .setOngoing(pct < 100);
            m.notify(id, b.build());
        } catch (Exception ignored) {
        }
    }

    private boolean downloadTo(String url, File out, String referer) {
        try {
            java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13)");
            c.setRequestProperty("Referer", referer);
            InputStream in = c.getInputStream();
            FileOutputStream fos = new FileOutputStream(out);
            byte[] buf = new byte[65536];
            int r;
            while ((r = in.read(buf)) > 0) {
                fos.write(buf, 0, r);
            }
            in.close();
            fos.close();
            return out.length() > 0;
        } catch (Exception e) {
            return false;
        }
    }

    /** 书柜里的 JM 收藏卡：未下载时显示标记，点击进入详情下载 */
    /** 书架顶部的收藏卡（还没下载的作品） */
    private class JmCard extends LinearLayout {
        final FrameLayout cover;
        final ImageView img;
        final TextView title, author, tag;
        final TextView badge;
        String coverUrl = "";
        String fid = "";

        JmCard() {
            super(MainActivity.this);
            setOrientation(VERTICAL);
            setBackground(Ui.card(MainActivity.this, 14));
            setClipToOutline(true);
            cover = new FrameLayout(MainActivity.this);
            cover.setBackgroundColor(Ui.CARD2);
            img = new ImageView(MainActivity.this);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            cover.addView(img, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            badge = new TextView(MainActivity.this);
            badge.setTextSize(9);
            badge.setTextColor(Color.WHITE);
            badge.setBackground(Ui.rounded(Ui.alpha(Color.BLACK, 0.55f), 7, MainActivity.this));
            badge.setPadding(Ui.dp(MainActivity.this, 5), Ui.dp(MainActivity.this, 1),
                    Ui.dp(MainActivity.this, 5), Ui.dp(MainActivity.this, 1));
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.gravity = Gravity.BOTTOM | Gravity.START;
            blp.leftMargin = Ui.dp(MainActivity.this, 5);
            blp.bottomMargin = Ui.dp(MainActivity.this, 5);
            cover.addView(badge, blp);
            addView(cover, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, colH));

            LinearLayout meta = new LinearLayout(MainActivity.this);
            meta.setOrientation(VERTICAL);
            meta.setPadding(Ui.dp(MainActivity.this, 8), Ui.dp(MainActivity.this, 7),
                    Ui.dp(MainActivity.this, 8), Ui.dp(MainActivity.this, 9));
            title = new TextView(MainActivity.this);
            title.setTextSize(12);
            title.setTextColor(Ui.TEXT);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            author = new TextView(MainActivity.this);
            author.setTextSize(10);
            author.setTextColor(Ui.TEXT2);
            author.setSingleLine(true);
            author.setPadding(0, Ui.dp(MainActivity.this, 3), 0, 0);
            tag = new TextView(MainActivity.this);
            tag.setTextSize(10);
            tag.setTextColor(Ui.GOLD);
            tag.setSingleLine(true);
            tag.setEllipsize(TextUtils.TruncateAt.END);
            tag.setPadding(0, Ui.dp(MainActivity.this, 2), 0, 0);
            meta.addView(title);
            meta.addView(author);
            meta.addView(tag);
            addView(meta);
        }

        void bind(final org.json.JSONObject o) {
            fid = o.optString("id", "");
            coverUrl = o.optString("cover", "");
            title.setText(o.optString("title", "JM " + fid));
            String au = o.optString("author", "");
            author.setText(au.length() > 0 ? Tr.artist(au) : "未知作者");
            Book local = store.bookOfJm(fid);
            if (local == null && fid.length() > 0) {
                local = store.bookOfDir("/eh/" + fid + "-");
            }
            boolean gone = store.jmFavMissing(fid);
            badge.setText(local != null ? "已下载" : "未下载");
            badge.setBackground(Ui.rounded(
                    local != null ? Ui.alpha(Ui.OK, 0.85f) : Ui.alpha(Color.BLACK, 0.55f),
                    7, MainActivity.this));
            tag.setText(gone ? "站点已删 · 本地保留" : "在线作品 · 点开详情");
            final Book localBook = local;
            setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if (localBook != null) {
                        openLocalBook(localBook);
                    } else {
                        openJmFavCard(o);
                    }
                }
            });
            Ui.press(this);
            img.setTag(coverUrl);
            img.setBackground(Ui.coverPlaceholder(fid, MainActivity.this));
            if (gridScrolling) {
                if (!Ui.showCached(coverUrl, img)) {
                    img.setImageDrawable(null);
                }
            } else {
                boolean usableC = coverUrl.length() > 0 && coverUrl.indexOf("blank") < 0
                        && coverUrl.indexOf("placeholder") < 0
                        && !coverUrl.startsWith("data:");
                if (usableC) {
                    Ui.loadCoverSmart(MainActivity.this, coverUrl, fid, img);
                } else {
                    img.setImageDrawable(null);
                }
            }
        }
    }

    /** 当前使用的 JM 站点：设置里填过就用它，否则用内置首选域名 */
    private String curBase() {
        String b = JmClient.defaultBase();
        if (b.length() == 0) {
            b = store.jmBase();
        }
        if (b.length() == 0) {
            b = JmClient.DOMAINS[0];
        }
        return b.replaceAll("/+$", "");
    }

    /** Cookie 可能落在哪个域名上：当前站点优先，然后所有已知镜像 */
    private String[] cookieDomains() {
        java.util.List<String> out = new java.util.ArrayList<String>();
        out.add(curBase());
        for (String d : JmClient.DOMAINS) {
            if (!out.contains(d)) {
                out.add(d);
            }
        }
        return out.toArray(new String[0]);
    }

    /** 登录窗口里开过「我的收藏」就自动记住路径，同步就不用再猜 21 条 */
    private void captureFavPath(String url) {
        if (url == null || url.length() < 8) {
            return;
        }
        String low = url.toLowerCase(java.util.Locale.ROOT);
        if (!(low.contains("favorite") || low.contains("collect")
                || low.contains("bookmark"))) {
            return;
        }
        try {
            java.net.URL u = new java.net.URL(url);
            String path = u.getPath();
            String q = u.getQuery();
            if (path == null || path.length() <= 1) {
                return;
            }
            String full = q == null ? path : path + "?" + q;
            full = full.replaceAll("[?&]page=\\d+", "");
            if (full.equals(store.jmFavPath())) {
                return;
            }
            store.setJmFavPath(full);
            Dbg.log("jm fav path captured: " + full);
            Ui.toast(this, "已记住收藏页路径：" + full);
        } catch (Exception ignored) {
        }
    }

    /** 登录 JM：全屏 WebView 打开官方登录页，登录后自动检测并保存 Cookie */
    private void loginJm() {
        final android.app.Dialog dlg = new android.app.Dialog(this);
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);

        final WebView w = new WebView(this);
        WebSettings ws = w.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        ws.setUserAgentString("Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 "
                + "(KHTML, like Gecko) Chrome/120 Mobile Safari/537.36");
        android.webkit.CookieManager.getInstance().setAcceptCookie(true);
        android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(w, true);
        final TextView urlBar = new TextView(this);
        urlBar.setTextColor(Ui.TEXT3);
        urlBar.setTextSize(10);
        urlBar.setMaxLines(1);
        urlBar.setPadding(Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 4));

        w.setWebViewClient(new android.webkit.WebViewClient() {
            public void onPageStarted(android.webkit.WebView v, String url, android.graphics.Bitmap f) {
                urlBar.setText(url);
                captureFavPath(url);
            }
        });

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Ui.CARD2);
        bar.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8));

        final TextView state = new TextView(this);
        state.setText("未登录：请在网页里登录 JM");
        state.setTextColor(Ui.TEXT);
        state.setTextSize(13);
        bar.addView(state, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView save = new TextView(this);
        save.setText("保存并同步");
        save.setTextColor(Color.WHITE);
        save.setTextSize(13);
        save.setBackground(Ui.rounded(Ui.ACCENT, 10, this));
        save.setPadding(Ui.dp(this, 12), Ui.dp(this, 7), Ui.dp(this, 12), Ui.dp(this, 7));

        TextView quit = new TextView(this);
        quit.setText("关闭");
        quit.setTextColor(Ui.TEXT2);
        quit.setTextSize(13);
        quit.setPadding(Ui.dp(this, 12), Ui.dp(this, 7), Ui.dp(this, 6), Ui.dp(this, 7));
        quit.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dlg.dismiss();
            }
        });

        bar.addView(save);
        bar.addView(quit);
        box.addView(bar);
        box.addView(urlBar);
        box.addView(w, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        save.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
                cm.flush();
                String cookie = "";
                String hit = "";
                // 先按「当前网页真正所在的域名」取，再按已知镜像兜底
                java.util.List<String> doms = new java.util.ArrayList<String>();
                try {
                    java.net.URL u = new java.net.URL(w.getUrl() == null ? "" : w.getUrl());
                    if (u.getHost() != null && u.getHost().length() > 0) {
                        doms.add(u.getProtocol() + "://" + u.getHost());
                    }
                } catch (Exception ignored) {
                }
                for (String d : cookieDomains()) {
                    if (!doms.contains(d)) {
                        doms.add(d);
                    }
                }
                for (String d : doms) {
                    String c = cm.getCookie(d);
                    if (c != null && c.length() > cookie.length()) {
                        cookie = c;
                        hit = d;
                    }
                }
                if (cookie.length() < 10) {
                    state.setText("没拿到 Cookie：请确认网页已登录成功");
                    return;
                }
                store.setJmCookie(cookie);
                if (hit.length() > 0) {
                    store.setJmBase(hit);
                    JmClient.setDefaultBase(hit);
                    Dbg.log("jm base saved " + hit);
                }
                Ui.setNetCookie(cookie);
                Ui.setNetBase(curBase());
                Ui.toast(MainActivity.this, "已保存登录状态");
                dlg.dismiss();
                syncJmFavorites();
            }
        });

        dlg.setContentView(box);
        dlg.show();
        android.view.Window win = dlg.getWindow();
        if (win != null) {
            win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }

        pool.execute(new Runnable() {
            public void run() {
                final String base = curBase();
                ui.post(new Runnable() {
                    public void run() {
                        w.loadUrl(base + "/login");
                        // 每 2 秒检查一次登录状态
                        final Runnable check = new Runnable() {
                            int n;

                            public void run() {
                                String c = "";
                                for (String d : cookieDomains()) {
                                    String x = android.webkit.CookieManager.getInstance()
                                            .getCookie(d);
                                    if (x != null && x.length() > c.length()) {
                                        c = x;
                                    }
                                }
                                if (c.length() > 0) {
                                    boolean hasSession = c.contains("AVS=")
                                            && c.split(";").length >= 5;
                                    if (hasSession) {
                                        state.setText("检测到登录态：点「保存并同步」");
                                    }
                                }
                                if (++n < 150) {
                                    ui.postDelayed(this, 2000);
                                }
                            }
                        };
                        ui.postDelayed(check, 2000);
                    }
                });
            }
        });
    }

    /** 同步 JM 收藏：先在已登录的 WebView 里打开收藏页跑 JS 抓卡片，抓不到再走 HTTP 兜底 */
    private void syncJmFavorites() {
        String path = store.jmFavPath();
        String user = JmClient.userFromUrl(path);
        if (path.length() == 0 && user.length() == 0) {
            path = "/user/" + user + "/favorite/albums";
        }
        final String url = curBase() + (path.length() > 0 ? path : "/favorite/albums");
        Ui.toast(this, "同步收藏中（用登录页面抓）…");
        JmWeb.scrapeFav(this, url, 20, new JmWeb.FavCb() {
            public void onFav(java.util.List<JmClient.Item> items, String note) {
                if (items != null && items.size() > 0) {
                    int added = 0;
                    for (JmClient.Item it : items) {
                        if (!store.isJmFav(it.id)) {
                            store.addJmFav(it.id, it.title, it.author, it.cover);
                            added++;
                        }
                    }
                    java.util.Set<String> seen = new java.util.HashSet<String>();
                    for (JmClient.Item x : items) {
                        seen.add(x.id);
                    }
                    store.markJmFavSeen(seen);
                    reload();
                    Ui.toast(MainActivity.this, "同步完成：网页 " + items.size()
                            + " 条（站点写的是 " + store.jmFav().length() + " 条本地收藏），新增 "
                            + added + "；其余标记站点已删（本地保留）");
                    return;
                }
                Dbg.log("web fav empty: " + note);
                Ui.toast(MainActivity.this, note.length() > 0 ? note : "网页里没抓到收藏");
                syncJmFavoritesHttp();
            }
        });
    }

    /** HTTP 兜底：按候选路径逐个试，结果摊在面板里 */
    private void syncJmFavoritesHttp() {
        pool.execute(new Runnable() {
            public void run() {
                JmClient.FavResult r = new JmClient.FavResult();
                try {
                    JmClient c = new JmClient();
                    c.setCookie(store.jmCookie());
                    r = c.syncFavorites(store.jmFavPath(), 10);
                    Dbg.log("jm sync used=" + r.usedPath + " items=" + r.items.size()
                            + " base=" + c.baseUrl());
                    if (r.items.size() > 0 && c.baseUrl().length() > 8) {
                        store.setJmBase(c.baseUrl());
                        JmClient.setDefaultBase(c.baseUrl());
                    }
                    if (r.items.size() > 0 && r.usedPath.contains("/favorite")) {
                        store.setJmFavPath(r.usedPath);
                    }
                } catch (Exception e) {
                    Dbg.ex("syncFav", e);
                }
                final JmClient.FavResult fr = r;
                ui.post(new Runnable() {
                    public void run() {
                        if (fr.items.isEmpty()) {
                            showSyncFail(fr);
                            return;
                        }
                        int added = 0;
                        for (JmClient.Item it : fr.items) {
                            if (!store.isJmFav(it.id)) {
                                store.addJmFav(it.id, it.title, it.author, it.cover);
                                added++;
                            }
                        }
                        java.util.Set<String> seen2 = new java.util.HashSet<String>();
                        for (JmClient.Item x : fr.items) {
                            seen2.add(x.id);
                        }
                        store.markJmFavSeen(seen2);
                        reload();
                        Ui.toast(MainActivity.this, "同步完成：共 " + fr.items.size()
                                + "，新增 " + added);
                    }
                });
            }
        });
    }

    /** 同步失败的排障面板：每条候选路径各自返回了什么，一眼看出是登录过期还是路径不对 */
    private void showSyncFail(final JmClient.FavResult pre) {
        final TextView tv = new TextView(this);
        tv.setText(pre == null || pre.tried.isEmpty() ? "正在核对候选路径…"
                : "网页里没抓到（多是登录态不在这个域名上），HTTP 兜底结果见下。");
        tv.setTextColor(Ui.TEXT2);
        tv.setTextSize(12);
        tv.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), 0);
        new AlertDialog.Builder(this)
                .setTitle("同步收藏失败")
                .setView(tv)
                .setPositiveButton("填收藏页路径", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dd, int w) {
                        editFavPath();
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
        pool.execute(new Runnable() {
            public void run() {
                final StringBuilder sb = new StringBuilder();
                try {
                    String ck = store.jmCookie();
                    sb.append(ck.length() > 0 ? "已保存 Cookie（" + ck.length() + " 字节）"
                            : "还没登录（先去设置里点「登录 JM」）").append("\n\n");
                    JmClient c = new JmClient();
                    c.setCookie(ck);
                    JmClient.FavResult r = c.syncFavorites(store.jmFavPath(), 10);
                    for (String t : r.tried) {
                        sb.append("· ").append(t).append('\n');
                    }
                    if (r.items.size() > 0) {
                        sb.append("\n找到 ").append(r.items.size()).append(" 条 @ ")
                                .append(r.usedPath);
                    } else {
                        sb.append("\n每条都是空：带「像登录页」= 登录态过期；")
                                .append("都是 404/302 = 收藏页路径要手动填。\n")
                                .append("在登录窗口里点开一次「我的收藏」，路径会自动记住。");
                        if (r.note.length() > 0) {
                            sb.append('\n').append(r.note);
                        }
                    }
                } catch (Exception e) {
                    sb.append("出错：").append(e.getClass().getSimpleName());
                }
                ui.post(new Runnable() {
                    public void run() {
                        tv.setText(sb.toString());
                    }
                });
            }
        });
    }

    /** 改站点域名（镜像换域名时用） */
    private void editJmBase() {
        final EditText input = new EditText(this);
        input.setText(curBase());
        input.setHint("https://jmcomic-zzz.one");
        input.setHintTextColor(Ui.TEXT3);
        input.setTextColor(Ui.TEXT);
        input.setTextSize(14);
        input.setSingleLine(true);
        input.setBackground(Ui.rounded(Ui.CARD2, 10, this));
        input.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 16), 0);
        TextView tip = new TextView(this);
        tip.setText("填完整网址，例如 https://jmcomic-zzz.one。收藏页的 /user/<名字>/favorite/albums 也会据此拼。");
        tip.setTextColor(Ui.TEXT3);
        tip.setTextSize(11);
        tip.setPadding(0, Ui.dp(this, 8), 0, 0);
        box.addView(input);
        box.addView(tip);

        new AlertDialog.Builder(this)
                .setTitle("JM 站点域名")
                .setView(box)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        String b = input.getText().toString().trim().replaceAll("/+$", "");
                        store.setJmBase(b);
                        JmClient.setDefaultBase(b);
                        Ui.setNetBase(b);
                        Ui.toast(MainActivity.this, "已保存：" + (b.length() > 0 ? b : "自动探测"));
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 手动填 / 改「我的收藏」路径 */
    private void editFavPath() {
        final EditText input = new EditText(this);
        input.setText(store.jmFavPath());
        input.setHint("/favorite/albums");
        input.setHintTextColor(Ui.TEXT3);
        input.setTextColor(Ui.TEXT);
        input.setTextSize(14);
        input.setSingleLine(true);
        input.setBackground(Ui.rounded(Ui.CARD2, 10, this));
        input.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 16), 0);
        TextView tip = new TextView(this);
        tip.setText("填登录后「我的收藏」地址栏 / 后面的部分，例如 /favorite/albums；留空则每次自动探测。");
        tip.setTextColor(Ui.TEXT3);
        tip.setTextSize(11);
        tip.setPadding(0, Ui.dp(this, 8), 0, 0);
        box.addView(input);
        box.addView(tip);

        new AlertDialog.Builder(this)
                .setTitle("JM 收藏页路径")
                .setView(box)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        store.setJmFavPath(input.getText().toString().trim());
                        Ui.toast(MainActivity.this, "已保存");
                        syncJmFavorites();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 下载页：任务状态机 + 批量操作（见 DlPage） */
    private void showDownloadManager() {
        DlPage.show(this);
    }

    private File jmDirOf(String id) {
        File base = new File("/sdcard/天鹅绒房间/jm");
        String[] names = base.list();
        if (names == null) {
            return null;
        }
        for (String n : names) {
            if (n.startsWith(id + "-")) {
                return new File(base, n);
            }
        }
        return null;
    }

    /** 预览一张图：完整取字节 → 头部读真实宽高 → 按比例降采样解码 → 按真实比例算高度 */
    private void loadPreviewImage(final String url, final AspectImageView view,
            final TextView label, final int pageNo) {
        pool.execute(new Runnable() {
            public void run() {
                final JmDiag.Probe p = JmDiag.probe(url, store.jmCookie(),
                        new JmClient().referer(), 1440);
                ui.post(new Runnable() {
                    public void run() {
                        int screenW = getResources().getDisplayMetrics().widthPixels;
                        if (p.bmp != null && previewAid > 0) {
                            int n = JmUnscramble.num(previewAid, pageNo);
                            if (n > 1) {
                                Bitmap fixedBmp = JmUnscramble.decode(p.bmp, n);
                                if (fixedBmp != p.bmp) {
                                    p.bmp = fixedBmp;
                                }
                            }
                        }
                        if (p.bmp == null || p.scanW <= 0) {
                            if (label != null) {
                                label.setText("第 " + pageNo + " 页 · 解码失败（" + p.err
                                        + "）· 点这里重试");
                                label.setTextColor(Color.parseColor("#FF8A80"));
                                label.setOnClickListener(new View.OnClickListener() {
                                    public void onClick(View v) {
                                        v.setOnClickListener(null);
                                        label.setTextColor(Ui.TEXT3);
                                        label.setText("第 " + pageNo + " 页 · 重新加载…");
                                        loadPreviewImage(url, view, label, pageNo);
                                    }
                                });
                            }
                            return;
                        }
                        // 由控件自己按「真实宽 / 高」定高，父容器给多宽就算多高，不会再出现
                        // 992 宽的框配 1080 的高度（那就是看着像被切的原因）
                        view.setAspect(p.scanW, p.scanH);
                        view.setVisibility(View.VISIBLE);
                        view.setImageBitmap(p.bmp);
                        view.requestLayout();
                        // 显示层自检：控件实际比例和图比例不一致才会「被切」，差异写进诊断日志
                        view.post(new Runnable() {
                            public void run() {
                                int vw = view.getWidth();
                                int vh = view.getHeight();
                                if (vw > 0 && vh > 0 && p.scanW > 0) {
                                    double vr = (double) vw / (double) vh;
                                    double ir = (double) p.scanW / (double) p.scanH;
                                    if (Math.abs(vr - ir) / ir > 0.02) {
                                        JmDiag.log("ASPECT_DRIFT view=" + vw + "x" + vh
                                                + " img=" + p.scanW + "x" + p.scanH
                                                + " url=" + url);
                                    }
                                }
                            }
                        });
                        if (label != null) {
                            label.setText("第 " + pageNo + " 页 · " + p.scanW + "×" + p.scanH
                                    + (p.sample > 1 ? " · 1/" + p.sample + " 解码" : ""));
                        }
                    }
                });
            }
        });
    }

    private TextView pageLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Ui.TEXT3);
        tv.setTextSize(10);
        tv.setPadding(Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 2));
        return tv;
    }

    private TextView previewBtn(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Ui.TEXT);
        tv.setTextSize(11);
        tv.setBackground(Ui.rounded(Ui.CARD, 9, this));
        tv.setPadding(Ui.dp(this, 10), Ui.dp(this, 5), Ui.dp(this, 10), Ui.dp(this, 5));
        return tv;
    }

    private LinearLayout.LayoutParams previewLp(int leftDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = Ui.dp(this, leftDp);
        return lp;
    }

    /** 在线预览：原生滚动视图，逐页按真实宽高比渲染，可翻章节、可诊断 */
    private void previewJm(final JmClient.Item it) {
        previewJm(it, null);
    }

    private void previewJm(final JmClient.Item it, final String pidIn) {
        final LinearLayout listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        final ScrollView sc = new ScrollView(this);
        sc.addView(listBox);
        final java.util.List<String> ids = new java.util.ArrayList<String>();
        final int[] cur = new int[]{0};
        try {
            previewAid = Integer.parseInt(it.id);
        } catch (Exception ignored) {
            previewAid = 0;
        }

        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackgroundColor(Ui.CARD2);
        bar.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));

        TextView titleTv = new TextView(this);
        titleTv.setText(it.title.length() > 40 ? it.title.substring(0, 40) + "…" : it.title);
        titleTv.setTextColor(Ui.TEXT);
        titleTv.setTextSize(13);
        bar.addView(titleTv);

        final TextView sub = new TextView(this);
        sub.setText("加载章节…");
        sub.setTextColor(Ui.TEXT2);
        sub.setTextSize(11);
        sub.setPadding(0, Ui.dp(this, 3), 0, 0);
        bar.addView(sub);

        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setPadding(0, Ui.dp(this, 7), 0, 0);
        final TextView prev = previewBtn("‹ 上一章");
        final TextView next = previewBtn("下一章 ›");
        TextView web = previewBtn("JM 看图");
        TextView diag = previewBtn("诊断");
        TextView close = previewBtn("关闭");
        nav.addView(prev, previewLp(0));
        nav.addView(next, previewLp(6));
        nav.addView(web, previewLp(6));
        nav.addView(diag, previewLp(6));
        nav.addView(close, previewLp(6));
        bar.addView(nav);
        wrap.addView(bar);
        wrap.addView(sc, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        wrap.setBackgroundColor(Ui.BG);
        final android.app.Dialog dlg = new android.app.Dialog(this);
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        dlg.setContentView(wrap);
        dlg.show();
        android.view.Window win = dlg.getWindow();
        if (win != null) {
            win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            win.setBackgroundDrawableResource(android.R.color.transparent);
        }

        prev.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (cur[0] > 0) {
                    cur[0]--;
                    renderPreview(it, dlg, listBox, sc, ids, cur[0], sub, prev, next);
                }
            }
        });
        next.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (cur[0] + 1 < ids.size()) {
                    cur[0]++;
                    renderPreview(it, dlg, listBox, sc, ids, cur[0], sub, prev, next);
                }
            }
        });
        web.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                java.util.List<String> use = new java.util.ArrayList<String>();
                if (!ids.isEmpty()) {
                    use.addAll(ids);
                } else {
                    use.add(it.id);
                }
                JmWeb.openPhoto(MainActivity.this, curBase(), it.id, use, cur[0]);
            }
        });
        diag.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                JmDiag.show(MainActivity.this, it.id, it.title);
            }
        });
        close.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                dlg.dismiss();
            }
        });

        pool.execute(new Runnable() {
            public void run() {
                JmClient c = new JmClient();
                c.setCookie(store.jmCookie());
                final java.util.List<String> got = new java.util.ArrayList<String>();
                got.addAll(c.chapters(it.id));
                if (got.isEmpty()) {
                    got.add(it.id);
                }
                if (pidIn != null && !got.contains(pidIn)) {
                    got.add(0, pidIn);
                }
                ui.post(new Runnable() {
                    public void run() {
                        ids.addAll(got);
                        cur[0] = pidIn == null ? 0 : Math.max(0, ids.indexOf(pidIn));
                        renderPreview(it, dlg, listBox, sc, ids, cur[0], sub, prev, next);
                    }
                });
            }
        });
    }

    /** 每批加载几张；超出预算的旧页会释放位图，避免整章大图把内存吃光 */
    private static final int PREVIEW_BATCH = 4;
    private static final int PREVIEW_KEEP = 8;

    private void renderPreview(final JmClient.Item it, final android.app.Dialog dlg,
            final LinearLayout listBox, final ScrollView sc, final java.util.List<String> ids,
            final int idx, final TextView sub, final TextView prev, final TextView next) {
        if (idx < 0 || idx >= ids.size()) {
            return;
        }
        listBox.removeAllViews();
        prev.setAlpha(idx > 0 ? 1f : 0.35f);
        next.setAlpha(idx + 1 < ids.size() ? 1f : 0.35f);
        sub.setText("加载第 " + (idx + 1) + "/" + ids.size() + " 章…");
        final String pid = ids.get(idx);
        pool.execute(new Runnable() {
            public void run() {
                JmClient c = new JmClient();
                c.setCookie(store.jmCookie());
                final List<String> imgs = c.images(pid);
                Dbg.log("preview chapter " + pid + " imgs=" + imgs.size());
                ui.post(new Runnable() {
                    public void run() {
                        if (!dlg.isShowing() || idx >= ids.size() || !pid.equals(ids.get(idx))) {
                            return;
                        }
                        if (imgs.isEmpty()) {
                            sub.setText("第 " + (idx + 1) + " 章没取到图片（可能需要登录 / 换镜像）");
                            return;
                        }
                        sub.setText("第 " + (idx + 1) + "/" + ids.size() + " 章 · "
                                + imgs.size() + " 页 · 按原图比例显示");
                        final int n = imgs.size();
                        final AspectImageView[] vs = new AspectImageView[n];
                        final TextView[] ls = new TextView[n];
                        for (int i = 0; i < n; i++) {
                            AspectImageView iv = new AspectImageView(MainActivity.this);
                            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                            iv.setAdjustViewBounds(false);
                            iv.setBackgroundColor(Ui.CARD2);
                            final TextView lab = pageLabel("第 " + (i + 1)
                                    + " 页 · 点击加载");
                            listBox.addView(lab);
                            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    Ui.dp(MainActivity.this, 1));
                            lp.bottomMargin = Ui.dp(MainActivity.this, 2);
                            iv.setVisibility(View.GONE);
                            listBox.addView(iv, lp);
                            final int pi = i;
                            lab.setOnClickListener(new View.OnClickListener() {
                                public void onClick(View v) {
                                    if (vs[pi].getDrawable() == null) {
                                        loadPreviewImage(imgs.get(pi), vs[pi], ls[pi], pi + 1);
                                    }
                                }
                            });
                            vs[i] = iv;
                            ls[i] = lab;
                        }
                        final int[] upto = new int[]{0};
                        final TextView more = new TextView(MainActivity.this);
                        more.setTextColor(Color.WHITE);
                        more.setTextSize(12);
                        more.setGravity(Gravity.CENTER);
                        more.setBackground(Ui.rounded(Ui.ACCENT, 10, MainActivity.this));
                        more.setPadding(0, Ui.dp(MainActivity.this, 10), 0,
                                Ui.dp(MainActivity.this, 10));
                        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT);
                        mlp.topMargin = Ui.dp(MainActivity.this, 6);
                        listBox.addView(more, mlp);

                        final Runnable loadMore = new Runnable() {
                            public void run() {
                                int end = Math.min(n, upto[0] + PREVIEW_BATCH);
                                for (int i = upto[0]; i < end; i++) {
                                    loadPreviewImage(imgs.get(i), vs[i], ls[i], i + 1);
                                }
                                upto[0] = end;
                                // 只保留最近 PREVIEW_KEEP 张的位图
                                int floor = Math.max(0, upto[0] - PREVIEW_KEEP);
                                for (int i = 0; i < floor; i++) {
                                    if (vs[i].getDrawable() != null) {
                                        vs[i].setImageDrawable(null);
                                        vs[i].setVisibility(View.GONE);
                                        vs[i].requestLayout();
                                        ls[i].setText("第 " + (i + 1)
                                                + " 页 · 已释放内存，点这重载");
                                    }
                                }
                                if (upto[0] >= n) {
                                    more.setText("全部 " + n + " 页已加载");
                                    more.setEnabled(false);
                                    more.setAlpha(0.5f);
                                } else {
                                    more.setText("继续加载（还剩 " + (n - upto[0]) + " 页）");
                                }
                            }
                        };
                        more.setOnClickListener(new View.OnClickListener() {
                            public void onClick(View v) {
                                if (upto[0] < n) {
                                    loadMore.run();
                                }
                            }
                        });
                        sc.setOnScrollChangeListener(new View.OnScrollChangeListener() {
                            public void onScrollChange(View v, int sx, int sy, int ox, int oy) {
                                if (upto[0] >= n) {
                                    return;
                                }
                                int left = listBox.getHeight() - (sy + sc.getHeight());
                                if (left < Ui.dp(MainActivity.this, 700)) {
                                    loadMore.run();
                                }
                            }
                        });
                        loadMore.run();
                        sc.scrollTo(0, 0);
                    }
                });
            }
        });
    }

    /** JM 收藏管理：全部收藏，可下载 / 移除 / 预览 */
    private void showJmFavManager() {
        final org.json.JSONArray favs = store.jmFav();
        if (favs.length() == 0) {
            Ui.toast(this, "还没有 JM 收藏");
            return;
        }
        final String[] labels = new String[favs.length()];
        for (int i = 0; i < favs.length(); i++) {
            org.json.JSONObject o = favs.optJSONObject(i);
            String id = o == null ? "" : o.optString("id", "");
            labels[i] = (o == null ? "" : o.optString("title", id))
                    + (store.jmDownloaded(id) ? "  ✔已下载" : "  （未下载）");
        }
        new AlertDialog.Builder(this)
                .setTitle("JM 收藏（" + favs.length() + "）")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        org.json.JSONObject o = favs.optJSONObject(which);
                        if (o == null) {
                            return;
                        }
                        final JmClient.Item it = new JmClient.Item();
                        it.id = o.optString("id", "");
                        it.title = o.optString("title", "");
                        it.author = o.optString("author", "");
                        it.cover = o.optString("cover", "");
                        new AlertDialog.Builder(MainActivity.this)
                                .setTitle(it.title)
                                .setItems(new String[]{"下载", "在线预览", "移出书柜"},
                                        new DialogInterface.OnClickListener() {
                                            public void onClick(DialogInterface dd, int w) {
                                                if (w == 0) {
                                                    downloadJm(it);
                                                } else if (w == 1) {
                                                    previewJm(it);
                                                } else {
                                                    store.removeJmFav(it.id);
                                                    reload();
                                                }
                                            }
                                        })
                                .show();
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    /** 未完成下载：JM 收藏里本地还没有目录的 */
    private void showPendingDownloads() {
        final java.util.List<org.json.JSONObject> pend = new java.util.ArrayList<org.json.JSONObject>();
        org.json.JSONArray favs = store.jmFav();
        for (int i = 0; i < favs.length(); i++) {
            org.json.JSONObject o = favs.optJSONObject(i);
            if (o != null && !store.jmDownloaded(o.optString("id", ""))) {
                pend.add(o);
            }
        }
        if (pend.isEmpty()) {
            Ui.toast(this, "没有未完成的下载");
            return;
        }
        final String[] labels = new String[pend.size()];
        for (int i = 0; i < pend.size(); i++) {
            labels[i] = pend.get(i).optString("title", "JM " + pend.get(i).optString("id"));
        }
        new AlertDialog.Builder(this)
                .setTitle("未完成下载（" + pend.size() + "）")
                .setItems(labels, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        org.json.JSONObject o = pend.get(which);
                        JmClient.Item it = new JmClient.Item();
                        it.id = o.optString("id", "");
                        it.title = o.optString("title", "");
                        it.author = o.optString("author", "");
                        it.cover = o.optString("cover", "");
                        downloadJm(it);
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    /** JM 结果的行：左封面 + 标题 / 作者 / 标签，右侧爱心数 */
    private class JmAdapter extends BaseAdapter {
        @Override
        public void notifyDataSetChanged() {
            super.notifyDataSetChanged();
            // 结果一到就收起「空状态」，不然它会一直盖在列表上
            refreshEmptyState();
        }

        public int getCount() {
            return jmItems.size();
        }

        public Object getItem(int position) {
            if (position < 0 || position >= jmItems.size()) {
                return null;
            }
            return jmItems.get(position);
        }

        public long getItemId(int position) {
            return position;
        }

        public View getView(int position, View convertView, ViewGroup parent) {
            if (position < 0 || position >= jmItems.size()) {
                return new View(MainActivity.this);
            }
            LinearLayout row;
            ImageView img;
            TextView t1, t2, t3, badge;
            if (convertView == null) {
                row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setBackground(Ui.card(MainActivity.this, 14));
                row.setPadding(Ui.dp(MainActivity.this, 8), Ui.dp(MainActivity.this, 8),
                        Ui.dp(MainActivity.this, 10), Ui.dp(MainActivity.this, 8));

                int w = Ui.dp(MainActivity.this, 64);
                int h = w * 4 / 3;
                FrameLayout coverBox = new FrameLayout(MainActivity.this);
                img = new ImageView(MainActivity.this);
                img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                img.setBackgroundColor(Ui.CARD2);
                coverBox.addView(img, new FrameLayout.LayoutParams(w, h));
                badge = new TextView(MainActivity.this);
                badge.setTextSize(9);
                badge.setTextColor(Color.WHITE);
                badge.setBackground(Ui.rounded(Ui.alpha(Color.BLACK, 0.55f), 7, MainActivity.this));
                badge.setPadding(Ui.dp(MainActivity.this, 5), Ui.dp(MainActivity.this, 1),
                        Ui.dp(MainActivity.this, 5), Ui.dp(MainActivity.this, 1));
                badge.setVisibility(View.GONE);
                FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                blp.gravity = Gravity.BOTTOM | Gravity.END;
                blp.rightMargin = Ui.dp(MainActivity.this, 4);
                blp.bottomMargin = Ui.dp(MainActivity.this, 4);
                coverBox.addView(badge, blp);
                row.addView(coverBox, new LinearLayout.LayoutParams(w, h));

                LinearLayout col = new LinearLayout(MainActivity.this);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setPadding(Ui.dp(MainActivity.this, 10), 0, 0, 0);
                t1 = new TextView(MainActivity.this);
                t1.setTextSize(14);
                t1.setTextColor(Ui.TEXT);
                t1.setMaxLines(2);
                t1.setEllipsize(TextUtils.TruncateAt.END);
                t2 = new TextView(MainActivity.this);
                t2.setTextSize(12);
                t2.setTextColor(Ui.TEXT2);
                t2.setSingleLine(true);
                t3 = new TextView(MainActivity.this);
                t3.setTextSize(11);
                t3.setTextColor(Ui.ACCENT);
                t3.setSingleLine(true);
                t3.setEllipsize(TextUtils.TruncateAt.END);
                t2.setPadding(0, Ui.dp(MainActivity.this, 3), 0, 0);
                t3.setPadding(0, Ui.dp(MainActivity.this, 2), 0, 0);
                col.addView(t1);
                col.addView(t2);
                col.addView(t3);
                row.addView(col, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                Ui.press(row);
                row.setTag(new Object[]{img, t1, t2, t3, badge});
            } else {
                row = (LinearLayout) convertView;
                Object[] tags = (Object[]) row.getTag();
                img = (ImageView) tags[0];
                t1 = (TextView) tags[1];
                t2 = (TextView) tags[2];
                t3 = (TextView) tags[3];
                badge = (TextView) tags[4];
            }
            JmClient.Item it = jmItems.get(position);
            t1.setText(it.title);
            t2.setText(it.author.length() > 0 ? Tr.artist(it.author) : "未知作者");
            StringBuilder sub = new StringBuilder();
            sub.append(it.tags);
            t3.setText(sub.toString());
            if (it.likes.length() > 0) {
                badge.setText("♥ " + it.likes);
                badge.setVisibility(View.VISIBLE);
            } else {
                badge.setVisibility(View.GONE);
            }
            final JmClient.Item fitem = it;
            t2.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if ("eh".equals(fitem.src) || fitem.author.length() == 0) {
                        return;
                    }
                    jmMainTag = 2;
                    jmMode = true;
                    ehMode = false;
                    syncScopeUi();
                    buildAxisChips();
                    rebuildGrid();
                    searchJm(fitem.author);
                    Ui.toast(MainActivity.this, "按作者搜索：" + fitem.author);
                }
            });
            t3.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if ("eh".equals(fitem.src) || fitem.tags.length() == 0) {
                        return;
                    }
                    String first = fitem.tags.split("/")[0].trim();
                    if (first.length() == 0) {
                        return;
                    }
                    jmMainTag = 3;
                    jmMode = true;
                    ehMode = false;
                    syncScopeUi();
                    buildAxisChips();
                    rebuildGrid();
                    searchJm(first);
                    Ui.toast(MainActivity.this, "按分类搜索：" + first);
                }
            });
            img.setImageDrawable(null);
            img.setTag("jm:" + it.id);
            if (gridScrolling) {
                if (!Ui.showCached(it.cover, img)) {
                    img.setImageDrawable(null);
                    img.setBackground(Ui.coverPlaceholder(it.id, MainActivity.this));
                }
            } else {
                String cvs = it.cover == null ? "" : it.cover;
                boolean usableR = cvs.length() > 0 && cvs.indexOf("blank") < 0
                        && cvs.indexOf("placeholder") < 0 && !cvs.startsWith("data:");
                if (usableR) {
                    img.setBackground(Ui.coverPlaceholder(it.id, MainActivity.this));
                    Ui.loadCoverSmart(MainActivity.this, cvs, it.id, img);
                } else {
                    img.setBackground(Ui.coverPlaceholder(it.id, MainActivity.this));
                    img.setImageDrawable(null);
                }
            }
            return row;
        }
    }

    /** 列表模式下的收藏行：左图右文（书名 / 作者 / 状态） */
    private View favRow(org.json.JSONObject o) {
        final String fid = o.optString("id", "");
        String title = o.optString("title", "JM " + fid);
        String author = o.optString("author", "");
        String cover = o.optString("cover", "");
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
        row.setBackground(Ui.card(this, 14));
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setBackground(Ui.coverPlaceholder(fid, this));
        int w = Ui.dp(this, 74);
        row.addView(iv, new LinearLayout.LayoutParams(w, w * 3 / 2));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(this, 10), 0, 0, 0);
        TextView t1 = new TextView(this);
        t1.setText(title);
        t1.setTextColor(Ui.TEXT);
        t1.setTextSize(14);
        t1.setMaxLines(2);
        t1.setEllipsize(TextUtils.TruncateAt.END);
        TextView t2 = new TextView(this);
        t2.setText(author.length() > 0 ? Tr.artist(author) : "未知");
        t2.setTextColor(Ui.TEXT2);
        t2.setTextSize(12);
        t2.setPadding(0, Ui.dp(this, 3), 0, 0);
        TextView t3 = new TextView(this);
        Book local = store.bookOfJm(fid);
        if (local == null && fid.length() > 0) {
            local = store.bookOfDir("/eh/" + fid + "-");
        }
        boolean missing = store.jmFavMissing(fid);
        t3.setText((local != null ? "已下载" : "未下载")
                + (missing ? " · 站点已删（本地保留）" : ""));
        t3.setTextColor(local != null ? Ui.OK : Ui.TEXT3);
        t3.setTextSize(11);
        t3.setPadding(0, Ui.dp(this, 3), 0, 0);
        col.addView(t1);
        col.addView(t2);
        col.addView(t3);
        row.addView(col, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        boolean usable = cover.length() > 0 && cover.indexOf("blank") < 0
                && cover.indexOf("placeholder") < 0;
        if (usable) {
            Ui.loadCoverSmart(this, cover, fid, iv);
        }
        return row;
    }

    private class GridAdapter extends BaseAdapter {
        public int getCount() {
            return jmFavs.size() + Math.min(shown, list.size());
        }

        public Object getItem(int position) {
            if (position < 0) {
                return null;
            }
            if (position < jmFavs.size()) {
                return jmFavs.get(position);
            }
            int i = position - jmFavs.size();
            return (i < 0 || i >= list.size()) ? null : list.get(i);
        }

        public long getItemId(int position) {
            return position;
        }

        public View getView(int position, View convertView, ViewGroup parent) {
            if (position < 0) {
                return new View(MainActivity.this);   // GridView 偶尔会拿 -1 来要视图
            }
            if (position < jmFavs.size()) {
                if (listMode) {
                    return favRow(jmFavs.get(position));
                }
                JmCard jc = (convertView instanceof JmCard) ? (JmCard) convertView : new JmCard();
                jc.bind(jmFavs.get(position));
                return jc;
            }
            int idx = position - jmFavs.size();
            if (idx < 0 || idx >= list.size()) {
                // 列表重排瞬间 GridView 可能拿旧位置来要视图，给个占位而不是崩
                return new View(MainActivity.this);
            }
            Book b = list.get(idx);
            if (listMode) {
                RowCard row = (convertView instanceof RowCard) ? (RowCard) convertView : new RowCard();
                row.bind(b);
                return row;
            }
            Card card = (convertView instanceof Card) ? (Card) convertView : new Card();
            card.bind(b);
            return card;
        }
    }

    /** 列表模式的一行：左封面，右侧书名 / 作者 / 分类，文字可长按复制 */
    private class RowCard extends LinearLayout {
        final ImageView img;
        final TextView title, author, tags, pages;
        Book book;

        RowCard() {
            super(MainActivity.this);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setBackground(Ui.card(MainActivity.this, 14));
            setClipToOutline(true);
            setPadding(Ui.dp(MainActivity.this, 8), Ui.dp(MainActivity.this, 8),
                    Ui.dp(MainActivity.this, 6), Ui.dp(MainActivity.this, 8));

            int w = Ui.dp(MainActivity.this, 74);
            img = new ImageView(MainActivity.this);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setBackground(Ui.coverPlaceholder("", MainActivity.this));
            addView(img, new LinearLayout.LayoutParams(w, w * 3 / 2));

            LinearLayout col = new LinearLayout(MainActivity.this);
            col.setOrientation(VERTICAL);
            col.setPadding(Ui.dp(MainActivity.this, 10), 0, Ui.dp(MainActivity.this, 6), 0);

            title = new TextView(MainActivity.this);
            title.setTextSize(15);
            title.setTextColor(Ui.TEXT);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);

            author = new TextView(MainActivity.this);
            author.setTextSize(12);
            author.setTextColor(Ui.TEXT2);
            author.setSingleLine(true);
            author.setPadding(0, Ui.dp(MainActivity.this, 3), 0, 0);

            tags = new TextView(MainActivity.this);
            tags.setTextSize(11);
            tags.setTextColor(Ui.ACCENT);
            tags.setMaxLines(1);
            tags.setEllipsize(TextUtils.TruncateAt.END);
            tags.setPadding(0, Ui.dp(MainActivity.this, 2), 0, 0);

            pages = new TextView(MainActivity.this);
            pages.setTextSize(10);
            pages.setTextColor(Ui.TEXT3);
            pages.setPadding(0, Ui.dp(MainActivity.this, 2), 0, 0);

            col.addView(title);
            col.addView(author);
            col.addView(tags);
            col.addView(pages);
            addView(col, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            ImageView more = Ui.iconButton(MainActivity.this, Ui.IC_MORE, 30, Ui.TEXT3, false);
            more.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    openCardMenu(book);
                }
            });
            addView(more);
        }

        void bind(final Book b) {
            book = b;
            setBackground(selBg(selectMode && selected.contains(b.dir)));
            title.setText(b.title);
            StringBuilder au = new StringBuilder();
            au.append(b.author.length() > 0 ? Tr.artist(b.author) : "未知");
            if (b.parody.length() > 0) {
                au.append(" · ").append(b.parody);
            }
            author.setText(au.toString());

            StringBuilder tg = new StringBuilder();
            for (String t : store.tagsAll(b)) {
                if (tg.length() > 0) {
                    tg.append("  ");
                }
                tg.append("#").append(Tr.tag(t));
                if (tg.length() > 60) {
                    break;
                }
            }
            if (tg.length() == 0) {
                tg.append("#未分类");
            }
            tags.setText(tg.toString());

            int prog = store.progressOf(b.i);
            pages.setText(b.pages + " 页"
                    + (prog > 1 ? " · 已读 " + prog + " 页" : "")
                    + (store.isFav(b) ? " · ★" : "")
                    + (prog <= 1 ? " · 未读" : ""));
            loadCover(b, img, null);
        }
    }

    /** 网格卡片：封面 + 角标（页数 / 收藏 / 进度） + 两行文字 */
    private class Card extends LinearLayout {
        final FrameLayout cover;
        final ImageView img;
        final TextView title, author, pages, tags, note, noPreview, pageBadge, favBadge;
        final View bar;
        float barFrac;

        Card() {
            super(MainActivity.this);
            setOrientation(VERTICAL);
            setBackground(Ui.card(MainActivity.this, 14));
            setClipToOutline(true);
            cover = new FrameLayout(MainActivity.this);
            cover.setBackgroundColor(Ui.CARD2);
            img = new ImageView(MainActivity.this);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            cover.addView(img, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            noPreview = new TextView(MainActivity.this);
            noPreview.setText("无预览");
            noPreview.setTextSize(11);
            noPreview.setTextColor(Ui.TEXT3);
            noPreview.setGravity(Gravity.CENTER);
            noPreview.setVisibility(View.GONE);
            cover.addView(noPreview, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            pageBadge = new TextView(MainActivity.this);
            pageBadge.setTextSize(9);
            pageBadge.setTextColor(Color.WHITE);
            pageBadge.setBackground(Ui.rounded(Ui.alpha(Color.BLACK, 0.55f), 7, MainActivity.this));
            pageBadge.setPadding(Ui.dp(MainActivity.this, 5), Ui.dp(MainActivity.this, 1),
                    Ui.dp(MainActivity.this, 5), Ui.dp(MainActivity.this, 1));
            FrameLayout.LayoutParams pbLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pbLp.gravity = Gravity.TOP | Gravity.END;
            pbLp.rightMargin = Ui.dp(MainActivity.this, 5);
            pbLp.topMargin = Ui.dp(MainActivity.this, 5);
            cover.addView(pageBadge, pbLp);

            favBadge = new TextView(MainActivity.this);
            favBadge.setText("★");
            favBadge.setTextSize(11);
            favBadge.setTextColor(Ui.GOLD);
            favBadge.setVisibility(View.GONE);
            FrameLayout.LayoutParams fbLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            fbLp.gravity = Gravity.TOP | Gravity.START;
            fbLp.leftMargin = Ui.dp(MainActivity.this, 6);
            fbLp.topMargin = Ui.dp(MainActivity.this, 4);
            cover.addView(favBadge, fbLp);

            bar = new View(MainActivity.this);
            bar.setBackgroundColor(Ui.ACCENT);
            FrameLayout.LayoutParams barLp = new FrameLayout.LayoutParams(
                    0, Math.max(2, Ui.dp(MainActivity.this, 2.5f)));
            barLp.gravity = Gravity.BOTTOM;
            bar.setLayoutParams(barLp);
            bar.setVisibility(View.GONE);
            cover.addView(bar);
            cover.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                public void onLayoutChange(View v, int l, int t, int r, int b,
                        int ol, int ot, int or, int ob) {
                    applyBar();
                }
            });

            addView(cover, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, colH));

            // 按下轻微缩放（返回 false，不影响 GridView 的点击/长按）
            setOnTouchListener(new View.OnTouchListener() {
                public boolean onTouch(View v, android.view.MotionEvent e) {
                    int a = e.getActionMasked();
                    if (a == android.view.MotionEvent.ACTION_DOWN) {
                        v.animate().scaleX(0.965f).scaleY(0.965f)
                                .setDuration(70).start();
                    } else if (a == android.view.MotionEvent.ACTION_UP
                            || a == android.view.MotionEvent.ACTION_CANCEL) {
                        v.animate().scaleX(1f).scaleY(1f).setDuration(110).start();
                    }
                    return false;
                }
            });

            LinearLayout meta = new LinearLayout(MainActivity.this);
            meta.setOrientation(VERTICAL);
            meta.setPadding(Ui.dp(MainActivity.this, 8), Ui.dp(MainActivity.this, 7),
                    Ui.dp(MainActivity.this, 8), Ui.dp(MainActivity.this, 9));

            title = new TextView(MainActivity.this);
            title.setTextSize(12);
            title.setTextColor(Ui.TEXT);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);

            author = new TextView(MainActivity.this);
            author.setTextSize(10);
            author.setTextColor(Ui.TEXT2);
            author.setSingleLine(true);
            author.setEllipsize(TextUtils.TruncateAt.END);
            author.setPadding(0, Ui.dp(MainActivity.this, 3), 0, 0);

            pages = new TextView(MainActivity.this);
            pages.setTextSize(10);
            pages.setTextColor(Ui.TEXT3);
            pages.setSingleLine(true);
            pages.setEllipsize(TextUtils.TruncateAt.END);
            pages.setPadding(0, Ui.dp(MainActivity.this, 2), 0, 0);

            tags = new TextView(MainActivity.this);
            tags.setVisibility(View.GONE);

            note = new TextView(MainActivity.this);
            note.setTextSize(10);
            note.setTextColor(Ui.GOLD);
            note.setMaxLines(1);
            note.setEllipsize(TextUtils.TruncateAt.END);
            note.setPadding(0, Ui.dp(MainActivity.this, 2), 0, 0);

            meta.addView(title);
            meta.addView(author);
            meta.addView(pages);
            meta.addView(note);
            meta.addView(tags);
            addView(meta);
        }

        void bind(Book b) {
            setBackground(selBg(selectMode && selected.contains(b.dir)));
            title.setText(b.title);
            author.setText(b.author.length() > 0 ? Tr.artist(b.author) : "未知作者");
            StringBuilder sb = new StringBuilder();
            int n = 0;
            for (String t : store.tagsAll(b)) {
                if (n >= 2) {
                    break;
                }
                if (n > 0) {
                    sb.append(" · ");
                }
                sb.append(Tr.tag(t));
                n++;
            }
            if (sb.length() == 0) {
                sb.append(b.parody.length() > 0 ? b.parody : "未分类");
            }
            pages.setText(sb.toString());
            pageBadge.setText(String.valueOf(b.pages));
            pageBadge.setVisibility(b.pages > 0 ? View.VISIBLE : View.GONE);
            favBadge.setVisibility(store.isFav(b) ? View.VISIBLE : View.GONE);
            String nt = store.noteOf(b);
            if (nt.length() > 0) {
                note.setVisibility(View.VISIBLE);
                note.setText("（" + nt + "）");
            } else {
                note.setVisibility(View.GONE);
            }
            int prog = store.progressOf(b.i);
            barFrac = b.pages > 0 && prog > 1
                    ? Math.max(0f, Math.min(1f, (float) prog / (float) b.pages)) : 0f;
            applyBar();
            if (b.pages > 0) {
                noPreview.setVisibility(View.GONE);
                if (!gridScrolling) {
                    loadCover(b, img, noPreview);
                } else {
                    Bitmap cached = covers.get(b.dir);
                    img.setBackground(Ui.coverPlaceholder(b.dir, MainActivity.this));
                    if (cached != null) {
                        img.setImageBitmap(cached);
                    } else {
                        img.setImageDrawable(null);
                    }
                }
            } else {
                noPreview.setVisibility(View.VISIBLE);
                img.setImageDrawable(null);
                img.setBackground(Ui.coverPlaceholder(b.dir, MainActivity.this));
            }
        }

        /** 进度条：读过的比例，贴在封面底部 */
        void applyBar() {
            if (bar == null) {
                return;
            }
            if (barFrac <= 0.02f) {
                bar.setVisibility(View.GONE);
                return;
            }
            int w = cover.getWidth();
            if (w <= 0) {
                return;
            }
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) bar.getLayoutParams();
            int want = Math.max(3, (int) (w * barFrac));
            if (lp.width != want) {          // 不比较就会在 layout 回调里反复请求布局
                lp.width = want;
                bar.setLayoutParams(lp);
            }
            bar.setVisibility(View.VISIBLE);
        }
    }

    private void loadCover(final Book b, final ImageView view, final TextView noPreview) {
        final String key = b.dir;
        view.setTag(Integer.valueOf(b.i));
        Bitmap mem = covers.get(key);
        if (mem != null) {
            view.setImageBitmap(mem);
            return;
        }
        view.setImageDrawable(null);
        view.setBackground(Ui.coverPlaceholder(b.dir, this));
        pool.execute(new Runnable() {
            public void run() {
                File f = store.thumbFile(b.i);
                Bitmap bm = null;
                if (f != null) {
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inPreferredConfig = Bitmap.Config.RGB_565;
                    bm = BitmapFactory.decodeFile(f.getPath(), o);
                }
                final Bitmap fb = bm;
                ui.post(new Runnable() {
                    public void run() {
                        if (view.getTag() == null || ((Integer) view.getTag()).intValue() != b.i) {
                            // 视图被回收给了别的书：图已经在缓存里，下次绑定直接用
                            return;
                        }
                        if (fb == null) {
                            if (noPreview != null) {
                                noPreview.setVisibility(View.VISIBLE);
                            }
                            return;
                        }
                        covers.put(key, fb);
                        if (noPreview != null) {
                            noPreview.setVisibility(View.GONE);
                        }
                        view.setImageBitmap(fb);
                        view.setAlpha(0f);
                        view.animate().alpha(1f).setDuration(160).start();
                    }
                });
            }
        });
    }

    // ---------------- 卡片菜单 ----------------

    private void openCardMenu(final Book b) {
        final String[] items = {
                store.isFav(b) ? "取消收藏" : "加入收藏",
                "写感想（备注）", "添加 / 修改标签", "压缩成压缩包", "置顶", "上移一位", "下移一位",
                dragMode ? "关闭拖动排序" : "开启拖动排序", "删除本地文件", "批量选择"};
        new AlertDialog.Builder(this)
                .setTitle(b.title)
                .setItems(items, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        if (which == 0) {
                            store.toggleFav(b);
                            reload();
                            Ui.toast(MainActivity.this,
                                    store.isFav(b) ? "已收藏" : "已取消收藏");
                        } else if (which == 1) {
                            editNote(b);
                        } else if (which == 2) {
                            editTags(b);
                        } else if (which == 3) {
                            zipBook(b);
                        } else if (which == 4) {
                            moveBook(b, Integer.MIN_VALUE);
                        } else if (which == 5) {
                            moveBook(b, -1);
                        } else if (which == 6) {
                            moveBook(b, 1);
                        } else if (which == 8) {
                            confirmDelete(b);
                        } else if (which == 9) {
                            enterSelectMode();
                            selected.add(b.dir);
                            refreshSelectBar();
                            adapter.notifyDataSetChanged();
                        } else {
                            dragMode = !dragMode;
                            Ui.toast(MainActivity.this, dragMode
                                    ? "拖动已开启：长按卡片直接拖到目标位置"
                                    : "拖动已关闭：长按恢复菜单");
                        }
                    }
                })
                .show();
    }

    // ---------------- 多选批量 ----------------

    private void enterSelectMode() {
        selectMode = true;
        selected.clear();
        if (selectBar != null) {
            selectBar.setVisibility(View.VISIBLE);
        }
        refreshSelectBar();
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
    }

    private void exitSelectMode() {
        selectMode = false;
        selected.clear();
        if (selectBar != null) {
            selectBar.setVisibility(View.GONE);
        }
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
    }

    private void refreshSelectBar() {
        if (selectBar == null) {
            return;
        }
        TextView c = (TextView) selectBar.findViewWithTag("count");
        if (c != null) {
            c.setText("已选 " + selected.size() + " 本");
        }
    }

    private List<Book> selectedBooks() {
        List<Book> out = new ArrayList<Book>();
        for (Book b : list) {
            if (selected.contains(b.dir)) {
                out.add(b);
            }
        }
        return out;
    }

    private void batchDelete() {
        final List<Book> sel = selectedBooks();
        if (sel.isEmpty()) {
            Ui.toast(this, "还没选书");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("删除 " + sel.size() + " 本的本地文件？")
                .setMessage("目录会被真删，不可恢复。")
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        for (Book b : sel) {
                            store.deleteBook(b);
                        }
                        covers.evictAll();
                        exitSelectMode();
                        scanNow();
                        Ui.toast(MainActivity.this, "已删除 " + sel.size() + " 本");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void batchTag() {
        final List<Book> sel = selectedBooks();
        if (sel.isEmpty()) {
            Ui.toast(this, "还没选书");
            return;
        }
        final EditText input = new EditText(this);
        input.setHint("标签，多个用逗号分隔");
        input.setHintTextColor(Ui.TEXT3);
        input.setTextColor(Ui.TEXT);
        input.setTextSize(14);
        input.setSingleLine(true);
        input.setBackground(Ui.rounded(Ui.CARD2, 10, this));
        input.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
        LinearLayout box = new LinearLayout(this);
        box.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), 0);
        box.addView(input);
        new AlertDialog.Builder(this)
                .setTitle("给 " + sel.size() + " 本加标签")
                .setView(box)
                .setPositiveButton("加上", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        int n = 0;
                        for (Book b : sel) {
                            List<String> tags = store.tagsOf(b.dir);
                            for (String t0 : input.getText().toString().split("[,，、]")) {
                                String t = t0.trim();
                                if (t.length() > 0 && !tags.contains(t)) {
                                    tags.add(t);
                                }
                            }
                            store.setTags(b, tags);
                            n++;
                        }
                        exitSelectMode();
                        reload();
                        Ui.toast(MainActivity.this, "已给 " + n + " 本加标签");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 删除本地文件（不可恢复，先问一次） */
    private void confirmDelete(final Book b) {
        new AlertDialog.Builder(this)
                .setTitle("删除「" + b.title + "」？")
                .setMessage("会删除本地目录：\n" + b.dir + "\n\n删完自动重扫书架。")
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        store.deleteBook(b);
                        covers.evictAll();
                        scanNow();
                        Ui.toast(MainActivity.this, "已删除");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 写一段短感想，显示在卡片标题下面，不影响作者分类 */
    private void editNote(final Book b) {
        final EditText input = new EditText(this);
        input.setText(store.noteOf(b));
        input.setHint("随便写点，会显示在卡片下面");
        input.setHintTextColor(Ui.TEXT3);
        input.setTextColor(Ui.TEXT);
        input.setTextSize(14);
        input.setMinLines(2);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setBackground(Ui.rounded(Ui.CARD2, 10, this));
        input.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);

        LinearLayout box = new LinearLayout(this);
        box.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 16), 0);
        box.addView(input);

        new AlertDialog.Builder(this)
                .setTitle("感想 · " + b.title)
                .setView(box)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        store.setNote(b, input.getText().toString());
                        reload();
                    }
                })
                .setNeutralButton("清空", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        store.setNote(b, "");
                        reload();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void editTags(final Book b) {
        final List<String> selected = new ArrayList<String>(b.tags);
        final List<String> all = new ArrayList<String>(store.groups("tag").keySet());
        all.remove("__none__");
        for (String t : selected) {
            if (!all.contains(t)) {
                all.add(t);
            }
        }
        Collections.sort(all, String.CASE_INSENSITIVE_ORDER);

        final EditText input = new EditText(this);
        input.setHint("新标签，多个用逗号分隔");
        input.setHintTextColor(Ui.TEXT3);
        input.setTextColor(Ui.TEXT);
        input.setTextSize(14);
        input.setSingleLine(true);
        input.setBackground(Ui.rounded(Ui.CARD2, 10, this));
        input.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));

        final TextView picked = new TextView(this);
        picked.setTextColor(Ui.ACCENT);
        picked.setTextSize(11);
        picked.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 6));

        final GridView gv = new GridView(this);
        gv.setNumColumns(3);
        gv.setHorizontalSpacing(Ui.dp(this, 6));
        gv.setVerticalSpacing(Ui.dp(this, 6));
        gv.setPadding(0, 0, 0, 0);

        final BaseAdapter tagAdapter = new BaseAdapter() {
            public int getCount() {
                return all.size();
            }

            public Object getItem(int position) {
                return all.get(position);
            }

            public long getItemId(int position) {
                return position;
            }

            public View getView(int position, View convertView, ViewGroup parent) {
                String tag = all.get(position);
                TextView tv = Ui.chip(MainActivity.this, tag, selected.contains(tag));
                tv.setGravity(Gravity.CENTER);
                tv.setSingleLine(true);
                tv.setEllipsize(TextUtils.TruncateAt.END);
                return tv;
            }
        };
        final Runnable syncPicked = new Runnable() {
            public void run() {
                picked.setText(selected.isEmpty() ? "当前没有标签"
                        : "已选 " + selected.size() + " 个：" + TextUtils.join("、", selected));
            }
        };
        syncPicked.run();
        gv.setAdapter(tagAdapter);
        gv.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> p, View v, int position, long id) {
                String tag = all.get(position);
                if (selected.contains(tag)) {
                    selected.remove(tag);
                } else {
                    selected.add(tag);
                }
                tagAdapter.notifyDataSetChanged();
                syncPicked.run();
            }
        });


        TextView tip = new TextView(this);
        tip.setText("点下面的标签即可加入或取消；上面输入框可以新建标签，保存时一并写入。");
        tip.setTextColor(Ui.TEXT3);
        tip.setTextSize(11);
        tip.setPadding(0, Ui.dp(this, 8), 0, 0);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 16), 0);
        box.addView(input);
        box.addView(picked);
        box.addView(gv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 210)));
        box.addView(tip);

        new AlertDialog.Builder(this)
                .setTitle("标签 · " + b.title)
                .setView(box)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        for (String piece : input.getText().toString().split("[,，]")) {
                            String t = piece.trim();
                            if (t.length() > 0 && t.length() <= 40 && !selected.contains(t)) {
                                selected.add(t);
                            }
                        }
                        store.setTags(b, selected);
                        reload();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 真正写 zip；返回是否成功 */
    private boolean writeZip(Book b) {
        try {
            File outDir = new File(ExportProvider.DIR);
            if (!outDir.isDirectory() && !outDir.mkdirs()) {
                return false;
            }
            String base = b.title.replaceAll("[\\\\/:*?\"<>|]", "_");
            if (base.length() > 60) {
                base = base.substring(0, 60);
            }
            File zip = new File(outDir, base + ".zip");
            ZipOutputStream zos = new ZipOutputStream(
                    new BufferedOutputStream(new FileOutputStream(zip)));
            byte[] buf = new byte[65536];
            try {
                if ("pdf".equals(b.kind)) {
                    File f = new File(b.dir);
                    if (f.isFile()) {
                        zos.putNextEntry(new ZipEntry(f.getName()));
                        FileInputStream in = new FileInputStream(f);
                        int r;
                        while ((r = in.read(buf)) > 0) {
                            zos.write(buf, 0, r);
                        }
                        in.close();
                        zos.closeEntry();
                    }
                } else {
                    List<String> names = store.seqOf(b.i);
                    for (String name : names) {
                        File f = new File(b.dir, name);
                        if (!f.isFile()) {
                            continue;
                        }
                        zos.putNextEntry(new ZipEntry(name));
                        FileInputStream in = new FileInputStream(f);
                        BufferedInputStream bin = new BufferedInputStream(in, 65536);
                        int r;
                        while ((r = bin.read(buf)) > 0) {
                            zos.write(buf, 0, r);
                        }
                        bin.close();
                        zos.closeEntry();
                    }
                }
            } finally {
                zos.close();
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void zipBook(final Book b) {
        Ui.toast(this, "开始压缩…");
        pool.execute(new Runnable() {
            public void run() {
                final boolean ok = writeZip(b);
                ui.post(new Runnable() {
                    public void run() {
                        if (ok) {
                            Ui.toast(MainActivity.this, "已导出：" + ExportProvider.DIR + "/" + b.title + ".zip");
                        } else {
                            Ui.toast(MainActivity.this, "压缩失败");
                        }
                    }
                });
            }
        });
    }

    /** 把 b 挪到 target 的位置上（整库顺序里生效） */
    private void reorderTo(Book b, Book target) {
        List<String> dirs = store.shelfDirs();
        dirs.remove(b.dir);
        int idx = dirs.indexOf(target.dir);
        if (idx < 0) {
            idx = dirs.size();
        }
        dirs.add(idx, b.dir);
        store.setShelfDirs(dirs);
        sort = "shelf";
        reload();
        if (dragMode) {
            dragMode = false;
            Ui.toast(this, "顺序已更新，已退出拖动模式");
        } else {
            Ui.toast(this, "顺序已更新");
        }
    }

    private void moveBook(Book b, int delta) {
        List<String> dirs = store.shelfDirs();
        if (!dirs.contains(b.dir)) {
            dirs.add(0, b.dir);
        }
        int pos = dirs.indexOf(b.dir);
        dirs.remove(pos);
        int np;
        if (delta == Integer.MIN_VALUE) {
            np = 0;
        } else {
            np = Math.max(0, Math.min(dirs.size(), pos + delta));
        }
        dirs.add(np, b.dir);
        store.setShelfDirs(dirs);
        sort = "shelf";
        reload();
    }

    // ---------------- 对话框 ----------------

    private void showSortDialog() {
        new AlertDialog.Builder(this)
                .setTitle("排序")
                .setItems(SORT_LABEL, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        sort = SORT_KEYS[which];
                        reload();
                    }
                })
                .show();
    }

    private void showSettings() {
        if (settingsBody == null) {
            return;
        }
        settingsBody.removeAllViews();

        // ---- 顶栏：标题 + 返回 ----
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(0, 0, 0, Ui.dp(this, 6));
        TextView hd = new TextView(this);
        hd.setText("设置");
        hd.setTextColor(Ui.TEXT);
        hd.setTextSize(22);
        head.addView(hd, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView close = new TextView(this);
        close.setText("‹ 返回");
        close.setTextColor(Ui.TEXT);
        close.setTextSize(13);
        close.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        close.setBackground(Ui.rounded(Ui.CARD2, 10, this));
        close.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                closeSettingsPanel();
            }
        });
        head.addView(close);
        settingsBody.addView(head);

        // ---- 一眼可见的状态 ----
        Map<String, Integer> ag = store.groups("author");
        int loose = ag.containsKey(Store.LOOSE) ? ag.get(LOOSE_KEY()).intValue() : 0;
        TextView info = new TextView(this);
        info.setText(store.books.size() + " 套 · " + (ag.size() - (loose > 0 ? 1 : 0))
                + " 位作者 · " + store.groups("tag").size() + " 个标签\n"
                + (store.jmCookie().length() > 0 ? "JM 已登录" : "JM 未登录")
                + " · 站点 " + curBase().replaceAll("^https?://", ""));
        info.setTextColor(Ui.TEXT2);
        info.setTextSize(11);
        info.setPadding(0, 0, 0, Ui.dp(this, 14));
        settingsBody.addView(info);

        // ---- 书架 ----
        LinearLayout shelf = group("书架");
        shelf.addView(row("扫描目录", store.roots().size() + " 个目录",
                new View.OnClickListener() {
                    public void onClick(View v) {
                        editRootsDialog();
                    }
                }));
        shelf.addView(row("导入文件", "PDF / 图片，移进导入区",
                new View.OnClickListener() {
                    public void onClick(View v) {
                        pickFiles();
                    }
                }));
        shelf.addView(row("重新扫描", "重扫目录并重排作者",
                new View.OnClickListener() {
                    public void onClick(View v) {
                        scanNow();
                    }
                }));
        shelf.addView(toggle("列表模式", "一行一本，信息更全", listMode,
                new android.widget.CompoundButton.OnCheckedChangeListener() {
                    public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
                        if (listMode != on) {
                            listBtn.performClick();
                        }
                    }
                }));
        settingsBody.addView(shelf);

        // ---- 浏览 ----
        LinearLayout view = group("浏览");
        view.addView(toggle("浅色主题", "白底深字（切换后界面重建）", store.lightTheme(),
                new android.widget.CompoundButton.OnCheckedChangeListener() {
                    public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
                        store.setLightTheme(on);
                        Ui.applyTheme(on);
                        recreate();
                    }
                }));
        view.addView(toggle("同名合并", "同一本只显示一张卡", "same".equals(sort),
                new android.widget.CompoundButton.OnCheckedChangeListener() {
                    public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
                        sort = on ? "same" : "shelf";
                        reload();
                    }
                }));
        view.addView(toggle("拖动排序", "长按卡片直接拖到新位置", dragMode,
                new android.widget.CompoundButton.OnCheckedChangeListener() {
                    public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
                        dragMode = on;
                        reload();
                    }
                }));
        settingsBody.addView(view);

        // ---- JM / EH ----
        LinearLayout jm = group("JM / EH");
        jm.addView(row("登录 JM", store.jmCookie().length() > 0 ? "已保存登录状态" : "点这里登录",
                new View.OnClickListener() {
                    public void onClick(View v) {
                        loginJm();
                    }
                }));
        jm.addView(row("同步收藏", "抓「我的收藏」里的作品",
                new View.OnClickListener() {
                    public void onClick(View v) {
                        syncJmFavorites();
                    }
                }));
        jm.addView(row("收藏页路径", store.jmFavPath().length() > 0
                        ? store.jmFavPath() : "未设置，自动探测",
                new View.OnClickListener() {
                    public void onClick(View v) {
                        editFavPath();
                    }
                }));
        jm.addView(row("站点域名", curBase().replaceAll("^https?://", ""),
                new View.OnClickListener() {
                    public void onClick(View v) {
                        editJmBase();
                    }
                }));
        jm.addView(row("下载", (DlService.TASKS.size() > 0
                        ? DlService.TASKS.size() + " 个任务" : "队列为空") + " · 暂停 / 重试",
                new View.OnClickListener() {
                    public void onClick(View v) {
                        DlPage.show(MainActivity.this);
                    }
                }));
        jm.addView(row("下载限速", (store.dlLimitKb() > 0
                        ? store.dlLimitKb() + " KB/s" : "不限速") + " · 点这里改",
                new View.OnClickListener() {
                    public void onClick(View v) {
                        pickLimit();
                    }
                }));
        jm.addView(toggle("仅 Wi-Fi 下载", "移动网络下排队不动", store.wifiOnly(),
                new android.widget.CompoundButton.OnCheckedChangeListener() {
                    public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
                        store.setWifiOnly(on);
                    }
                }));
        jm.addView(row("收藏列表", store.jmFav().length() + " 个收藏",
                new View.OnClickListener() {
                    public void onClick(View v) {
                        showJmFavManager();
                    }
                }));
        settingsBody.addView(jm);

        // ---- 自定义站点 ----
        LinearLayout siteGroup = group("站点");
        siteGroup.addView(row("管理自定义站点",
                Sites.count(this) + " 个站点 · 任意漫画站都能放进来",
                new View.OnClickListener() {
                    public void onClick(View v) {
                        SitePage.show(MainActivity.this, q);
                    }
                }));
        siteGroup.addView(row("打开默认站点",
                Sites.activeSite(this) == null ? "还没有站点，先添加一个"
                        : Sites.activeSite(this).label(),
                new View.OnClickListener() {
                    public void onClick(View v) {
                        Sites.Site s = Sites.activeSite(MainActivity.this);
                        if (s == null) {
                            SitePage.show(MainActivity.this, q);
                        } else {
                            BrowserShell.open(MainActivity.this, s, "", q);
                        }
                    }
                }));
        settingsBody.addView(siteGroup);


        // ---- 整理 ----
        LinearLayout tidy = group("整理");
        tidy.addView(row("全库整理", "重扫 + 套用作者/标签 + 按规则重排",
                new View.OnClickListener() {
                    public void onClick(View v) {
                        tidyAll();
                    }
                }));
        tidy.addView(row("修复被切的图", "还原站点打乱的页图",
                new View.OnClickListener() {
                    public void onClick(View v) {
                        repairScrambled();
                    }
                }));
        tidy.addView(row("合并相同漫画", store.mergedCount() > 0
                        ? "已合并 " + store.mergedCount() + " 本" : "按同名归组，合并重复副本",
                new View.OnClickListener() {
                    public void onClick(View v) {
                        showSameMerge();
                    }
                }));
        tidy.addView(row("补全作者与分类", store.metaCount() > 0
                        ? "已记录 " + store.metaCount() + " 本，可补旧下载"
                        : "从 JM 抓作者/标签，补旧下载",
                new View.OnClickListener() {
                    public void onClick(View v) {
                        fetchMissingMeta();
                    }
                }));
        tidy.addView(row("编辑标签", "重命名 / 删除 / 新建",
                new View.OnClickListener() {
                    public void onClick(View v) {
                        showTagManager();
                    }
                }));
        settingsBody.addView(tidy);

        // ---- 高级 ----
        LinearLayout adv = group("高级");
        adv.addView(row("备份配置", "标签 / 顺序 / 页序",
                new View.OnClickListener() {
                    public void onClick(View v) {
                        backupConfig();
                    }
                }));
        adv.addView(row("恢复配置", "从备份文件读回",
                new View.OnClickListener() {
                    public void onClick(View v) {
                        restoreConfig();
                    }
                }));
        adv.addView(row("联网更新作者标签", "从 e-hentai 抓 artist / parody",
                new View.OnClickListener() {
                    public void onClick(View v) {
                        startEhUpdate();
                    }
                }));
        adv.addView(row("运行自检", "存储 / 解码 / 分组 / 目录",
                new View.OnClickListener() {
                    public void onClick(View v) {
                        runSelfCheck();
                    }
                }));
        adv.addView(row("批量导出当前筛选", "把列表里的作品打包导出",
                new View.OnClickListener() {
                    public void onClick(View v) {
                        exportAll();
                    }
                }));
        settingsBody.addView(adv);

        TextView ver = new TextView(this);
        ver.setText("天鹅绒房间 " + versionName() + " · 天鹅绒界面");
        ver.setTextColor(Ui.TEXT3);
        ver.setTextSize(10);
        ver.setGravity(Gravity.CENTER);
        ver.setPadding(0, Ui.dp(this, 18), 0, Ui.dp(this, 6));
        settingsBody.addView(ver);
    }

    private String LOOSE_KEY() {
        return Store.LOOSE;
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "";
        }
    }

    /** 一块设置卡片：小标题 + 圆角容器 */
    private LinearLayout group(String title) {
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(Ui.TEXT3);
        t.setTextSize(11);
        t.setLetterSpacing(0.1f);
        t.setPadding(Ui.dp(this, 6), Ui.dp(this, 18), 0, Ui.dp(this, 8));
        settingsBody.addView(t);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(Ui.card(this, 16));
        box.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        return box;
    }

    /** 一行：标题 + 说明 + › */
    private LinearLayout row(String title, String sub, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12));
        row.setClickable(true);
        row.setFocusable(true);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t1 = new TextView(this);
        t1.setText(title);
        t1.setTextColor(Ui.TEXT);
        t1.setTextSize(14);
        col.addView(t1);
        if (sub != null && sub.length() > 0) {
            TextView t2 = new TextView(this);
            t2.setText(sub);
            t2.setTextColor(Ui.TEXT3);
            t2.setTextSize(11);
            t2.setPadding(0, Ui.dp(this, 2), 0, 0);
            t2.setMaxLines(1);
            t2.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            col.addView(t2);
        }
        row.addView(col, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ImageView arrow = new ImageView(this);
        arrow.setImageDrawable(new Ui.Icon(Ui.IC_BACK, Ui.TEXT3, Ui.dp(this, 1.6f)));
        arrow.setRotation(180f);
        int ap = Ui.dp(this, 8);
        arrow.setPadding(ap, ap, ap, ap);
        row.addView(arrow, new LinearLayout.LayoutParams(Ui.dp(this, 32), Ui.dp(this, 32)));
        if (click != null) {
            row.setOnClickListener(click);
        }
        LinearLayout wrap = new LinearLayout(this);
        wrap.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return wrap;
    }

    /** 一行：标题 + 说明 + 开关 */
    private LinearLayout toggle(String title, String sub, boolean on,
            android.widget.CompoundButton.OnCheckedChangeListener l) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t1 = new TextView(this);
        t1.setText(title);
        t1.setTextColor(Ui.TEXT);
        t1.setTextSize(14);
        col.addView(t1);
        if (sub != null && sub.length() > 0) {
            TextView t2 = new TextView(this);
            t2.setText(sub);
            t2.setTextColor(Ui.TEXT3);
            t2.setTextSize(11);
            t2.setPadding(0, Ui.dp(this, 2), 0, 0);
            col.addView(t2);
        }
        row.addView(col, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        android.widget.Switch sw = new android.widget.Switch(this);
        sw.setChecked(on);
        sw.setOnCheckedChangeListener(l);
        row.addView(sw);
        LinearLayout wrap = new LinearLayout(this);
        wrap.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return wrap;
    }

    /** 扫描目录编辑（原来那一大块输入框挪进对话框） */
    private void editRootsDialog() {
        final EditText roots = new EditText(this);
        roots.setText(TextUtils.join("\n", store.roots()));
        roots.setTextSize(13);
        roots.setTextColor(Ui.TEXT);
        roots.setBackground(Ui.rounded(Ui.CARD2, 10, this));
        roots.setPadding(Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10));
        roots.setMinLines(4);
        roots.setGravity(Gravity.TOP | Gravity.START);
        roots.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 16), 0);
        TextView tip = new TextView(this);
        tip.setText("一行一个路径。改完点保存会重新扫描。");
        tip.setTextColor(Ui.TEXT3);
        tip.setTextSize(11);
        tip.setPadding(0, 0, 0, Ui.dp(this, 8));
        box.addView(tip);
        box.addView(roots);
        TextView pick = new TextView(this);
        pick.setText("用选择器添加一个文件夹");
        pick.setTextColor(Ui.ACCENT);
        pick.setTextSize(12);
        pick.setPadding(0, Ui.dp(this, 10), 0, 0);
        pick.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                pickFolder();
            }
        });
        box.addView(pick);

        new AlertDialog.Builder(this)
                .setTitle("扫描目录")
                .setView(box)
                .setPositiveButton("保存并重扫", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        List<String> rs = new ArrayList<String>();
                        for (String line : roots.getText().toString().split("\n")) {
                            String t = line.trim();
                            if (t.length() > 0) {
                                rs.add(t);
                            }
                        }
                        store.setRoots(rs);
                        scanNow();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 拉出设置面板（跟手动画） */
    private void openSettingsPanel() {
        showSettings();
        if (settingsPanel == null) {
            return;
        }
        settingsVisible = true;
        settingsPanel.animate().translationX(0f).setDuration(220).start();
        if (swipeDim != null) {
            swipeDim.animate().alpha(0.35f).setDuration(220).start();
        }
    }

    private void closeSettingsPanel() {
        if (settingsPanel == null) {
            return;
        }
        settingsVisible = false;
        int w = settingsPanel.getWidth() == 0
                ? getResources().getDisplayMetrics().widthPixels : settingsPanel.getWidth();
        settingsPanel.animate().translationX(w).setDuration(200).start();
        if (swipeDim != null) {
            swipeDim.animate().alpha(0f).setDuration(200).start();
        }
    }

    /** 让相册/媒体库忽略这些目录（文件管理器仍可见） */
    private void hideFromGallery() {
        try {
            String[] dirs = {"/sdcard/天鹅绒房间", "/sdcard/天鹅绒房间/jm"};
            for (String d : dirs) {
                File dir = new File(d);
                if (!dir.isDirectory()) {
                    dir.mkdirs();
                }
                File f = new File(dir, ".nomedia");
                if (!f.isFile()) {
                    java.io.FileOutputStream fo = new java.io.FileOutputStream(f);
                    fo.write(new byte[0]);
                    fo.close();
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void scanNow() {
        Ui.toast(this, "扫描中…");
        store.startScan(new Store.ScanCallback() {
            public void onDone(int count) {
                ui.post(new Runnable() {
                    public void run() {
                        covers.evictAll();
                        reload();
                        Ui.toast(MainActivity.this, "扫描完成：" + store.books.size() + " 套");
                    }
                });
            }
        });
    }

    private void pickFolder() {
        Intent it = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(it, REQ_TREE);
        } catch (Exception e) {
            Ui.toast(this, "没有文件选择器");
        }
    }

    private void pickFiles() {
        Intent it = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        it.addCategory(Intent.CATEGORY_OPENABLE);
        it.setType("*/*");
        it.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(it, REQ_IMPORT);
        } catch (Exception e) {
            Ui.toast(this, "没有文件选择器");
        }
    }

    private void exportAll() {
        final List<Book> snapshot = new ArrayList<Book>(list);
        if (snapshot.isEmpty()) {
            Ui.toast(this, "当前没有可导出的漫画");
            return;
        }
        Ui.toast(this, "开始批量导出 " + snapshot.size() + " 套…");
        pool.execute(new Runnable() {
            public void run() {
                int ok = 0;
                for (Book b : snapshot) {
                    if (writeZip(b)) {
                        ok++;
                    }
                }
                final int done = ok;
                ui.post(new Runnable() {
                    public void run() {
                        Ui.toast(MainActivity.this, "导出完成 " + done + " 套 → " + ExportProvider.DIR);
                        showExports();
                    }
                });
            }
        });
    }

    private void showExports() {
        File dir = new File(ExportProvider.DIR);
        File[] fs = dir.listFiles();
        if (fs == null || fs.length == 0) {
            Ui.toast(this, "还没有导出过压缩包");
            return;
        }
        final List<File> zips = new ArrayList<File>();
        for (File f : fs) {
            if (f.getName().endsWith(".zip")) {
                zips.add(f);
            }
        }
        if (zips.isEmpty()) {
            Ui.toast(this, "没有 zip 文件");
            return;
        }
        String[] names = new String[zips.size()];
        for (int i = 0; i < zips.size(); i++) {
            names[i] = zips.get(i).getName() + "  ("
                    + (zips.get(i).length() / 1024 / 1024) + " MB)";
        }
        new AlertDialog.Builder(this)
                .setTitle("已导出的压缩包")
                .setItems(names, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        File f = zips.get(which);
                        Uri u = ExportProvider.uriFor(f.getName());
                        Intent share = new Intent(Intent.ACTION_SEND);
                        share.setType("application/zip");
                        share.putExtra(Intent.EXTRA_STREAM, u);
                        share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(Intent.createChooser(share, "分享压缩包"));
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void backupConfig() {
        try {
            File out = new File("/sdcard/Download/天鹅绒房间备份.json");
            File f = store.exportConfig(out.getParentFile());
            Ui.toast(this, "已备份：" + f.getAbsolutePath());
        } catch (Exception e) {
            Ui.toast(this, "备份失败：" + e.getClass().getSimpleName());
        }
    }

    private void restoreConfig() {
        Intent it = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        it.addCategory(Intent.CATEGORY_OPENABLE);
        it.setType("application/json");
        try {
            startActivityForResult(it, REQ_BACKUP);
        } catch (Exception e) {
            Ui.toast(this, "没有文件选择器");
        }
    }

    private void runSelfCheck() {
        final List<String> lines = store.selfCheck();
        StringBuilder sb = new StringBuilder();
        for (String line : lines) {
            sb.append(line).append('\n');
        }
        new AlertDialog.Builder(this)
                .setTitle("自检结果")
                .setMessage(sb.toString())
                .setPositiveButton("好", null)
                .show();
    }

    private void startEhUpdate() {
        final ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        final TextView text = new TextView(this);
        text.setTextColor(Ui.TEXT2);
        text.setTextSize(12);
        text.setPadding(0, Ui.dp(this, 8), 0, 0);
        text.setText("准备中…");

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 18), Ui.dp(this, 12), Ui.dp(this, 18), 0);
        box.addView(bar);
        box.addView(text);

        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("联网更新作者标签")
                .setView(box)
                .setNegativeButton("关闭", null)
                .create();
        dlg.show();

        new Thread(new Runnable() {
            public void run() {
                new EhFetcher(MainActivity.this).start(new EhFetcher.Progress() {
                    public void onProgress(final int percent, final String msg) {
                        ui.post(new Runnable() {
                            public void run() {
                                bar.setProgress(percent);
                                text.setText(msg);
                            }
                        });
                    }

                    public void onBlocked(final boolean blocked, final String reason) {
                        ui.post(new Runnable() {
                            public void run() {
                                if (blocked) {
                                    text.setText("网络不可用，稍后自动重试…");
                                }
                            }
                        });
                    }

                    public void onDone(final boolean ok, final String msg) {
                        ui.post(new Runnable() {
                            public void run() {
                                if (dlg.isShowing()) {
                                    dlg.dismiss();
                                }
                                store.loadEhTags();
                                reload();
                                Ui.toast(MainActivity.this, msg);
                            }
                        });
                    }
                });
            }
        }).start();
    }

    @Override
    public void onBackPressed() {
        if (settingsOpened()) {
            closeSettingsPanel();
            return;
        }
        super.onBackPressed();
    }

    private int panelWidth() {
        if (settingsPanel != null && settingsPanel.getWidth() > 0) {
            return settingsPanel.getWidth();
        }
        return (int) (getResources().getDisplayMetrics().widthPixels * 0.88f);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null) {
            return;
        }
        if (req == REQ_TREE && data.getData() != null) {
            Uri u = data.getData();
            String path = u.getPath();
            if (path != null) {
                List<String> rs = store.roots();
                if (!rs.contains(path)) {
                    rs.add(path);
                    store.setRoots(rs);
                    scanNow();
                } else {
                    Ui.toast(this, "这个目录已经在书架里了");
                }
            }
        } else if (req == REQ_BACKUP && data.getData() != null) {
            try {
                java.io.InputStream in = getContentResolver().openInputStream(data.getData());
                File tmp = new File(getCacheDir(), "restore.json");
                java.io.FileOutputStream fo = new java.io.FileOutputStream(tmp);
                byte[] buf = new byte[8192];
                int r;
                while ((r = in.read(buf)) > 0) {
                    fo.write(buf, 0, r);
                }
                in.close();
                fo.close();
                if (store.importConfig(tmp)) {
                    reload();
                    Ui.toast(this, "配置已恢复");
                } else {
                    Ui.toast(this, "恢复失败：文件格式不对");
                }
            } catch (Exception e) {
                Ui.toast(this, "恢复失败：" + e.getClass().getSimpleName());
            }
        }
    }
}
