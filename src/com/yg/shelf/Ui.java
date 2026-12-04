package com.yg.shelf;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 小工具：单位、颜色、图标、胶囊、圆角卡片。
 *
 * 3.0 起界面统一走这里：颜色只有一份（暗 / 浅两套），图标是运行时画的矢量图，
 * 不再用 ⚙ ⇅ ▤ 这类字符，避免不同字体下大小不一。
 */
public class Ui {

    // ---- 天鹅绒配色：深蓝紫底 + 冷金点缀 ----
    public static int BG = Color.parseColor("#0B0D14");
    public static int SURFACE = Color.parseColor("#101420");
    public static int CARD = Color.parseColor("#161B26");
    public static int CARD2 = Color.parseColor("#1D2330");
    public static int LINE = Color.parseColor("#252C3B");
    public static int TEXT = Color.parseColor("#EAEEF6");
    public static int TEXT2 = Color.parseColor("#9AA5B8");
    public static int TEXT3 = Color.parseColor("#5C6676");
    public static int ACCENT = Color.parseColor("#6E8BFF");
    public static int ACCENT_BG = Color.parseColor("#1C2440");
    public static int GOLD = Color.parseColor("#D8B26A");
    public static int OK = Color.parseColor("#7BD3A0");
    public static int DANGER = Color.parseColor("#FF8A80");
    public static int SCRIM = Color.parseColor("#CC05070C");

    public static void applyTheme(boolean light) {
        if (light) {
            BG = Color.parseColor("#F4F6FA");
            SURFACE = Color.parseColor("#FFFFFF");
            CARD = Color.parseColor("#FFFFFF");
            CARD2 = Color.parseColor("#EDF0F7");
            LINE = Color.parseColor("#DFE5EF");
            TEXT = Color.parseColor("#12151C");
            TEXT2 = Color.parseColor("#59616F");
            TEXT3 = Color.parseColor("#98A1AF");
            ACCENT = Color.parseColor("#3857C7");
            ACCENT_BG = Color.parseColor("#E6ECFB");
            GOLD = Color.parseColor("#A8791F");
            OK = Color.parseColor("#2E8B57");
            DANGER = Color.parseColor("#C0392B");
            SCRIM = Color.parseColor("#99081018");
        } else {
            BG = Color.parseColor("#0B0D14");
            SURFACE = Color.parseColor("#101420");
            CARD = Color.parseColor("#161B26");
            CARD2 = Color.parseColor("#1D2330");
            LINE = Color.parseColor("#252C3B");
            TEXT = Color.parseColor("#EAEEF6");
            TEXT2 = Color.parseColor("#9AA5B8");
            TEXT3 = Color.parseColor("#5C6676");
            ACCENT = Color.parseColor("#6E8BFF");
            ACCENT_BG = Color.parseColor("#1C2440");
            GOLD = Color.parseColor("#D8B26A");
            OK = Color.parseColor("#7BD3A0");
            DANGER = Color.parseColor("#FF8A80");
            SCRIM = Color.parseColor("#CC05070C");
        }
    }

