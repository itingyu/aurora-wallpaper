# 极光壁纸 · 锁屏行情壁纸（Aurora Wallpaper）

Android 动态壁纸：壁纸上直接看行情与要闻，App 内预览与桌面壁纸用同一套渲染（`AuroraRenderer`），所见即所得。纯 Java、无 Gradle，`sh android/build.sh` 直出签名 APK。

**两种模式**（版心同一块矩形 `0.260h → 0.678h`）：

| 模式 | 内容 |
| --- | --- |
| 行情 | 页 1「大盘」：上证分时/K线 + 统计 + 指数六格 + 行业/概念 + 涨跌情绪 + 自选条；页 2「个股」：最多 4 张自选卡（五档 + 迷你图 + 指标 + 个股新闻） |
| 资讯 | 华尔街见闻要闻：「重要」区（score=3）+「要闻」区（score=2），各自翻页 |

交易时段（09:20–11:40 / 12:50–15:10）自动切行情，其余自动切资讯。

## 版本

- **0.0.1** — 首个公开版本：行情（大盘 / 个股 两页）与资讯（要闻）两种模式，壁纸与 App 预览共用同一套渲染。

## 构建

需要 JDK 17 + Android SDK build-tools 35 + platform android-34。脚本以自身目录为工程根，可在任意目录执行；版本号只从 `AndroidManifest.xml` 读。

```sh
sh android/build.sh      # 出包 → android/build/AuroraWallpaper.apk
sh android/check.sh      # 纯函数断言（62 + 73 条，不需要设备 / SDK）

# 可覆盖：ANDROID_SDK=... BUILD_TOOLS=... ANDROID_PLATFORM=... JAVA_HOME=... AURORA_KEY_PASS=...
```

## 目录

```
android/
  AndroidManifest.xml            # 版本号唯一来源（versionCode / versionName）
  build.sh / check.sh            # aapt2 → javac → d8 → zip → zipalign → apksigner / 断言
  keystore.jks · keystore.pass   # 签名（不入库，见 .gitignore）
  libs/                          # readability4j / jsoup / kotlin-stdlib / slf4j-api
  test/com/miya/aurora/          # MarketMathCheck（62）+ LayoutCheck（73）
  res/                           # 图标 / 背景图 / 字符串
  java/com/miya/aurora/
    —— 外壳与入口 ——
    AuroraWallpaperService.java  # 壁纸引擎：行情 / 新闻 / 绘制线程 + 触摸 + 传感器 + 偏好监听
    MainActivity.java            # 主界面：预览 + 按钮（自选 / 模式 / 背景 / 图表 / 新闻）
    PreviewView.java             # 预览画布（与壁纸共用渲染器与同一把锁）
    AuroraRenderer.java          # 渲染门面：背景 / 场景变换 / 页面 / 翻页条 / 按钮 / 命中
    —— 版面骨架 ——
    Page.java                    # 页面接口（draw / 触摸）
    MarketHomePage.java          # 行情 · 大盘页
    WatchListPage.java           # 行情 · 个股页
    HiddenPage.java              # 资讯页
    Layouts.java / Box.java      # 尺寸常量与矩形工具（全部分数表示）
    Block.java / BlockColumn.java / DynHeight.java   # 块基类 / 动态块列
    BlockHeadline / BlockStats / BlockChart / BlockIndices /
    BlockBoards / BlockBreadth / BlockWatchStrip / BlockWatchCards / BlockMarketBar
    WatchCard.java               # 个股卡片（五档 / 迷你图 / 指标行 / 新闻行）
    ChartKind.java / ChartPainter.java / MiniCharts.java / Kline.java
    Txt.java / AuroraPalette.java / Pager.java
    —— 资讯 ——
    AuroraNews.java              # 要闻排版 / 翻页时钟 / 命中 / 个股新闻行
    NewsApi.java                 # 要闻（华尔街见闻 score 2/3）/ 个股新闻（东财搜索）
    NewsDialogActivity.java / ArticleReader.java / Md.java   # 弹框 / 抽正文 / Markdown
    —— 数据 ——
    MarketSync.java              # 分腿抓取（指数 / 主图 / K线 / 自选 / 板块情绪 / 新闻）
    StockApi.java                # 报价·分时·K线·板块·情绪·自选·MA·缓存
    StockHttp.java               # 反爬节奏 + 单飞 + 解码解析
    StockCalendar.java           # 交易时段 / 节假日 / 自动模式窗口
    TtlCache.java                # 一把锁的 TTL 缓存
    AuroraSnapshot.java / SnapStore.java   # 帧快照（冷启动先回放上次画面）
    MarketMath.java              # 纯函数（槽位 / 归一 / 日期键 / 模糊匹配）
    BoardStore.java              # 行业 / 概念全量榜共享内存
    —— 弹框与自选 ——
    StockMiniActivity.java       # 个股弹框：放大迷你图 + 20 项指标
    BoardRankActivity.java / BoardRankView.java   # 行业 / 概念全量排行
    StockActivity.java / QuickAddActivity.java / StockSearch.java
    StockBg.java                 # 背景（内置场景 + 相册）
    AuroraApp.java / Diag.java / QuoteFmt.java / AuroraPalette 等工具
```

