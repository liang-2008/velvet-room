# 天鹅绒房间 · Velvet Room

一个自用的 Android 漫画书架：**本地漫画整理 + JM / E-Hentai 在线浏览与下载 + 自定义站点浏览器**。

纯 Java 手写 UI，**没有 Gradle、没有 AndroidX、没有第三方依赖**，用 `aapt2 + d8 + apksigner` 直接打包，APK 只有 1 MB 出头。

<p align="center">
  <img src="docs/images/shelf.png" width="30%" alt="书架">
  <img src="docs/images/sites.png" width="42%" alt="自定义站点">
</p>

> 截图是按代码里的真实色值和 dp 尺寸生成的**示意图**，不是真机截图。

---

## ⚠️ 说明与免责

- 本项目**不包含任何漫画内容**，只是一个客户端 / 本地文件整理工具。
- 内置的站点地址、标签翻译表仅作技术演示；站点域名、内容与版权归各自所有者。
- 在线阅读 / 下载请自行确认当地法律与站点条款，**使用者自行承担全部责任**。
- 面向成年人，请勿用于传播、售卖任何受版权保护的内容。
- 这是个人练手项目，不是产品，接口和数据结构随时可能变。

---

## 功能

**书架**

- 扫描本地目录（一行一个路径），自动按文件夹归类，支持 PDF
- 网格 / 列表两种排版，按名称（中文拼音排序）、作者、页数、时间排序
- 分类轴：全部 / 最近 / 收藏 / 作者 / 标签 / 原作 / 语言 / 上传者 / 来源 / 月份 / 页数
- 标签、备注、收藏、置顶、拖动排序、同名合并、批量删除 / 批量加标签
- 阅读进度记录、「最近阅读」轴、历史页、封面磁盘缓存

**JM（18comic 镜像）**

- 关键词 / 数字 ID 搜索（走站点自己的搜索页，结果全、带封面）
- 作品详情、章节、原生预览、JM 看图（站点看图页）、收藏夹镜像同步
- 前台服务下载：队列 / 暂停 / 继续 / 断点 / 限速 / 仅 Wi-Fi / 通知栏控制
- 页图「切条打乱」自动还原（`md5(aid + 5 位页码)` 算分割数）

**E-Hentai**

- 搜索、画廊详情、逐页下载、已下载直接进阅读器

**自定义站点（3.1 新增）**

- 任意漫画站：填名称 + 首页 + 可选搜索地址（`%s` 代表关键词）
- 内置浏览器壳：地址栏（可直接输网址或关键词）、前进后退、刷新、复制链接、系统浏览器打开
- 每个站点记住上次浏览位置，保留各自的 Cookie
- 数据存 `/sdcard/天鹅绒房间/sites.json`，可直接编辑备份

**阅读器**

- 横向翻页（自绘缩放 / 平移 / 双击放大）与竖向连续滚动两种模式
- 进度条带小预览、页码胶囊跳页、页面顺序编辑、保存本页图片（相册 / Download）
- 控件自动隐藏，点击分区翻页

---

## 构建

### 前置

| 需要 | 版本 |
|---|---|
| JDK | 17 或 21 |
| Android SDK | build-tools **34.0.0**、platform **android-34** |
| Python | 3.x（构建脚本里用来清理 class 属性） |
| 签名库 | 自备 `.jks`（仓库不带，见下） |

不需要 Gradle，也不需要联网拉依赖。

### Linux / macOS

```bash
export AJ=/path/to/android-sdk/platforms/android-34/android.jar
export BT=/path/to/android-sdk/build-tools/34.0.0
export KS=~/my-release.jks          # 可选
export KSPASS=******                # 可选
./build.sh                          # 产物 Velvet.apk
```

### Windows

```powershell
# 默认找 F:\Android\Sdk，可用 -Sdk 改
powershell -ExecutionPolicy Bypass -File .\build.ps1
powershell -ExecutionPolicy Bypass -File .\build.ps1 -Ks D:\key.jks -KsPass ******
```

没有 keystore 或没给口令时，脚本会产出**未签名** APK（能装的前提是先卸载、且系统允许）。
仓库里的 uild.ps1 是纯 ASCII 的：Windows PowerShell 5.1 会用 OEM 代码页解码没有 BOM 的脚本，
中文注释在某些代码页下会破坏语法——不写中文最省事。

不想本地装 SDK 的话，推上去之后可以看 **Actions**：.github/workflows/build.yml 会用 runner 自带的
Android SDK 编一份未签名 APK 挂到 artifact 里。

> **覆盖安装**必须用同一个签名库，否则只能卸载重装（数据在 `/sdcard/天鹅绒房间/`，不会丢）。

### 构建时的坑（别踩）

