package com.yg.shelf;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 预览图诊断：探测 JM 图片的真实响应（状态码 / Content-Type / Content-Length / 实际字节 /
 * 解码宽高）并与本地已下载文件对比，把「被切」定位到具体环节。
 *
 * 三种可能，报告会直接区分：
 *   - 远端给的就是缩略/裁剪版（解码宽高比与本地文件不同）
 *   - 传输被截断（content-length 与实际字节不符 / 解码失败）
 *   - 客户端解码或控件尺寸问题（远端和本地一致，但显示高度算错）
 */
public class JmDiag {

    private static final String UA = "Mozilla/5.0 (Linux; Android 13; Pixel 7) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36";
    private static final String LOG = "/sdcard/天鹅绒房间/preview_diag.log";
    /** 解码上限：超过就按 2 的幂降采样，避免 OOM 后拿到 null（原来的「半张图」来源之一） */
    private static final int MAX_DECODE = 2048;

    /** 一次探测结果 */
    public static class Probe {
        public String url = "";
        public int status;
        public String ctype = "";
        public long clen = -1;
        public long bytes = -1;
        public int w;
        public int h;
        public boolean ok;
        public long ms;
        public String err = "";
        public Bitmap bmp;
        public int sample = 1;
        public int scanW;
        public int scanH;

        public String line() {
            StringBuilder sb = new StringBuilder();
            sb.append("HTTP ").append(status).append(" · ").append(ctype);
            sb.append(" · 声明 ").append(clen < 0 ? "?" : String.valueOf(clen));
            sb.append("B · 实收 ").append(bytes < 0 ? "?" : String.valueOf(bytes)).append("B");
            if (ok) {
                sb.append(" · ").append(scanW).append("×").append(scanH);
                if (sample > 1) {
                    sb.append(" (1/").append(sample).append(" 解码 ").append(w).append("×").append(h).append(")");
                }
                double ar = scanH <= 0 ? 0 : (double) scanW / (double) scanH;
                sb.append(String.format(Locale.ROOT, " · 宽高比 %.3f", ar));
            } else {
                sb.append(" · 解码失败 ").append(err);
            }
            sb.append(" · ").append(ms).append("ms");
            if (clen > 0 && bytes >= 0 && bytes != clen) {
                sb.append("  ← 长度不符，传输被截断");
            }
            return sb.toString();
        }
    }

    private static final ExecutorService POOL = Executors.newFixedThreadPool(2);

    /** 只读探测：拿字节、看长度、解出真实宽高（大图按上限降采样） */
    public static Probe probe(String url, String cookie, String referer) {
        return probe(url, cookie, referer, MAX_DECODE);
    }

