package com.yg.shelf;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;

/** 给 WebView 提供页面图片（只读） */
public class PageProvider extends ContentProvider {

    public static final String AUTHORITY = "com.yg.shelf.page";

    public static Uri uriFor(int book, int page) {
        return Uri.parse("content://" + AUTHORITY + "/" + book + "/" + page);
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    private File resolve(Uri uri) {
        java.util.List<String> seg = uri.getPathSegments();
        if (seg.size() < 2) {
            return null;
        }
        try {
            int b = Integer.parseInt(seg.get(0));
            int p = Integer.parseInt(seg.get(1));
            Store store = Store.get(getContext());
            Book book = store.books.get(b);
            if (book != null && "pdf".equals(book.kind)) {
                return pdfPage(store, book, p);   // PDF：现渲染成 JPG 再给 WebView
            }
            return store.imageFile(b, p);
        } catch (Exception e) {
            return null;
        }
    }

    /** 把 PDF 第 p 页渲染成缓存 JPG（长边约 1400px） */
    private File pdfPage(Store store, Book book, int p) {
        if (p < 1) {
            return null;
        }
        String key = book.dir;
        File dir = new File(getContext().getCacheDir(), "pdfpages");
        if (!dir.isDirectory()) {
            dir.mkdirs();
        }
        File out = new File(dir, (key.hashCode() & 0x7fffffff) + "-" + key.length() + "-" + p + ".jpg");
        if (out.isFile() && out.length() > 0) {
            return out;
        }
        android.os.ParcelFileDescriptor pfd = null;
        android.graphics.pdf.PdfRenderer r = null;
        try {
            pfd = android.os.ParcelFileDescriptor.open(
                    new File(key), android.os.ParcelFileDescriptor.MODE_READ_ONLY);
            r = new android.graphics.pdf.PdfRenderer(pfd);
            if (p > r.getPageCount()) {
                return null;
            }
            android.graphics.pdf.PdfRenderer.Page page = r.openPage(p - 1);
            int pw = Math.max(1, page.getWidth());
            int ph = Math.max(1, page.getHeight());
            int w = 1400;
            int h = Math.max(1, Math.min(4000, Math.round((float) ph / pw * w)));
            android.graphics.Bitmap bm = android.graphics.Bitmap.createBitmap(w, h,
                    android.graphics.Bitmap.Config.ARGB_8888);
            bm.eraseColor(android.graphics.Color.WHITE);
            page.render(bm, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            page.close();
            File tmp = new File(out.getPath() + ".tmp");
            java.io.FileOutputStream fos = new java.io.FileOutputStream(tmp);
            bm.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, fos);
            fos.close();
            bm.recycle();
            return (tmp.renameTo(out) || out.isFile()) ? out : null;
        } catch (Throwable t) {
            return null;
        } finally {
            try {
                if (r != null) {
                    r.close();
                }
            } catch (Exception ignored) {
            }
            try {
                if (pfd != null) {
                    pfd.close();
                }
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File f = resolve(uri);
        if (f == null || !f.isFile()) {
            throw new FileNotFoundException(String.valueOf(uri));
        }
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        String p = uri.getLastPathSegment();
        return "image/*";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