## 数据来源

| 数据 | 来源 | 缓存 / 刷新 |
| --- | --- | --- |
| 指数 / 自选报价（含五档、内外盘、量比换手） | 腾讯 `qt.gtimg.cn`（简版 `s_` 给自选条） | 交易时段 15 s 一轮；休市复用盘后缓存 |
| 分时 | 腾讯 ifzq（新浪兜底） | 60 s |
| 日K / 周K | 新浪 K 线（`scale=240` / `1200`） | 4 h / 8 h（末根用实时报价现补） |
| 五日线 | 新浪 5 分钟 K 线 | 60 s（自选迷你图 3–60 min 分档） |
| 涨跌家数 | 东财 `ulist.np`（f104/f105/f106，沪深京合计） | 与慢轮同拍（5 分钟内不重抓）；拿不到时情绪块显示「涨跌家数暂缺」 |
| 行业 / 概念 | 新浪 `newSinaHy` / `newFLJK`（全量 49 / 172 条） | 同上；`BoardStore` 供墙内前 6 + 弹框全量 |
| MA5/20/60、RSI6/12/24 | 本地日K计算 | 每天一次，按日缓存（休市沿用上一交易日） |
| 要闻 | 华尔街见闻（`score=2/3`） | score3 每天一次（常驻 32 条）；score2 15 min 增量 |
| 个股新闻 | 东财搜索 | 20 min，只在个股页拉 |

## 交互

- 版心下方一行五颗等大胶囊：`行/讯`（切模式）、`图`（换背景）｜`‹ 1 / 2 ›` 翻页｜`分·五·日·周`（主图与迷你图形态）、`选`（自选）；样式照搬翻页胶囊，另右上角刷新。
- 双击：行业 / 概念 → 全量排行；个股迷你图 → 个股弹框；要闻条目 / 个股新闻行 → 正文弹框。
- 缺数据自动补（20 s 最多一次、同处最多 4 次）；手动刷新 10 s 冷却，行情清行情缓存、资讯清新闻缓存。

## 说明

- 自选上限 4 只；App 预览与桌面壁纸共用 `MarketSync` 一条取数通道与同一份缓存，打开 App 不会另打一套接口。
- 同数据单飞（上一发未回不再发）；请求节奏、失败熔断与耗时写 `diag.log`。
- 请求头像浏览器：UA（桌面 Chrome）+ 按域 `Referer` + `Accept`（`StockHttp`）；东财接口另带 `ut`、`Origin`、`Sec-Fetch-*`（`StockApi.EM_HEADERS`）。
- **缓存一律带更新时间**：内存 `TtlCache` 条目、落盘缓存（`<key>_at`：`sectors6` / `concepts6` / `sectorsAll` / `conceptsAll`、`breadth`、`index_trend`、`stock_cache`；MA 按日）、快照里的 `at` / `brAt` / `secAt` / `conAt`。判断还能不能用统一走 `TtlCache.freshAt(at, ttl)`：交易时段看 `at + ttl > now`，闭市要求 `at ≥ 最近收盘`；`needsFetch()` 与慢轮的「缺」= 没有 或 不新鲜。
- 所有行情 / 情绪数据来自公开接口，仅供界面展示，非投资建议。
