# 架构与开发说明

> 给接手的人（或 AI）看的：构建、结构、约束和待办。不含任何个人数据。

## 0. 一句话

Java 原生 Android 应用（**无 Gradle、无 AndroidX**），包名 `com.yg.shelf`，当前 **3.1 / versionCode 310**。
功能：本地漫画书架 + JM/E-Hentai 在线看图与下载 + 收藏镜像 + 整理工具。

## 1. 怎么跑起来

```bash
# 需要的工具：javac 17/21、aapt2、zipalign、apksigner、d8（build-tools 34）
# android.jar：export AJ=<android-sdk>/platforms/android-34/android.jar
# build-tools：export BT=<android-sdk>/build-tools/34.0.0
./build.sh            # 产物 Velvet.apk（Windows 用 build.ps1）
```

> **构建必读**：javac 17/21 会给内部类构造器写 `MethodParameters`，老版 d8 解析会 NPE。
> 脚本里的 `strip_mpp.py` 负责在 dex 前删掉该属性，别跳过。

- 签名库自备（仓库不带），`KS` / `KSPASS` 环境变量传入；不给就是未签名包。
- 改版本：`AndroidManifest.xml` 里 `versionCode` / `versionName`。
- 没有 Gradle 依赖，改完直接编译，坏处是**每次都要全量 javac**，所以改前先备份源码。

## 2. 代码结构（按职责）

| 文件 | 职责 |
|---|---|
| `MainActivity.java` | 书架、搜索(JM/EH)、设置面板、详情入口、预览、多选、历史页、手势 |
| `ReaderActivity.java` | 阅读器（横向 TouchImageView / 竖向 WebView）、保存图片 |
| `Store.java` | 所有数据：索引、标签、收藏、进度、顺序、元数据、合并、最近阅读 |
| `JmClient.java` | JM 镜像解析、搜索、专辑/章节/图片、收藏候选路径 |
| `JmWeb.java` | **套壳站点**：搜索抓取、收藏抓取、网页看图、任意 URL 查看 |
| `JmUnscramble.java` | JM 页图「切条打乱」还原算法 |
| `DlService.java` | 前台下载服务（队列/暂停/重试/断点/限速/仅 Wi-Fi/通知） |
| `DlPage.java` | 下载页 UI（状态机、批量、失败原因） |
| `JmDetailSheet.java` | JM/EH 详情整屏视图（按 `item.src` 分支） |
| `EhClient.java` | E-Hentai 搜索 / 画廊 / 图片页 |
| `JmDiag.java` | 预览诊断（状态码、字节、解码宽高、与本地对比） |
| `Ui.java` | 颜色（可切主题）、圆角、封面加载（多域名兜底 + 磁盘缓存）、色块占位 |
| `AspectImageView.java` | 按父宽自算高，避免图片被裁 |
| `Sites.java` | 自定义站点数据（`sites.json`，3.1） |
| `SitePage.java` | 站点管理页（增删改 / 设为默认） |
| `BrowserShell.java` | 自定义站点的内置浏览器壳（地址栏 / 前进后退 / 站内搜索） |
| `JmPaths.java` / `Book.java` / `Tr.java` / `EhFetcher.java` | 目录约定 / 数据模型 / 中文标签库 / EH 标签抓取 |

## 3. 硬约束（改之前必读）

1. **不要用脚本做「按行号删整段」**：历史上曾因 `find()` 返回 -1 把 3400 行的 `MainActivity` 截断。改文件用「唯一锚点 + assert 命中数 == 1」。
2. **适配器是二维分派**：`GridAdapter` 有 3 个渲染分支
   （JM 收藏卡 / 列表行 RowCard / 网格 Card），加 `listMode` 后还有 `favRow`。
   改任何显示细节，必须列「数据类别 × 显示模式」矩阵逐个确认。
3. **GridView 会传 -1 给适配器**：`getCount / getItem / getView` 三处都要边界守卫。
4. **前台服务**：`startForeground` 必须在 `onStartCommand` 最前面且 try/catch；服务要从 `onResume` 起，不要在 `onCreate` 起。
5. **JM 图片必须还原**：站点把页图横向切条后颠倒重排，`JmUnscramble.num(aid, page)` 的分割数用
   `md5(aid + 5 位页码)`，**文件名不带扩展名**。还原后写 `<文件>.fixed` 标记，**绝不能重复还原**。
6. **下载必须 `.part` + 长度/解码校验**再改名，否则截断图会变成“只有半张”。
7. **封面**：站点列表图常是 `media/albums/blank.gif` 占位，`src` 能 200 但没内容；要跳过 `blank/placeholder`、
   小于 40px 的图，再按 id 试 `/media/albums/<id>.jpg`、`<id>_3x4.jpg`，仍失败用 `Ui.colorForId()` 色块。
8. **浅色主题**：颜色都在 `Ui` 的静态字段里，新增颜色请走 `Ui`，不要再写死 `Color.parseColor("#...")`。
9. **数据目录** `/sdcard/天鹅绒房间/`：`library/order/pref/jm_meta` 是核心，改动字段要兼容旧 JSON（缺字段用默认值）。

## 4. 转屏约定

两个 Activity 都声明了 `configChanges="orientation|screenSize|keyboardHidden"`，
**转屏不会重建**：栅格宽高、卡片高度、侧栏宽度、阅读器缩放矩阵都要在
`onConfigurationChanged` 里自己重算（`applyMetrics()` / `relayoutAfterRotation()`）。
漏了就会出现「横屏后封面被截断、必须退出重进」的观感。

## 5. 已知未完成 / 可优化

- EH 登录（受限画廊、EH 收藏夹同步）——`Store.ehCookie()` 已预留
- JM 收藏夹**多文件夹**（`/favorite/folder/<id>`）未区分
- 阅读器位图无硬上限（长章节反复翻有内存风险），可做 ±2 窗口 + 三级缓存
- 搜索查询在主线程（`store.query`），大库可挪后台 + 版本号丢弃
- `pref.json` 每次改动整份重写，可做 200ms 合并写
- 收藏页抓取依赖站点分页形式，`?page=N` 不适用时需按站点实际接口改

## 6. 验证清单（每次交付前）

- 全量 `javac` 通过
- 书架：有/无收藏卡 × 网格/列表 × 长按菜单/多选
- 搜索：JM 关键词（套壳）、数字 ID、EH；点作者/分类二次搜索
- 下载：开始/暂停/继续/失败重试/断点续传/通知栏/限速/仅 Wi-Fi
- 看图：JM 看图（网页）+ 原生预览 + 诊断
- 收藏：同步 → 站点删一条 → 再同步 → 本地仍在且带「站点已删」标记
- 整理：全库整理、修复被切的图、合并相同漫画
- 手势：左滑设置、右滑分组（分组内可上下滑）、返回键
- 日志：`/sdcard/天鹅绒房间/debug.log` 无 `EX` 崩溃行