1. **`javac 17/21` 与老 d8**：javac 会给内部类构造器写 `MethodParameters` 属性，build-tools 34 自带的 d8（8.2.2）解析它直接 NPE，报错指向 `Xxx$1.class`，看起来像源码问题。脚本里 `strip_mpp.py` 会在 dex 之前删掉该属性，**别跳过**。
2. **资源是预编译的**：仓库里没有 `res/`，只有 `compiled.zip`（`aapt2 compile` 的产物）。要改图标/颜色资源，得自己把 `res/` 建起来重新 compile。
3. UI 全在代码里（`MainActivity.buildUi()` 等），没有布局 XML。

---

## 目录结构

```
.
├── AndroidManifest.xml      # 包名 com.yg.shelf，minSdk 24 / target 34
├── compiled.zip             # 预编译资源（图标等）
├── assets/tags_zh.json      # 标签中文对照表（约 4.5 万条）
├── src/com/yg/shelf/        # 全部 Java 源码
│   ├── MainActivity.java    # 书架 / 搜索 / 分组 / 设置 / 多选 / 手势
│   ├── ReaderActivity.java  # 阅读器（横向 TouchImageView / 竖向 WebView）
│   ├── Store.java           # 索引、标签、收藏、进度、排序、元数据
│   ├── JmClient.java        # JM 镜像解析、搜索、专辑 / 章节 / 图片
│   ├── JmWeb.java           # 套壳 WebView：搜索、收藏抓取、看图、任意 URL
│   ├── JmUnscramble.java    # JM 页图切条还原
│   ├── DlService.java       # 前台下载服务（队列 / 断点 / 限速 / 通知）
│   ├── DlPage.java          # 下载页
│   ├── JmDetailSheet.java   # JM / EH 详情页
│   ├── EhClient.java        # E-Hentai 接口
│   ├── Sites.java           # 自定义站点数据（3.1）
│   ├── SitePage.java        # 站点管理页（3.1）
│   ├── BrowserShell.java    # 内置浏览器壳（3.1）
│   ├── Ui.java              # 主题色 / 圆角卡片 / 自绘矢量图标 / 封面加载
│   └── ...
├── gen/com/ortiz/touch/     # 手写的 R.java（配合 compiled.zip）
├── build.sh / build.ps1     # 一键构建
├── strip_mpp.py             # 删 MethodParameters（见上）
└── docs/                    # 使用说明 / 架构说明 / 变更记录 / 示意图
```

---

## 数据目录

所有状态都在外部存储，卸载不删：

```
/sdcard/天鹅绒房间/
├── library.json     书架索引
├── order.json       排序 / 页序
├── pref.json        设置 / 收藏 / 标签 / 进度 / 阅读历史
├── jm_meta.json     下载作品记下的作者与分类
├── sites.json       自定义站点（3.1）
├── dl_queue.json    下载队列（进程被杀也能续）
├── covers/          网络封面磁盘缓存（可删）
├── jm/<id>-<标题>/   JM 下载
├── eh/<gid>-<标题>/  EH 下载
└── debug.log        运行日志（排障先看这个）
```

备份只需要 `library.json / order.json / pref.json / jm_meta.json / sites.json`。

---

## 使用要点

1. **首次启动**要给「所有文件访问权限」，否则扫不到本地漫画。
2. **喂内容**：设置 → 扫描目录（一行一个路径）；或把旧手机 `/sdcard/天鹅绒房间/` 整个拷过来。
3. **JM 登录**：设置 → JM/EH → 登录，在窗口里登录后**顺手点开一次「我的收藏」**，App 会记住收藏页路径。
4. **同步收藏**：站点上删掉的收藏，本地**不删**，只标记「站点已删（本地保留）」。
5. **自定义站点**：顶栏「⋯」或长按来源标签 → 新增站点，填首页地址即可；搜索地址用 `%s` 占位。
6. 细节见 [`docs/USAGE.md`](docs/USAGE.md)。

---

## 已知限制 / TODO

- 书架搜索在主线程（`Store.query`），超大库会顿一下 → 可挪后台 + 版本号丢弃结果
- 阅读器位图没有硬上限，超长章节反复翻有 OOM 风险 → 可做 ±2 窗口 + 三级缓存
- `pref.json` 每次改动整份重写 → 可做 200 ms 合并写
- JM 收藏夹多文件夹（`/favorite/folder/<id>`）未区分
- EH 登录 / 私密画廊未实现
- 自定义站点只做「壳浏览器」，不解析站点列表（不同站 HTML 结构差异太大，要做得按站写规则）
- 没有自动化测试，纯手工回归（清单见 `docs/ARCHITECTURE.md`）

---

## 第三方

- [`TouchImageView`](https://github.com/MikeOrtiz/TouchImageView) —— 横向阅读的手势与缩放（按原项目许可使用）
- 标签中文对照表 `assets/tags_zh.json` 自行整理，仅供参考

## License

[MIT](LICENSE)。第三方组件遵循各自许可。
