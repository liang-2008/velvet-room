package com.yg.shelf;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.BitmapFactory;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 前台 Service 承托 JM 下载：队列、暂停/继续、重试、断点（已下文件跳过）、通知栏进度。
 * 任务表是静态的，界面直接读 {@link #TASKS}；任务结果落盘 dl_queue.json，进程被杀后还能续。
 */
public class DlService extends Service {

    public static final int ST_WAIT = 0;
    public static final int ST_RUN = 1;
    public static final int ST_PAUSE = 2;
    public static final int ST_DONE = 3;
    public static final int ST_FAIL = 4;

    public static final String ACTION_ENQUEUE = "com.yg.shelf.dl.ENQUEUE";
    public static final String ACTION_PAUSE_ALL = "com.yg.shelf.dl.PAUSE_ALL";
    public static final String ACTION_RESUME_ALL = "com.yg.shelf.dl.RESUME_ALL";
    public static final String ACTION_RETRY_FAILED = "com.yg.shelf.dl.RETRY_FAILED";
    public static final String ACTION_PAUSE_ID = "com.yg.shelf.dl.PAUSE_ID";
    public static final String ACTION_RESUME_ID = "com.yg.shelf.dl.RESUME_ID";
    public static final String ACTION_CLEAR_DONE = "com.yg.shelf.dl.CLEAR_DONE";
    public static final String ACTION_STOP = "com.yg.shelf.dl.STOP";

    private static final int NOTIF_ID = 9001;
    private static final String CHANNEL = "jm_dl";
    private static final String UA = "Mozilla/5.0 (Linux; Android 13; Pixel 7) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36";
    private static final String STATE_FILE = "/sdcard/天鹅绒房间/dl_queue.json";

    /** 任务表（界面直接读） */
    public static final Map<String, Task> TASKS =
            new ConcurrentHashMap<String, Task>();

    private static final List<Listener> LISTENERS = new CopyOnWriteArrayList<Listener>();
    private static volatile Context APP;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile DlService inst;

    public interface Listener {
        void onDlChanged();
    }

    /** 一条下载任务 */
    public static class Task {
        /** jm / eh */
        public String src = "jm";
        public String token = "";
        public String id = "";
        public String title = "";
        public String author = "";
        public String tags = "";
        public String cover = "";
        public String dir = "";
        public int state = ST_WAIT;
        public int done;
        public int total;
        public int failed;
        public int chapter;
        public int chapters;
        public int attempt;
        public String err = "";
        public boolean paused;
        public long updated;

        public int pct() {
            if (total <= 0) {
                return 0;
            }
            return (int) Math.min(100L, done * 100L / total);
        }

        public String stateLabel() {
            switch (state) {
                case ST_RUN:
                    return "下载中 " + pct() + "%";
                case ST_PAUSE:
                    return "已暂停 " + pct() + "%";
                case ST_DONE:
                    return "已完成";
                case ST_FAIL:
                    return "失败";
                default:
                    return "等待中";
            }
        }
    }

    // ---------------- 对外接口 ----------------

    public static void addListener(Listener l) {
        if (l != null && !LISTENERS.contains(l)) {
            LISTENERS.add(l);
        }
    }

    public static void removeListener(Listener l) {
        LISTENERS.remove(l);
    }

    public static List<Task> snapshot() {
        List<Task> all = new ArrayList<Task>(TASKS.values());
        Collections.sort(all, new Comparator<Task>() {
            public int compare(Task a, Task b) {
                if (a.state != b.state) {
                    return a.state - b.state;
                }
                return a.id.compareTo(b.id);
            }
        });
        return all;
    }

    public static boolean hasRunning() {
        for (Task t : TASKS.values()) {
            if (t.state == ST_RUN || t.state == ST_WAIT) {
                return true;
            }
        }
        return false;
    }

    /** 加入下载队列（主线程调用），立刻起前台 Service */
    /** EH 作品入队（目录 /sdcard/天鹅绒房间/eh/<gid>-<标题>/） */
    public static void enqueueEh(Context ctx, String gid, String token, String title, String cover) {
        APP = ctx.getApplicationContext();
        Task t = TASKS.get(gid);
        if (t == null) {
            t = new Task();
            t.id = gid;
            TASKS.put(gid, t);
        }
        t.src = "eh";
        t.token = token == null ? "" : token;
        t.title = title == null ? "" : title;
        t.cover = cover == null ? "" : cover;
        if (t.state != ST_RUN) {
            t.state = ST_WAIT;
            t.err = "";
            t.paused = false;
        }
        t.updated = System.currentTimeMillis();
        Intent i = new Intent(ctx, DlService.class).setAction(ACTION_ENQUEUE)
                .putExtra("id", gid).putExtra("src", "eh");
        start(ctx, i);
        notifyChanged();
    }

    public static void enqueue(Context ctx, String id, String title, String author, String cover) {
        enqueue(ctx, id, title, author, cover, "");
    }

    public static void enqueue(Context ctx, String id, String title, String author, String cover,
            String tags) {
        APP = ctx.getApplicationContext();
        Task t = TASKS.get(id);
        if (t == null) {
            t = new Task();
            t.id = id;
            TASKS.put(id, t);
        }
        t.title = title == null ? "" : title;
        t.author = author == null ? "" : author;
        t.tags = tags == null ? "" : tags;
        t.cover = cover == null ? "" : cover;
        if (t.state == ST_DONE && new File(t.dir == null ? "" : t.dir).isDirectory()) {
            // 已完成就重新下（用户点了重新下载）
            t.state = ST_WAIT;
        }
        if (t.state != ST_RUN) {
            t.state = ST_WAIT;
            t.err = "";
            t.paused = false;
        }
        t.updated = System.currentTimeMillis();
        Intent i = new Intent(ctx, DlService.class).setAction(ACTION_ENQUEUE)
                .putExtra("id", id);
        start(ctx, i);
        notifyChanged();
    }

    public static void pause(String id) {
        Task t = TASKS.get(id);
        if (t != null) {
            t.paused = true;
            if (t.state == ST_RUN) {
                t.state = ST_PAUSE;
            }
            notifyChanged();
            startIfRunning();
        }
    }

    public static void resume(String id) {
        Task t = TASKS.get(id);
        if (t != null) {
            t.paused = false;
            if (t.state == ST_PAUSE || t.state == ST_FAIL) {
                t.state = ST_WAIT;
                t.err = "";
                t.failed = 0;
            }
            notifyChanged();
            startIfRunning();
        }
    }

    public static void retry(String id) {
        Task t = TASKS.get(id);
        if (t != null) {
            t.paused = false;
            t.state = ST_WAIT;
            t.err = "";
            t.failed = 0;
            t.done = 0;
            notifyChanged();
            startIfRunning();
        }
    }

    public static void remove(String id) {
        TASKS.remove(id);
        notifyChanged();
        startIfRunning();
    }

    public static void pauseAll(Context c) {
        start(c, new Intent(c, DlService.class).setAction(ACTION_PAUSE_ALL));
    }

    public static void resumeAll(Context c) {
        start(c, new Intent(c, DlService.class).setAction(ACTION_RESUME_ALL));
    }

    public static void retryFailed(Context c) {
        start(c, new Intent(c, DlService.class).setAction(ACTION_RETRY_FAILED));
    }

    public static void clearDone(Context c) {
        start(c, new Intent(c, DlService.class).setAction(ACTION_CLEAR_DONE));
    }

    public static void stopAll(Context c) {
        start(c, new Intent(c, DlService.class).setAction(ACTION_STOP));
    }

    /** 打开 App 时把上次没下完的任务重新排上（此时在前台，起前台 Service 合法） */
    public static void resumePending(Context c) {
        loadQueue();
        boolean pending = false;
        for (Task t : TASKS.values()) {
            if (t.state == ST_WAIT) {
                pending = true;
                break;
            }
        }
        if (pending) {
            Dbg.log("dl resume pending " + TASKS.size());
            resumeAll(c);
        }
    }

    private static void start(Context c, Intent i) {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                c.startForegroundService(i);
            } else {
                c.startService(i);
            }
        } catch (Exception e) {
            Dbg.ex("startDlService", e);
        }
    }

    private static void startIfRunning() {
        if (inst != null) {
            inst.ensureWorker();
            inst.updateNotification();
            inst.finishIfIdle();
            return;
        }
        if (APP != null && hasRunning()) {
            start(APP, new Intent(APP, DlService.class).setAction(ACTION_RESUME_ALL));
        }
    }

    static void notifyChanged() {
        MAIN.post(new Runnable() {
            public void run() {
                for (Listener l : LISTENERS) {
                    try {
                        l.onDlChanged();
                    } catch (Exception ignored) {
                    }
                }
            }
        });
    }

    // ---------------- Service 生命周期 ----------------

    private Thread worker;
    private volatile boolean stopping;
    private PowerManager.WakeLock wake;
    private long lastNotifyAt;
    private long lastNotifyPct = -1;
    private long lastSaveAt;

    @Override
    public void onCreate() {
        super.onCreate();
        inst = this;
        APP = getApplicationContext();
        loadQueue();
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public int onStartCommand(Intent it, int flags, int startId) {
        String act = it == null ? "" : (it.getAction() == null ? "" : it.getAction());
        if (ACTION_STOP.equals(act)) {
            stopping = true;
            saveQueueForce();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        // 先把前台通知立起来，再干活（5 秒限制）
        startForegroundCompat();
        if (ACTION_PAUSE_ALL.equals(act)) {
            for (Task t : TASKS.values()) {
                t.paused = true;
                if (t.state == ST_RUN) {
                    t.state = ST_PAUSE;
                }
            }
            saveQueue();
            notifyChanged();
            updateNotification();
            finishIfIdle();
            return START_NOT_STICKY;
        }
        if (ACTION_RESUME_ALL.equals(act)) {
            for (Task t : TASKS.values()) {
                if (t.paused) {
                    t.paused = false;
                    if (t.state == ST_PAUSE) {
                        t.state = ST_WAIT;
                    }
                }
            }
            notifyChanged();
        }
        if (ACTION_ENQUEUE.equals(act)) {
            String eid = it == null ? null : it.getStringExtra("id");
            Task et = eid == null ? null : TASKS.get(eid);
            if (et != null) {
                et.paused = false;
                if (et.state == ST_PAUSE) {
                    et.state = ST_WAIT;
                }
            }
            notifyChanged();
        }
        if (ACTION_RETRY_FAILED.equals(act)) {
            for (Task t : TASKS.values()) {
                if (t.state == ST_FAIL || t.state == ST_PAUSE) {
                    t.paused = false;
                    t.state = ST_WAIT;
                    t.err = "";
                    t.failed = 0;
                }
            }
            notifyChanged();
        }
        if (ACTION_CLEAR_DONE.equals(act)) {
            List<String> rm = new ArrayList<String>();
            for (Task t : TASKS.values()) {
                if (t.state == ST_DONE) {
                    rm.add(t.id);
                }
            }
            for (String id : rm) {
                TASKS.remove(id);
            }
            saveQueue();
            notifyChanged();
            finishIfIdle();
            return START_NOT_STICKY;
        }
        if (ACTION_PAUSE_ID.equals(act) || ACTION_RESUME_ID.equals(act)) {
            String id = it.getStringExtra("id");
            Task t = id == null ? null : TASKS.get(id);
            if (t != null) {
                boolean pause = ACTION_PAUSE_ID.equals(act);
                t.paused = pause;
                if (pause && t.state == ST_RUN) {
                    t.state = ST_PAUSE;
                } else if (!pause && (t.state == ST_PAUSE || t.state == ST_FAIL)) {
                    t.state = ST_WAIT;
                    t.err = "";
                }
                notifyChanged();
                saveQueue();
            }
        }
        ensureWorker();
        updateNotification();
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        stopping = true;
        saveQueueForce();
        releaseWake();
        inst = null;
        notifyChanged();
        super.onDestroy();
    }

    private void startForegroundCompat() {
        try {
            Notification n = buildNotification();
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(NOTIF_ID, n);
            }
        } catch (Exception e) {
            Dbg.ex("startForeground", e);
        }
    }

    private void finishIfIdle() {
        if (worker == null || !worker.isAlive()) {
            if (!hasRunning()) {
                saveQueue();
                try {
                    stopForeground(true);
                } catch (Exception ignored) {
                }
                stopSelf();
            }
        }
    }

    // ---------------- 工作线程 ----------------

    private void ensureWorker() {
        if (worker != null && worker.isAlive()) {
            return;
        }
        worker = new Thread(new Runnable() {
            public void run() {
                loop();
            }
        }, "jm-dl");
        worker.start();
    }

    private void loop() {
        acquireWake();
        try {
            while (!stopping) {
                Task t = nextTask();
                if (t == null) {
                    break;
                }
                if (Store.get(this).wifiOnly() && wifiOnly()) {
                    t.state = ST_WAIT;
                    t.err = "等待 Wi-Fi（设置里可关掉「仅 Wi-Fi」）";
                    notifyChanged();
                    break;
                }
                runTask(t);
            }
        } catch (Throwable e) {
            Dbg.ex("dl loop", e);
        } finally {
            releaseWake();
            saveQueueForce();
            notifyChanged();
            MAIN.post(new Runnable() {
                public void run() {
                    try {
                        stopForeground(true);
                    } catch (Exception ignored) {
                    }
                    stopSelf();
                }
            });
        }
    }

    /** 仅 Wi-Fi：移动网络时排队不动，切回 Wi-Fi 再继续 */
    private boolean wifiOnly() {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager)
                    getSystemService(CONNECTIVITY_SERVICE);
            if (cm == null) {
                return false;
            }
            android.net.NetworkInfo ni = cm.getActiveNetworkInfo();
            if (ni == null || !ni.isConnected()) {
                return false;
            }
            return ni.getType() != android.net.ConnectivityManager.TYPE_WIFI;
        } catch (Throwable e) {
            return false;
        }
    }

    private Task nextTask() {
        for (Task t : TASKS.values()) {
            if (t.state == ST_WAIT && !t.paused) {
                return t;
            }
        }
        return null;
    }

    private void runTask(final Task t) {
        t.state = ST_RUN;
        t.err = "";
        t.updated = System.currentTimeMillis();
        Dbg.log("dl task start " + t.id + " " + t.title);
        notifyChanged();
        if ("eh".equals(t.src)) {
            runEh(t);
            return;
        }
        try {
            JmClient c = new JmClient();
            c.setCookie(Store.get(this).jmCookie());
            List<String> photos = c.chapters(t.id);
            Dbg.log("dl chapters " + t.id + "=" + photos.size());
            if (photos.isEmpty()) {
                photos.add(t.id);
            }
            t.chapters = photos.size();
            String safe = (t.title == null ? "" : t.title).replaceAll("[\\\\/:*?\"<>|]", "_");
            if (safe.length() > 50) {
                safe = safe.substring(0, 50);
            }
            File dir = new File("/sdcard/天鹅绒房间/jm", t.id + "-" + safe);
            if (!dir.isDirectory() && !dir.mkdirs()) {
                throw new Exception("建不了目录");
            }
            t.dir = dir.getAbsolutePath();
            int total = 0;
            for (String pid : photos) {
                total += Math.max(1, c.images(pid).size());
            }
            t.total = total;
            t.done = 0;
            notifyChanged();

            int chapter = 0;
            for (String pid : photos) {
                if (stopping) {
                    break;
                }
                chapter++;
                t.chapter = chapter;
                List<String> imgs = c.images(pid);
                int pageNo = 0;
                for (String url : imgs) {
                    if (stopping) {
                        break;
                    }
                    while (t.paused && !stopping) {
                        t.state = ST_PAUSE;
                        notifyChanged();
                        sleep(200);
                    }
                    if (stopping) {
                        break;
                    }
                    t.state = ST_RUN;
                    pageNo++;
                    String ext = url.contains(".png") ? ".png"
                            : url.contains(".jpg") || url.contains(".jpeg") ? ".jpg" : ".webp";
                    File out = new File(dir, String.format(Locale.ROOT,
                            "%03d_%04d%s", chapter, pageNo, ext));
                    boolean ok;
                    int aidNum = 0;
                    try {
                        aidNum = Integer.parseInt(t.id);
                    } catch (Exception ignored) {
                    }
                    if (out.isFile() && out.length() > 0 && !broken(out)) {
                        ok = true;      // 断点：已下且能解码，直接跳过
                        JmUnscramble.fixFile(out, aidNum, pageNo);   // 老文件补还原
                    } else {
                        String[] reason = new String[]{""};
                        long t0 = System.currentTimeMillis();
                        ok = fetch(url, out, c.referer(), c.cookiePublic(), reason);
                        if (ok) {
                            JmUnscramble.fixFile(out, aidNum, pageNo);
                            throttle(out.length(), System.currentTimeMillis() - t0);
                        }
                        if (!ok) {
                            t.failed++;
                            t.err = "第 " + chapter + "-" + pageNo + " 张失败：" + reason[0];
                            Dbg.log("dl fail " + url + " " + reason[0]);
                        }
                    }
                    if (ok) {
                        t.done++;
                    }
                    t.updated = System.currentTimeMillis();
                    notifyChangedThrottled(t);
                }
            }
            if (stopping) {
                t.state = ST_WAIT;
                return;
            }
            if (t.done <= 0) {
                t.state = ST_FAIL;
                t.err = t.err.length() > 0 ? t.err : "一张都没下下来";
            } else if (t.failed > 0) {
                t.state = ST_FAIL;
                t.err = t.err + "（共 " + t.failed + " 张失败，可重试）";
            } else {
                t.state = ST_DONE;
                t.done = Math.max(t.done, t.total);
            }
            Store st = Store.get(this);
            List<String> roots = st.roots();
            if (!roots.contains("/sdcard/天鹅绒房间/jm")) {
                roots.add("/sdcard/天鹅绒房间/jm");
                st.setRoots(roots);
            }
            if (!st.isJmFav(t.id)) {
                st.addJmFav(t.id, t.title, t.author, t.cover);
            }
            if (t.state == ST_DONE) {
                st.putMeta(t.id, t.title, t.author, t.tags);   // 下载完记下作者/分类，扫描时自动分组
            }
            nomedia(dir);
            Dbg.log("dl task end " + t.id + " done=" + t.done + " failed=" + t.failed
                    + " state=" + t.state);
            st.startScan(new Store.ScanCallback() {
                public void onDone(int count) {
                    notifyChanged();
                }
            });
        } catch (Exception e) {
            t.state = ST_FAIL;
            t.err = e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : "：" + e.getMessage());
            Dbg.ex("dl task " + t.id, e);
        } finally {
            t.updated = System.currentTimeMillis();
            saveQueueForce();
            notifyChanged();
            updateNotification();
        }
    }

    /** EH 下载：逐页取真图，落 /sdcard/天鹅绒房间/eh/<gid>-<标题>/001_000N.jpg */
    private void runEh(final Task t) {
        try {
            EhClient c = new EhClient();
            c.setCookie(Store.get(this).ehCookie());
            List<String> pages = c.pageLinks(t.id, t.token, 0);
            Dbg.log("eh dl gid=" + t.id + " pages=" + pages.size());
            if (pages.isEmpty()) {
                throw new Exception("没取到页列表（可能需要登录 / 站点限流）");
            }
            String safe = JmPaths.safeName(t.title);
            File dir = new File("/sdcard/天鹅绒房间/eh", t.id + "-" + safe);
            if (!dir.isDirectory() && !dir.mkdirs()) {
                throw new Exception("建不了目录");
            }
            t.dir = dir.getAbsolutePath();
            t.total = pages.size();
            t.done = 0;
            notifyChanged();
            for (int i = 0; i < pages.size(); i++) {
                if (stopping) {
                    break;
                }
                while (t.paused && !stopping) {
                    t.state = ST_PAUSE;
                    notifyChanged();
                    sleep(200);
                }
                t.state = ST_RUN;
                String pageUrl = pages.get(i);
                String img = c.imageOf(pageUrl);
                boolean ok = false;
                if (img.length() == 0) {
                    t.failed++;
                    t.err = "第 " + (i + 1) + " 页取不到图片地址";
                } else {
                    String ext = img.contains(".png") ? ".png" : ".jpg";
                    File out = new File(dir, String.format(Locale.ROOT,
                            "%03d_%04d%s", 1, i + 1, ext));
                    if (out.isFile() && out.length() > 0 && !broken(out)) {
                        ok = true;
                    } else {
                        String[] reason = new String[]{""};
                        ok = fetch(img, out, pageUrl, c == null ? "" : Store.get(this).ehCookie(),
                                reason);
                        if (!ok) {
                            t.failed++;
                            t.err = "第 " + (i + 1) + " 页：" + reason[0];
                        }
                    }
                }
                if (ok) {
                    t.done++;
                }
                t.updated = System.currentTimeMillis();
                notifyChangedThrottled(t);
            }
            if (stopping) {
                t.state = ST_WAIT;
                return;
            }
            t.state = (t.done > 0 && t.failed == 0) ? ST_DONE : ST_FAIL;
            if (t.state == ST_DONE) {
                t.done = Math.max(t.done, t.total);
                Store.get(this).putMeta(t.id, t.title, "", t.tags);
            } else if (t.err.length() == 0) {
                t.err = "一张都没下下来";
            }
            Store st = Store.get(this);
            List<String> roots = st.roots();
            if (!roots.contains("/sdcard/天鹅绒房间/eh")) {
                roots.add("/sdcard/天鹅绒房间/eh");
                st.setRoots(roots);
            }
            nomedia(dir);
            st.startScan(new Store.ScanCallback() {
                public void onDone(int count) {
                    notifyChanged();
                }
            });
        } catch (Exception e) {
            t.state = ST_FAIL;
            t.err = e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : "：" + e.getMessage());
            Dbg.ex("eh dl " + t.id, e);
        } finally {
            t.updated = System.currentTimeMillis();
            saveQueueForce();
            notifyChanged();
            updateNotification();
        }
    }

    private void notifyChangedThrottled(Task t) {
        long now = System.currentTimeMillis();
        int pct = t.pct();
        if (pct != lastNotifyPct || now - lastNotifyAt > 600) {
            lastNotifyAt = now;
            lastNotifyPct = pct;
            notifyChanged();
            updateNotification();
        }
    }

    /** 限速：设置里填 KB/s，下载完一张就补睡到目标速度 */
    private void throttle(long bytes, long elapsedMs) {
        int kb = Store.get(this).dlLimitKb();
        if (kb <= 0 || bytes <= 0) {
            return;
        }
        long targetMs = bytes * 1000L / (kb * 1024L);
        long sleep = targetMs - elapsedMs;
        if (sleep > 0) {
            sleep(sleep);
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }

    /** 已下文件能不能解码：截断的图必须重下，否则预览/阅读会「只有半张」 */
    static boolean broken(File f) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            return o.outWidth <= 0 || o.outHeight <= 0;
        } catch (Throwable e) {
            return true;
        }
    }

    /** 下载一张图：先写 .part，校验长度和解码，再改名，最多 3 次 */
    private boolean fetch(String url, File out, String referer, String cookie, String[] reason) {
        File part = new File(out.getParentFile(), out.getName() + ".part");
        for (int attempt = 1; attempt <= 3; attempt++) {
            if (stopping) {
                reason[0] = "已取消";
                return false;
            }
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
                int code = c.getResponseCode();
                if (code != 200) {
                    reason[0] = "HTTP " + code;
                    sleep(400L * attempt);
                    continue;
                }
                long clen = c.getContentLength();
                InputStream in = c.getInputStream();
                FileOutputStream fos = new FileOutputStream(part);
                byte[] buf = new byte[64 * 1024];
                long got = 0;
                int r;
                while ((r = in.read(buf)) > 0) {
                    fos.write(buf, 0, r);
                    got += r;
                }
                fos.flush();
                fos.close();
                in.close();
                if (got <= 0) {
                    part.delete();
                    reason[0] = "拿到 0 字节";
                    continue;
                }
                if (clen > 0 && got != clen) {
                    part.delete();
                    reason[0] = "长度不符 " + got + "/" + clen;
                    continue;
                }
                if (broken(part)) {
                    part.delete();
                    reason[0] = "图片截断（解码失败）";
                    continue;
                }
                if (out.exists()) {
                    out.delete();
                }
                if (!part.renameTo(out)) {
                    // 跨挂载点等情况：退回复制
                    java.io.FileInputStream fi = new java.io.FileInputStream(part);
                    FileOutputStream fo = new FileOutputStream(out);
                    byte[] b2 = new byte[64 * 1024];
                    int n;
                    while ((n = fi.read(b2)) > 0) {
                        fo.write(b2, 0, n);
                    }
                    fi.close();
                    fo.close();
                    part.delete();
                }
                return out.length() > 0;
            } catch (Exception e) {
                reason[0] = e.getClass().getSimpleName();
                sleep(400L * attempt);
            } finally {
                if (c != null) {
                    c.disconnect();
                }
            }
        }
        return false;
    }

    private void nomedia(File dir) {
        try {
            File f = new File(dir, ".nomedia");
            if (!f.isFile()) {
                FileOutputStream fo = new FileOutputStream(f);
                fo.write(new byte[0]);
                fo.close();
            }
        } catch (Exception ignored) {
        }
    }

    // ---------------- 通知 ----------------

    private Notification buildNotification() {
        int run = 0;
        int wait = 0;
        int done = 0;
        Task cur = null;
        for (Task t : TASKS.values()) {
            if (t.state == ST_RUN) {
                run++;
                cur = t;
            } else if (t.state == ST_WAIT) {
                wait++;
            } else if (t.state == ST_DONE) {
                done++;
            }
        }
        int pct = cur == null ? 0 : cur.pct();
        String title = cur != null ? "下载中 " + pct + "%"
                : (run + wait > 0 ? "等待下载" : "下载");
        String ct = cur == null || cur.title == null ? "" : cur.title;
        String text = cur != null
                ? (ct.length() > 24 ? ct.substring(0, 24) + "…" : ct)
                + "  " + cur.done + "/" + cur.total
                : ("队列 " + (run + wait) + " 项，已完成 " + done);

        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager m = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (m != null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL, "JM 下载",
                        NotificationManager.IMPORTANCE_LOW);
                ch.setShowBadge(false);
                m.createNotificationChannel(ch);
            }
        }
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        Intent open = new Intent(this, MainActivity.class)
                .putExtra("open", "downloads")
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 1, open,
                Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        b.setContentTitle(title)
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentIntent(pi)
                .setOngoing(run + wait > 0)
                .setOnlyAlertOnce(true);
        if (cur != null) {
            b.setProgress(100, pct, cur.total <= 0);
        }
        Intent pz = new Intent(this, DlService.class).setAction(ACTION_PAUSE_ALL)
                .putExtra("id", cur == null ? "" : cur.id);
        b.addAction(new Notification.Action.Builder(
                android.R.drawable.ic_media_pause, "全部暂停",
                PendingIntent.getService(this, 2, pz,
                        Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0)).build());
        Intent rs = new Intent(this, DlService.class).setAction(ACTION_RESUME_ALL);
        b.addAction(new Notification.Action.Builder(
                android.R.drawable.ic_media_play, "继续",
                PendingIntent.getService(this, 3, rs,
                        Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0)).build());
        Intent sp = new Intent(this, DlService.class).setAction(ACTION_STOP);
        b.addAction(new Notification.Action.Builder(
                android.R.drawable.ic_menu_close_clear_cancel, "停止",
                PendingIntent.getService(this, 4, sp,
                        Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0)).build());
        return b.build();
    }

    private void updateNotification() {
        try {
            NotificationManager m = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (m != null) {
                m.notify(NOTIF_ID, buildNotification());
            }
        } catch (Throwable ignored) {
        }
    }

    // ---------------- 唤醒锁 ----------------

    private void acquireWake() {
        try {
            if (wake == null) {
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                if (pm != null) {
                    wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "shelf:dl");
                    wake.setReferenceCounted(false);
                }
            }
            if (wake != null) {
                wake.acquire(60 * 60 * 1000L);
            }
        } catch (Throwable ignored) {
        }
    }

    private void releaseWake() {
        try {
            if (wake != null && wake.isHeld()) {
                wake.release();
            }
        } catch (Throwable ignored) {
        }
    }

    // ---------------- 队列落盘 ----------------

    static synchronized void loadQueue() {
        try {
            File f = new File(STATE_FILE);
            if (!f.isFile()) {
                return;
            }
            String s = new String(readAll(f), "UTF-8");
            JSONArray a = new JSONArray(s);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) {
                    continue;
                }
                Task t = new Task();
                t.id = o.optString("id", "");
                if (t.id.length() == 0 || TASKS.containsKey(t.id)) {
                    continue;
                }
                t.src = o.optString("src", "jm");
                t.token = o.optString("token", "");
                t.tags = o.optString("tags", "");
                t.title = o.optString("title", "");
                t.author = o.optString("author", "");
                t.cover = o.optString("cover", "");
                t.dir = o.optString("dir", "");
                t.done = o.optInt("done", 0);
                t.total = o.optInt("total", 0);
                t.failed = o.optInt("failed", 0);
                t.chapters = o.optInt("chapters", 0);
                t.chapter = o.optInt("chapter", 0);
                String st = o.optString("state", "wait");
                t.state = "done".equals(st) ? ST_DONE
                        : "fail".equals(st) ? ST_FAIL
                        : "pause".equals(st) ? ST_PAUSE : ST_WAIT;
                if (t.state == ST_PAUSE) {
                    t.paused = true;   // 用户主动暂停的，重开时不自动继续
                }
                if (t.state == ST_FAIL || t.state == ST_PAUSE) {
                    t.err = o.optString("err", "");
                }
                t.updated = o.optLong("updated", 0);
                TASKS.put(t.id, t);
            }
            Dbg.log("dl queue restored " + TASKS.size());
        } catch (Exception e) {
            Dbg.ex("loadQueue", e);
        }
    }

    private void saveQueue() {
        saveQueue(false);
    }

    private void saveQueueForce() {
        saveQueue(true);
    }

    private void saveQueue(boolean force) {
        if (!force && System.currentTimeMillis() - lastSaveAt < 400) {
            return;
        }
        lastSaveAt = System.currentTimeMillis();
        synchronized (DlService.class) {
            try {
                File dir = new File("/sdcard/天鹅绒房间");
                if (!dir.isDirectory()) {
                    dir.mkdirs();
                }
                JSONArray a = new JSONArray();
                for (Task t : TASKS.values()) {
                    JSONObject o = new JSONObject();
                    o.put("id", t.id);
                    o.put("src", t.src == null ? "jm" : t.src);
                    o.put("token", t.token == null ? "" : t.token);
                    o.put("tags", t.tags == null ? "" : t.tags);
                    o.put("title", t.title);
                    o.put("author", t.author);
                    o.put("cover", t.cover);
                    o.put("dir", t.dir == null ? "" : t.dir);
                    o.put("done", t.done);
                    o.put("total", t.total);
                    o.put("failed", t.failed);
                    o.put("chapters", t.chapters);
                    o.put("chapter", t.chapter);
                    o.put("err", t.err == null ? "" : t.err);
                    o.put("updated", t.updated);
                    o.put("state", t.state == ST_DONE ? "done"
                            : t.state == ST_FAIL ? "fail"
                            : t.state == ST_PAUSE ? "pause"
                            : t.state == ST_RUN ? "run" : "wait");
                    a.put(o);
                }
                FileOutputStream fo = new FileOutputStream(new File(STATE_FILE));
                fo.write(a.toString().getBytes("UTF-8"));
                fo.close();
            } catch (Exception e) {
                Dbg.ex("saveQueue", e);
            }
        }
    }

    private static byte[] readAll(File f) throws Exception {
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int r;
        while ((r = in.read(buf)) > 0) {
            bo.write(buf, 0, r);
        }
        in.close();
        return bo.toByteArray();
    }
}
