package com.yg.shelf;

import java.util.ArrayList;
import java.util.List;

/** 一套漫画 */
public class Book {
    public int i;
    public String id = "";
    public String src = "";
    public String dir = "";
    public String author = "";
    public String title = "";
    public int pages = 0;
    public long mtime = 0L;
    public List<String> tags = new ArrayList<String>();
    /** 从 EhViewer 目录名解析出的原作与语言 */
    public String parody = "";
    public String lang = "";
    /** EhViewer 里记录的 uploader（有 eh.db 时才有） */
    public String uploader = "";
    /** 站点标签（artist:x / parody:y …），支持一本书进多个分组 */
    public List<String> autoTags = new ArrayList<String>();
    /** image = 图片文件夹；pdf = 单个 PDF 文件 */
    public String kind = "image";
    /** 搜索用的缓存，改动标签/备注后置空重建 */
    public String searchHay;
    public String searchFlat;
}