    public static int dp(Context c, float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics());
    }

    /** 主题色带一点透明，用来做浮层/遮罩 */
    public static int alpha(int color, float a) {
        return (color & 0x00FFFFFF) | (((int) (Math.max(0f, Math.min(1f, a)) * 255)) << 24);
    }

    // ---------------- 形状 ----------------

    public static GradientDrawable rounded(int color, int radiusDp, Context c) {
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(dp(c, radiusDp));
        d.setColor(color);
        return d;
    }

    /** 卡片底：圆角 + 1px 描边，暗色下靠描边分层，不再堆满色块 */
    public static GradientDrawable card(Context c, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(dp(c, radiusDp));
        d.setColor(CARD);
        d.setStroke(Math.max(1, dp(c, 0.8f)), LINE);
        return d;
    }

    /** 内嵌小块（搜索框、胶囊、徽标底） */
    public static GradientDrawable inset(Context c, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(dp(c, radiusDp));
        d.setColor(CARD2);
        return d;
    }

    public static GradientDrawable gradient(int from, int to, int radiusDp, Context c) {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{from, to});
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    /** 封面占位：同 id 同色的柔和渐变，避免整屏一片死色 */
    public static GradientDrawable coverPlaceholder(String id, Context c) {
        int base = colorForId(id);
        int dark = Color.rgb((int) (Color.red(base) * 0.72f),
                (int) (Color.green(base) * 0.72f), (int) (Color.blue(base) * 0.78f));
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{base, dark});
        d.setCornerRadius(dp(c, 12));
        return d;
    }

    public static void divider(Context c, View v) {
        v.setBackgroundColor(LINE);
        v.setLayoutParams(new android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 0.8f))));
    }

    public static void toast(Context c, String msg) {
        Toast.makeText(c, msg, Toast.LENGTH_SHORT).show();
    }

    // ---------------- 控件 ----------------

    /** 老式文字按钮，保留给下载页等地方，样式统一成小圆角 */
    public static TextView chip(Context c, String text, boolean on) {
        TextView tv = new TextView(c);
        tv.setText(text);
        tv.setTextSize(13);
        tv.setTextColor(on ? ACCENT : TEXT2);
        tv.setPadding(dp(c, 14), dp(c, 7), dp(c, 14), dp(c, 7));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(c, 14));
        bg.setColor(on ? ACCENT_BG : Color.TRANSPARENT);
        bg.setStroke(Math.max(1, dp(c, 0.8f)), on ? alpha(ACCENT, 0.55f) : CARD2);
        tv.setBackground(bg);
        tv.setSingleLine(true);
        tv.setClickable(true);
        tv.setFocusable(true);
        return tv;
    }

    /** 主按钮 / 次按钮 */
    public static TextView button(Context c, String text, boolean primary) {
        TextView tv = new TextView(c);
        tv.setText(text);
        tv.setTextSize(14);
        tv.setGravity(android.view.Gravity.CENTER);
        tv.setTextColor(primary ? Color.WHITE : TEXT);
        tv.setPadding(dp(c, 16), dp(c, 10), dp(c, 16), dp(c, 10));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(c, 13));
        if (primary) {
            bg.setColors(new int[]{ACCENT, alpha(ACCENT, 0.82f)});
            bg.setOrientation(GradientDrawable.Orientation.LEFT_RIGHT);
        } else {
            bg.setColor(CARD2);
            bg.setStroke(Math.max(1, dp(c, 0.8f)), LINE);
        }
        tv.setBackground(bg);
        tv.setClickable(true);
        tv.setFocusable(true);
        press(tv);
        return tv;
    }

    /** 圆形图标按钮（不带文字），bg 传 false 就是纯图标 */
    public static ImageView iconButton(Context c, int kind, int boxDp, int color, boolean filled) {
        ImageView v = new ImageView(c);
        int size = dp(c, 20);
        v.setImageDrawable(new Icon(kind, color, dp(c, 1.9f)));
        int pad = dp(c, (boxDp - 20) / 2f);
        v.setPadding(pad, pad, pad, pad);
        if (filled) {
            v.setBackground(inset(c, 12));
        }
        v.setClickable(true);
        v.setLayoutParams(new android.view.ViewGroup.LayoutParams(dp(c, boxDp), dp(c, boxDp)));
        press(v);
        return v;
    }

    /** 按下轻微缩放的触摸反馈（返回 false，不影响点击 / 长按） */
    public static void press(final View v) {
        if (v == null) {
            return;
        }
        v.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View view, MotionEvent e) {
                int a = e.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) {
                    view.animate().scaleX(0.94f).scaleY(0.94f).setDuration(70).start();
                } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                    view.animate().scaleX(1f).scaleY(1f).setDuration(130).start();
                }
                return false;
            }
        });
    }

    // ---------------- 图标 ----------------

    public static final int IC_SEARCH = 1;
    public static final int IC_CLOSE = 2;
    public static final int IC_SETTINGS = 3;
    public static final int IC_GRID = 4;
    public static final int IC_LIST = 5;
    public static final int IC_SORT = 6;
    public static final int IC_HEART = 7;
    public static final int IC_HISTORY = 8;
    public static final int IC_MORE = 9;
    public static final int IC_BACK = 10;
    public static final int IC_CHEVRON = 11;
    public static final int IC_DOWNLOAD = 12;
    public static final int IC_STAR = 13;
    public static final int IC_CHECK = 14;
    public static final int IC_PLAY = 15;
    public static final int IC_CLOUD = 16;
    public static final int IC_SYNC = 17;

    /** 24×24 网格上手绘的线性图标，随 bounds 缩放 */
    public static class Icon extends Drawable {
        private final int kind;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int color;
        /** 给 wrap_content 的 ImageView 一个固有尺寸，否则会被量成 0 */
        private final int intrinsic = Math.max(1,
                (int) (android.content.res.Resources.getSystem().getDisplayMetrics().density * 24f));

        @Override
        public int getIntrinsicWidth() {
            return intrinsic;
        }

        @Override
        public int getIntrinsicHeight() {
            return intrinsic;
        }

        public Icon(int kind, int color, float strokePx) {
            this.kind = kind;
            this.color = color;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1.2f, strokePx));
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setColor(color);
        }

        public void setColor(int c) {
            color = c;
            p.setColor(c);
            invalidateSelf();
        }

        @Override
        public void setAlpha(int a) {
            p.setAlpha(a);
            invalidateSelf();
        }

        @Override
        public void setColorFilter(ColorFilter cf) {
            p.setColorFilter(cf);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.width() <= 0 || b.height() <= 0) {
                return;
            }
            float s = Math.min(b.width() / 24f, b.height() / 24f);
            int save = canvas.save();
            canvas.translate(b.left + (b.width() - 24 * s) / 2f, b.top + (b.height() - 24 * s) / 2f);
            canvas.scale(s, s);
            p.setColor(color);
            switch (kind) {
                case IC_SEARCH:
                    canvas.drawCircle(10.5f, 10.5f, 6.2f, p);
                    canvas.drawLine(15.2f, 15.2f, 20f, 20f, p);
                    break;
                case IC_CLOSE:
                    canvas.drawLine(7f, 7f, 17f, 17f, p);
                    canvas.drawLine(17f, 7f, 7f, 17f, p);
                    break;
                case IC_SETTINGS:
                    canvas.drawCircle(12f, 12f, 3.4f, p);
                    for (int i = 0; i < 8; i++) {
                        double ang = Math.PI / 4 * i;
                        float x1 = (float) (12 + Math.cos(ang) * 6.4f);
                        float y1 = (float) (12 + Math.sin(ang) * 6.4f);
                        float x2 = (float) (12 + Math.cos(ang) * 8.6f);
                        float y2 = (float) (12 + Math.sin(ang) * 8.6f);
                        canvas.drawLine(x1, y1, x2, y2, p);
                    }
                    break;
                case IC_GRID: {
                    Paint f = new Paint(p);
                    f.setStyle(Paint.Style.FILL);
                    f.setAlpha(230);
                    RectF r = new RectF();
                    for (int i = 0; i < 2; i++) {
                        for (int j = 0; j < 2; j++) {
                            r.set(4 + i * 8.5f, 4 + j * 8.5f, 4 + i * 8.5f + 6f, 4 + j * 8.5f + 6f);
                            canvas.drawRoundRect(r, 1.6f, 1.6f, f);
                        }
                    }
                    break;
                }
                case IC_LIST:
                    for (int i = 0; i < 3; i++) {
                        float y = 7f + i * 5f;
                        canvas.drawLine(9f, y, 20f, y, p);
                        Paint f = new Paint(p);
                        f.setStyle(Paint.Style.FILL);
                        canvas.drawCircle(5f, y, 1.5f, f);
                    }
                    break;
                case IC_SORT:
                    canvas.drawLine(5f, 7f, 19f, 7f, p);
                    canvas.drawLine(5f, 12f, 15f, 12f, p);
                    canvas.drawLine(5f, 17f, 11f, 17f, p);
                    break;
                case IC_HEART: {
                    Path path = new Path();
                    path.moveTo(12f, 19.4f);
                    path.cubicTo(4.2f, 14.4f, 3.4f, 8.4f, 7.2f, 6.2f);
                    path.cubicTo(9.6f, 4.8f, 11.3f, 6.6f, 12f, 7.9f);
                    path.cubicTo(12.7f, 6.6f, 14.4f, 4.8f, 16.8f, 6.2f);
                    path.cubicTo(20.6f, 8.4f, 19.8f, 14.4f, 12f, 19.4f);
                    path.close();
                    canvas.drawPath(path, p);
                    break;
                }
                case IC_HISTORY:
                    canvas.drawCircle(12f, 12f, 8f, p);
                    canvas.drawLine(12f, 8f, 12f, 12.4f, p);
                    canvas.drawLine(12f, 12.4f, 15.4f, 14.2f, p);
                    break;
                case IC_MORE: {
                    Paint f = new Paint(p);
                    f.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(12f, 6.5f, 1.6f, f);
                    canvas.drawCircle(12f, 12f, 1.6f, f);
                    canvas.drawCircle(12f, 17.5f, 1.6f, f);
                    break;
                }
                case IC_BACK:
                    canvas.drawLine(14.5f, 5.5f, 8f, 12f, p);
                    canvas.drawLine(8f, 12f, 14.5f, 18.5f, p);
                    break;
                case IC_CHEVRON:
                    canvas.drawLine(7.5f, 10f, 12f, 14.5f, p);
                    canvas.drawLine(12f, 14.5f, 16.5f, 10f, p);
                    break;
                case IC_DOWNLOAD:
                    canvas.drawLine(12f, 4.5f, 12f, 14f, p);
                    canvas.drawLine(7.5f, 10f, 12f, 14.5f, p);
                    canvas.drawLine(16.5f, 10f, 12f, 14.5f, p);
                    canvas.drawLine(5f, 19f, 19f, 19f, p);
                    break;
                case IC_STAR: {
                    Path path = new Path();
                    for (int i = 0; i < 10; i++) {
                        double ang = -Math.PI / 2 + Math.PI / 5 * i;
                        float r = (i % 2 == 0) ? 8.6f : 3.8f;
                        float x = (float) (12 + Math.cos(ang) * r);
                        float y = (float) (12 + Math.sin(ang) * r);
                        if (i == 0) {
                            path.moveTo(x, y);
                        } else {
                            path.lineTo(x, y);
                        }
                    }
                    path.close();
                    Paint f = new Paint(p);
                    f.setStyle(Paint.Style.FILL);
                    canvas.drawPath(path, f);
                    break;
                }
                case IC_CHECK:
                    canvas.drawLine(5f, 12.5f, 10f, 17.5f, p);
                    canvas.drawLine(10f, 17.5f, 19f, 6.5f, p);
                    break;
                case IC_PLAY: {
                    Path path = new Path();
                    path.moveTo(8f, 5.5f);
                    path.lineTo(19f, 12f);
                    path.lineTo(8f, 18.5f);
                    path.close();
                    Paint f = new Paint(p);
                    f.setStyle(Paint.Style.FILL);
                    canvas.drawPath(path, f);
                    break;
                }
                case IC_SYNC: {
                    RectF r = new RectF(5.2f, 5.2f, 18.8f, 18.8f);
                    canvas.drawArc(r, 35f, 285f, false, p);
                    canvas.drawLine(16.4f, 5.3f, 19.4f, 7.0f, p);
                    canvas.drawLine(19.4f, 7.0f, 18.5f, 10.2f, p);
                    break;
                }
                case IC_CLOUD:
                    canvas.drawCircle(9.5f, 12f, 3.6f, p);
                    canvas.drawCircle(14.5f, 12f, 3.6f, p);
                    canvas.drawLine(9.5f, 15.6f, 14.5f, 15.6f, p);
                    canvas.drawLine(9.5f, 8.4f, 14.5f, 8.4f, p);
                    break;
                default:
                    canvas.drawCircle(12f, 12f, 7f, p);
                    break;
            }
            canvas.restoreToCount(save);
        }
    }

    // ---------- 网络缩略图（全局共用一份缓存，避免各处重复下载） ----------

    private static final android.util.LruCache<String, Bitmap> NET =
            new android.util.LruCache<String, Bitmap>(72) {
                protected int sizeOf(String k, Bitmap b) {
                    return Math.max(1, b.getByteCount() / 1024);
                }
            };
    private static final java.util.concurrent.ExecutorService NET_POOL =
            java.util.concurrent.Executors.newFixedThreadPool(3);
    private static final android.os.Handler NET_UI =
            new android.os.Handler(android.os.Looper.getMainLooper());

    private static volatile String netCookie = "";
    private static volatile String netBase = "https://jmcomic-zzz.one";

    public static void setNetBase(String base) {
        if (base != null && base.startsWith("http")) {
            netBase = base.replaceAll("/+$", "");
        }
    }

    public static void setNetCookie(String c) {
        netCookie = c == null ? "" : c;
    }

    /** 封面地址的各种可能变体：协议相对、CDN 主机互换、CDN 与站点互换（缩略图最容易挂在这里） */
    public static java.util.List<String> coverVariants(String url) {
        java.util.List<String> out = new java.util.ArrayList<String>();
        if (url == null) {
            return out;
        }
        String u = url.trim();
        if (u.startsWith("//")) {
            u = "https:" + u;
        }
        if (!u.startsWith("http")) {
            return out;
        }
        out.add(u);
        try {
            java.net.URL p = new java.net.URL(u);
            String host = p.getHost();
            String path = p.getPath();
            String q = p.getQuery() == null ? "" : "?" + p.getQuery();
            String site = netBase.replaceAll("^https?://", "");
            String bare = host.replaceFirst("^cdn-[a-z0-9]+\\.", "")
                    .replaceFirst("^cdn\\.", "");
            for (String pre : new String[]{"cdn-msp2.", "cdn-msp.", "cdn."}) {
                String h = pre + bare;
                String alt = "https://" + h + path + q;
                if (!out.contains(alt)) {
                    out.add(alt);
                }
            }
            if (host.contains("cdn")) {
                String alt = "https://" + site + path + q;
                if (!out.contains(alt)) {
                    out.add(alt);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    /** 封面磁盘缓存：断网 / 换页回来不用重新下载，也省流量 */
    private static final java.io.File COVER_DIR = new java.io.File("/sdcard/天鹅绒房间/covers");
    private static final java.util.Map<String, Long> FAILED = new java.util.concurrent.ConcurrentHashMap<String, Long>();
    private static final long FAIL_TTL = 10 * 60 * 1000L;

    private static String coverKey(String url) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            byte[] d = md.digest(url.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) {
                sb.append(String.format("%02x", b & 0xff));
            }
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(url.hashCode());
        }
    }

    private static Bitmap loadDisk(String url) {
        try {
            if (!COVER_DIR.isDirectory() && !COVER_DIR.mkdirs()) {
                return null;
            }
            java.io.File f = new java.io.File(COVER_DIR, coverKey(url) + ".img");
            if (!f.isFile() || f.length() == 0) {
                return null;
            }
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = 2;
            o.inPreferredConfig = Bitmap.Config.RGB_565;
            return BitmapFactory.decodeFile(f.getAbsolutePath(), o);
        } catch (Throwable e) {
            return null;
        }
    }

    private static void saveDisk(String url, byte[] data) {
        try {
            if (data == null || data.length == 0) {
                return;
            }
            if (!COVER_DIR.isDirectory() && !COVER_DIR.mkdirs()) {
                return;
            }
            java.io.File f = new java.io.File(COVER_DIR, coverKey(url) + ".img");
            java.io.File tmp = new java.io.File(COVER_DIR, coverKey(url) + ".tmp");
            java.io.FileOutputStream fo = new java.io.FileOutputStream(tmp);
            fo.write(data);
            fo.close();
            tmp.renameTo(f);
        } catch (Throwable ignored) {
        }
    }

    /** 只取内存里已有的封面（滚动时用，避免边滚边解码） */
    /** 没有封面时给一个稳定色块（同一个 id 永远同色），避免整列长得一模一样 */
    public static int colorForId(String id) {
        int[] palette = {0xFF3B4A5A, 0xFF4A3B4E, 0xFF3D4A3B, 0xFF4E4436, 0xFF39424E,
                0xFF4A3F3A, 0xFF40394E, 0xFF364A46};
        int h = id == null ? 0 : id.hashCode();
        return palette[Math.abs(h) % palette.length];
    }

    public static boolean showCached(String url, ImageView view) {
        if (url == null || url.length() == 0 || view == null) {
            return false;
        }
        view.setTag(url);
        Bitmap b = NET.get(url);
        if (b != null) {
            view.setImageBitmap(b);
            view.setAlpha(1f);
            return true;
        }
        return false;
    }

    /** 单张网络图：下载字节 → 解码 → 落磁盘缓存 */
    private static Bitmap fetchOne(String url) {
        java.net.HttpURLConnection h = null;
        try {
            h = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            h.setConnectTimeout(12000);
            h.setReadTimeout(20000);
            h.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 "
                            + "(KHTML, like Gecko) Chrome/120 Mobile Safari/537.36");
            h.setRequestProperty("Referer", netBase + "/");
            h.setRequestProperty("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8");
            if (netCookie.length() > 0) {
                h.setRequestProperty("Cookie", netCookie);
            }
            if (h.getResponseCode() != 200) {
                return null;
            }
            java.io.InputStream in = h.getInputStream();
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[32 * 1024];
            int r;
            while ((r = in.read(buf)) > 0) {
                bo.write(buf, 0, r);
            }
            in.close();
            byte[] data = bo.toByteArray();
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = 2;
            o.inPreferredConfig = Bitmap.Config.RGB_565;
            Bitmap bm = BitmapFactory.decodeByteArray(data, 0, data.length, o);
            if (bm != null && (bm.getWidth() < 40 || bm.getHeight() < 40)) {
                return null;   // blank.gif / 占位图不算封面
            }
            if (bm != null) {
                saveDisk(url, data);
            }
            return bm;
        } catch (Throwable e) {
            return null;
        } finally {
            if (h != null) {
                h.disconnect();
            }
        }
    }

    /**
     * 封面兜底：先给的原地址（含多域名变体），失败再按「作品 id 猜封面路径」：
     * 站点 / media 图床的 /media/albums/&lt;id&gt;.jpg 与 &lt;id&gt;_3x4.jpg，
     * 换几个 CDN 主机都试一遍。JM 列表页常常不给封面，这条兜底能把图捞出来。
     */
    public static void loadCoverSmart(final Context c, final String url, final String albumId,
            final ImageView view) {
        if (view == null) {
            return;
        }
        final String u = url == null ? "" : url.trim();
        if (u.length() > 0) {
            Bitmap mem = NET.get(u);
            if (mem != null) {
                view.setTag(u);
                view.setImageBitmap(mem);
                view.setAlpha(1f);
                return;
            }
            Bitmap disk = loadDisk(u);
            if (disk != null) {
                NET.put(u, disk);
                view.setTag(u);
                view.setImageBitmap(disk);
                view.setAlpha(1f);
                return;
            }
        }
        final String tag = "smart:" + (albumId == null ? "" : albumId) + ":" + u;
        final boolean usable = u.length() > 0 && u.indexOf("blank") < 0
                && u.indexOf("placeholder") < 0 && u.indexOf("data:") != 0;
        view.setTag(tag);
        NET_POOL.execute(new Runnable() {
            public void run() {
                java.util.List<String> c1 = new java.util.ArrayList<String>();
                if (usable) {
                    c1.addAll(coverVariants(u));
                }
                if (albumId != null && albumId.length() > 0) {
                    String site = netBase.replaceAll("^https?://", "");
                    for (String host : new String[]{"cdn-msp2." + site, site, "cdn-msp." + site}) {
                        for (String size : new String[]{"", "_3x4"}) {
                            c1.add("https://" + host + "/media/albums/" + albumId + size + ".jpg");
                        }
                    }
                }
                Bitmap bm = null;
                String hit = "";
                for (String x : c1) {
                    bm = fetchOne(x);
                    if (bm != null) {
                        hit = x;
                        break;
                    }
                }
                final Bitmap fb = bm;
                final String fhit = hit;
                if (fb == null) {
                    FAILED.put(tag, Long.valueOf(System.currentTimeMillis()));
                    return;
                }
                NET_UI.post(new Runnable() {
                    public void run() {
                        NET.put(fhit, fb);
                        if (u.length() > 0) {
                            NET.put(u, fb);
                        }
                        if (tag.equals(view.getTag())) {
                            view.setImageBitmap(fb);
                            view.setAlpha(0f);
                            view.animate().alpha(1f).setDuration(180).start();
                        }
                    }
                });
            }
        });
    }

    public static void loadNet(final Context c, final String url, final ImageView view) {
        if (url == null || url.length() == 0 || view == null) {
            return;
        }
        final String tag = url;
        view.setTag(tag);
        Bitmap mem = NET.get(url);
        if (mem != null) {
            view.setImageBitmap(mem);
            view.setAlpha(1f);
            return;
        }
        Bitmap disk = loadDisk(url);
        if (disk != null) {
            NET.put(url, disk);
            view.setImageBitmap(disk);
            view.setAlpha(1f);
            return;
        }
        Long failAt = FAILED.get(url);
        if (failAt != null && System.currentTimeMillis() - failAt < FAIL_TTL) {
            return;   // 刚失败过，别每帧都重试
        }
        NET_POOL.execute(new Runnable() {
            public void run() {
                Bitmap bm = null;
                for (String u : coverVariants(url)) {
                    try {
                        java.net.HttpURLConnection h =
                                (java.net.HttpURLConnection) new java.net.URL(u).openConnection();
                        h.setConnectTimeout(10000);
                        h.setReadTimeout(15000);
                        h.setRequestProperty("User-Agent",
                                "Mozilla/5.0 (Linux; Android 13; Pixel 7) "
                                        + "AppleWebKit/537.36 (KHTML, like Gecko) "
                                        + "Chrome/120 Mobile Safari/537.36");
                        h.setRequestProperty("Referer", netBase + "/");
                        if (netCookie.length() > 0) {
                            h.setRequestProperty("Cookie", netCookie);
                        }
                        if (h.getResponseCode() != 200) {
                            continue;
                        }
                        java.io.InputStream in = h.getInputStream();
                        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                        byte[] buf = new byte[32 * 1024];
                        int r;
                        while ((r = in.read(buf)) > 0) {
                            bo.write(buf, 0, r);
                        }
                        in.close();
                        byte[] data = bo.toByteArray();
                        BitmapFactory.Options o = new BitmapFactory.Options();
                        o.inSampleSize = 2;
                        o.inPreferredConfig = Bitmap.Config.RGB_565;
                        bm = BitmapFactory.decodeByteArray(data, 0, data.length, o);
                        if (bm != null) {
                            saveDisk(url, data);
                            break;
                        }
                    } catch (Throwable ignored) {
                    }
                }
                final Bitmap fb = bm;
                if (fb == null) {
                    FAILED.put(url, Long.valueOf(System.currentTimeMillis()));
                }
                NET_UI.post(new Runnable() {
                    public void run() {
                        if (fb == null) {
                            return;
                        }
                        NET.put(tag, fb);
                        FAILED.remove(tag);
                        if (tag.equals(view.getTag())) {
                            view.setImageBitmap(fb);
                            view.setAlpha(0f);
                            view.animate().alpha(1f).setDuration(180).start();
                        }
                    }
                });
            }
        });
    }
}