    public static Probe probe(String url, String cookie, String referer, int maxPx) {
        Probe p = new Probe();
        p.url = url;
        long t0 = System.currentTimeMillis();
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Referer", referer);
            if (cookie != null && cookie.length() > 0) {
                c.setRequestProperty("Cookie", cookie);
            }
            p.status = c.getResponseCode();
            p.ctype = String.valueOf(c.getContentType());
            p.clen = c.getContentLength();
            InputStream in = c.getInputStream();
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[64 * 1024];
            int r;
            while ((r = in.read(buf)) > 0) {
                bo.write(buf, 0, r);
            }
            in.close();
            byte[] data = bo.toByteArray();
            p.bytes = data.length;
            BitmapFactory.Options b0 = new BitmapFactory.Options();
            b0.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, b0);
            p.scanW = b0.outWidth;
            p.scanH = b0.outHeight;
            if (p.scanW <= 0 || p.scanH <= 0) {
                p.err = "头部解不出宽高（文件可能不完整）";
            } else {
                int max = Math.max(p.scanW, p.scanH);
                int s = 1;
                while (max / s > Math.max(360, maxPx)) {
                    s *= 2;
                }
                BitmapFactory.Options b1 = new BitmapFactory.Options();
                b1.inSampleSize = s;
                b1.inPreferredConfig = Bitmap.Config.RGB_565;
                Bitmap bm = BitmapFactory.decodeByteArray(data, 0, data.length, b1);
                p.sample = s;
                if (bm == null) {
                    p.err = "整图解码返回 null";
                } else {
                    p.ok = true;
                    p.bmp = bm;
                    p.w = bm.getWidth();
                    p.h = bm.getHeight();
                }
            }
        } catch (Throwable e) {
            p.err = e.getClass().getSimpleName();
        } finally {
            p.ms = System.currentTimeMillis() - t0;
            if (c != null) {
                c.disconnect();
            }
        }
        log("probe " + url + " -> " + p.line());
        return p;
    }

    /** 本地文件宽高（下载下来的那张） */
    public static int[] fileSize(File f) {
        if (f == null || !f.isFile()) {
            return new int[]{0, 0};
        }
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getAbsolutePath(), o);
        return new int[]{o.outWidth, o.outHeight, (int) Math.min(Integer.MAX_VALUE, f.length())};
    }

    public static void log(String s) {
        Dbg.log("DIAG " + s);
        append(s);
    }

    private static synchronized void append(String s) {
        try {
            File f = new File(LOG);
            if (f.length() > 512 * 1024) {
                f.delete();
            }
            FileOutputStream fo = new FileOutputStream(f, true);
            String ts = new java.text.SimpleDateFormat("HH:mm:ss", Locale.ROOT)
                    .format(new java.util.Date());
            fo.write((ts + " " + s + "\n").getBytes("UTF-8"));
            fo.close();
        } catch (Throwable ignored) {
        }
    }

    /**
     * 诊断面板：拉章节 → 逐张探测前 N 页 → 与本地已下载文件对比宽高。
     * 结论直接写在报告开头，用户一眼能看出是「远端给的图不同」还是「传输截断」。
     */
    public static void show(final Activity act, final String albumId, final String title) {
        final TextView tip = new TextView(act);
        tip.setText("诊断中…（取章节和图片地址，逐张探测前 10 页）");
        tip.setTextColor(Ui.TEXT2);
        tip.setTextSize(13);
        tip.setPadding(Ui.dp(act, 16), Ui.dp(act, 16), Ui.dp(act, 16), Ui.dp(act, 16));
        final AlertDialog dlg = new AlertDialog.Builder(act)
                .setTitle("预览诊断")
                .setView(tip)
                .setNegativeButton("关闭", null)
                .create();
        dlg.show();

        POOL.execute(new Runnable() {
            public void run() {
                StringBuilder sb = new StringBuilder();
                sb.append("作品：").append(title).append("  (id ").append(albumId).append(")\n");
                Store st = Store.get(act);
                JmClient c = new JmClient();
                c.setCookie(st.jmCookie());
                List<String> chapters = c.chapters(albumId);
                if (chapters.isEmpty()) {
                    chapters.add(albumId);
                }
                sb.append("章节数：").append(chapters.size()).append('\n');
                String pid = chapters.get(0);
                List<String> imgs = c.images(pid);
                sb.append("首章 ").append(pid).append(" 图片数：").append(imgs.size()).append('\n');
                if (imgs.isEmpty()) {
                    sb.append("\n没取到图片地址：先确认已登录 / 镜像可用。\n");
                    post(act, dlg, sb.toString());
                    return;
                }
                File dir = JmPaths.dirOf(albumId);
                sb.append("本地目录：").append(dir == null ? "（未下载）" : dir.getAbsolutePath())
                        .append('\n');
                sb.append("解码上限：").append(MAX_DECODE).append("px（超过按 1/2^n 降采样）\n\n");

                int mismatch = 0;
                int truncated = 0;
                int n = Math.min(10, imgs.size());
                for (int i = 0; i < n; i++) {
                    Probe p = probe(imgs.get(i), st.jmCookie(), c.referer());
                    sb.append("第 ").append(i + 1).append(" 页\n  ")
                            .append(shortUrl(imgs.get(i))).append("\n  ")
                            .append(p.line()).append('\n');
                    File local = dir == null ? null
                            : new File(dir, String.format(Locale.ROOT, "001_%04d.webp", i + 1));
                    if (local == null || !local.isFile()) {
                        File jpg = dir == null ? null
                                : new File(dir, String.format(Locale.ROOT, "001_%04d.jpg", i + 1));
                        if (jpg != null && jpg.isFile()) {
                            local = jpg;
                        }
                    }
                    if (local != null && local.isFile()) {
                        int[] fs = fileSize(local);
                        sb.append("  本地：").append(fs[0]).append("×").append(fs[1])
                                .append("  ").append(fs[2]).append("B");
                        if (fs[0] > 0 && p.scanW > 0) {
                            double wr = (double) p.scanW / fs[0];
                            if (Math.abs(wr - 1.0) > 0.02) {
                                mismatch++;
                                sb.append(String.format(Locale.ROOT,
                                        "  ← 宽 %d vs %d（预览图与下载图不是同一张）", p.scanW, fs[0]));
                            }
                        }
                        sb.append('\n');
                    }
                    if (p.clen > 0 && p.bytes >= 0 && p.bytes != p.clen) {
                        truncated++;
                    }
                }
                sb.append("\n结论：");
                if (truncated > 0) {
                    sb.append("有 ").append(truncated)
                            .append(" 张传输长度不符 → 断点在网络层（下载器已改为 .part+校验）\n");
                } else if (mismatch > 0) {
                    sb.append("有 ").append(mismatch)
                            .append(" 张预览图与下载图宽度不同 → 预览页给的是另一版本图片\n");
                } else {
                    sb.append("远端图片与本地一致 → 显示层问题（高度/采样），已按解码比例重算\n");
                }
                sb.append("\n日志：").append(LOG).append('\n');
                post(act, dlg, sb.toString());
            }
        });
    }

    private static String shortUrl(String u) {
        int k = u.indexOf("/media/");
        return k > 0 ? ("…" + u.substring(k)) : u;
    }

    private static void post(final Activity act, final AlertDialog dlg, final String report) {
        act.runOnUiThread(new Runnable() {
            public void run() {
                if (dlg.isShowing()) {
                    dlg.dismiss();
                }
                LinearLayout box = new LinearLayout(act);
                box.setOrientation(LinearLayout.VERTICAL);
                box.setPadding(Ui.dp(act, 14), Ui.dp(act, 10), Ui.dp(act, 14), 0);

                final TextView tv = new TextView(act);
                tv.setText(report);
                tv.setTextSize(10);
                tv.setTextColor(Ui.TEXT);
                tv.setTypeface(Typeface.MONOSPACE);
                tv.setTextIsSelectable(true);
                ScrollView sc = new ScrollView(act);
                sc.addView(tv);
                box.addView(sc, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(act, 420)));

                final TextView copy = new TextView(act);
                copy.setText("复制报告");
                copy.setTextColor(Color.WHITE);
                copy.setTextSize(13);
                copy.setBackground(Ui.rounded(Ui.ACCENT, 10, act));
                copy.setPadding(Ui.dp(act, 14), Ui.dp(act, 8), Ui.dp(act, 14), Ui.dp(act, 8));
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                clp.topMargin = Ui.dp(act, 8);
                copy.setOnClickListener(new android.view.View.OnClickListener() {
                    public void onClick(android.view.View v) {
                        ClipboardManager cm = (ClipboardManager)
                                act.getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) {
                            cm.setPrimaryClip(ClipData.newPlainText("jm-diag", report));
                            Ui.toast(act, "已复制");
                        }
                    }
                });
                box.addView(copy, clp);

                new AlertDialog.Builder(act)
                        .setTitle("预览诊断报告")
                        .setView(box)
                        .setNegativeButton("关闭", null)
                        .show();
            }
        });
    }
}
