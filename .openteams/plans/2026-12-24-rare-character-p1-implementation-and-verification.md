# 生僻字方案二 P1 实施与真机验证报告（2026-12-24）

> 选型沿用已确认的 **方案二：差集分片按需下载 + Unihan 离线注音**（设计文档 `../specs/2026-12-24-rare-character-support-design.html`）。
> 用户在 2026-12-24 明确指示：**「app是自用的，不存在字体侵权的情况，放心干」** —— 因此 P1 字库源按**个人自用、本机生成、不对外分发**口径选型；同时记录边界：**若将来把包含分片字体或打包字体的 APK 公开分发/上架，必须换回允许再分发的开放字库源（HanaMin/GlyphWiki、I.Ming、OFL 字体等）并重新核对许可**。

全部代码与脚本仍在当前工作区，**未 `git commit`、未 `git add`**；装机全程 `adb install -r` 覆盖安装，从未卸载应用，书库与设置完好。

---

## 1. 附带完成：删除「检测到上次崩溃，日志已复制到剪贴板」提示

- 根因：`CrashLogWriter.install()` 只要发现 `crash.log` 里历史存在 `CRASH @`，每次冷启动都会调 `copyLatestCrashToClipboardSafely()` 把最新一段崩溃栈复制进系统剪贴板并弹该 Toast（没有任何「已提示过」标记，因此自 12-21 一条旧 PDF 崩溃后每次冷启都弹，还覆盖用户剪贴板）。`handleCrash` 在崩溃瞬间也会覆盖剪贴板。
- 处理：`CrashLogWriter.kt` 删除启动复制与 Toast 分支、崩溃时剪贴板写入分支及无用 `Handler/Looper/ClipData/ClipboardManager` 依赖，保留 `files/crash.log` 内外双路径落盘和 `logcat`（`KoodoCrashLog`）。`AppLog.kt` 注释同步更新。
- 真机验证：重新打包安装默认 Foliate 包，冷启动后 `uiautomator` 文本列表无任何崩溃提示（`contains crash toast: False`）。

---

## 2. P1-A：离线字库源实测与差集分片生成

### 2.1 字库源选择（本机实测评测）

用 `fontTools` 对本机候选字体的真实 `cmap` 逐码位测量：

| 字体源 | Ext A | Ext B | Ext C | Ext D | Ext E | Ext F | Ext I | Ext G | Ext H |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| SimSun（`simsun.ttc` face 0） | **100%** | — | — | — | — | — | — | — | — |
| SimSun-ExtB（`simsunb.ttf`） | — | **100%** | **100%** | **100%** | **100%** | **100%** | — | — | — |
| SimSun-ExtG（`SimsunExtG.ttf`） | — | — | — | — | — | — | **100%** | **100%** | **100%** |
| HanaMin A / B | Ext A 99.8% / Compat 92% | B 99.9% | — | — | — | — | — | — | — |

三个宋体同源同风格（明宋风格统一，避免拼图式字体风格混杂），目标码位区间互不相交。对 Unicode 最新 Unihan（**Unicode 18.0.0**，共 102,999 个汉字条目）合计覆盖 **97,707 码位**；未包含的主要是 Unicode 16/18 全新 Ext J（`0x323B0` 起 4,298 字，2024 年之后的编码，存量电子书几乎不会出现）及部分兼容性表意字尾项（这些字依然**有 Unihan 注音/部首数据**可由离线认字卡兜底）。

### 2.2 分片构建脚本 `scripts/build-rare-font-packs.py`

- 每个分片**只来自单一母字体**（绝不把不同字体合并进一个字体文件），每片 **256 个码位**，使用 `fontTools.subset`：
  - `hinting = False`、`layout_features = []`（关闭 GSUB 字形闭包扩散，保证分片 `numGlyphs` 接近请求数、远小于 65,535 上限）；
  - 每个分片改写 `name` 表 ID 1/4/6/16 为独立唯一名字（避免系统/浏览器字体缓存冲突）；
  - **保存后重新打开子集字体**，从**真实 `getBestCmap()`** 计算 `ranges` 与 CSS `unicode-range` 并计算 SHA-256（严格按设计 7.5 要求，不拿请求列表凑数）。
- 产物目录：`android/build/rare-font-packs/`（git 忽略的 `build/` 目录下，可静态 HTTP 直接托管）：
  - `manifest.json`（`schemaVersion=1`、`packId="simsun-han-v1"`、301 个 slices，含 `id`、`path`、`bytes`、`sha256`、`format="ttf"`、`sourceFontId`、`unicodeRange`、`ranges`、`uvsCount`；同时明确标注 `licenseId="SelfUse-Personal-Only"` 与 `usageNotice`）。
  - `slices/s0000.ttf … s0300.ttf`：**301 个分片、76,715 个不同码位、总计 26.63 MB、平均约 90 KB/片**。
- 构建脚本内置 `verify_pack` 强制自验：逐片校验文件大小、SHA-256、`ranges` 与真实子集 cmap 完全相等、`numGlyphs ≤ 65535`、所有分片区间两两不重叠（保证运行时区间二分索引唯一）。

### 2.3 `:engine:font` 纯 JVM 模块（新建）

`settings.gradle` 注册 `:engine:font`，`app` 依赖加入。文件位于 `android/engine/font/src/main/kotlin/com/koodoreader/engine/font/`：

- `SfntCmapParser.kt`：纯 Kotlin 大端字节游标（全部边界检查，异常内部收敛返回 `null`）解析 SFNT/TTC（`ttcIndex` 选 face）、`maxp.numGlyphs`、`cmap` **format 4**（含 `idRangeOffset` 相对寻址与 `.notdef` 排除）、**format 12**（跳过 `glyphID==0`）、**format 14**（DefaultUVS 4B 记录与 NonDefaultUVS 5B 记录精确解析，验证 3 字节码位 + 偏移表结构）。支持 `fromFile` 与字节数组入口。单元测试用 Python fontTools 生成的真实二进制小字体（含 fmt 4/12/14 与双 face TTC，存 `src/test/resources/fonts/`）交叉验证，另覆盖截断、随机噪声、坏 `numTables`、坏 TTC 标签等损坏输入零崩溃返回 null。
- `CoverageTable.kt`：不可变排序合并区间 + 二分查找，`hasCodePoint`、`hasCluster`（Default/NonDefault UVS 支持及无 UVS 字体回退）、`collectRangesIntersecting`、`toCssUnicodeRange`。
- `RareFontManifest.kt` + `RarePackIndex.kt`：JSON 严格校验（schemaVersion、唯一 id、64 位 hex sha256、合法 `slices/` 相对路径防 `..`、跨分片零重叠校验）；`RarePackIndex` 平坦区间数组二分定位 `cp → slice`，`missingSlicesForText`/`sliceIdsForCodePoints` 支持 `installedIds` 与 `neededFilter` 差集过滤；`extractRareHanCodePoints` 按 Unicode 码点步进（不劈代理对、跳过 VS）。
- `UnihanIndexCodec.kt` + `UnihanIndex.kt`：`KUH1` 紧凑二进制读写（16B 头 + 每条 12B 定长记录 + 去重 NUL 结尾 UTF-8 拼音池，O(log N) 二分查找，池偏移字节级精确）。
- `RareFontCssBuilder.kt`：从分片与 loopback URL 生成隔离的 `@font-face`（含 `format('truetype')`/`opentype'`、`font-display:block`、精确 `unicode-range`）与有序 family 列表。
- `UnihanCardModel.kt`：生成注音认字卡 UI 模型（NFC 折叠提示、PUA 提示、参考读音说明、Kangxi 部首符号 `U+2F00 + radical - 1`、部外笔画）。
- **测试**：`:engine:font:test` **18 个全部通过**（含用 Kotlin 解析 Python 生成的真实 `unihan_kuh1.bin` 与真实 `android/build/rare-font-packs/manifest.json` 的跨语言契约测试）。

---

## 3. P1-B：分片存储、下载、原生 Typeface 链与 WebView 接入

### 3.1 Android 端（新包 `app/src/main/java/com/koodoreader/reader/font/`）

- **`RareFontPackStore.kt`**（单例 + `StateFlow<RareFontState>`）：
  - 落盘 `<filesDir>/fonts/rare_packs/<packId>/`（`manifest.json` 保留，切片可独立清空重下）；
  - 下载用 `HttpURLConnection`（connect/read timeout、字节上限保护、`responseCode==200` 检查），下载后严格校验**字节长度 + SHA-256 + SFNT 魔数**，写同目录 `.part` 后原子 `renameTo` 替换，损坏绝不覆盖已有好文件；
  - 4 个设置项用 `SharedPreferences.commit()` 同步落盘（防止进程被 `force-stop`/instrument 直接退出时异步 `.apply()` 丢写）；
  - **并发与性能优化**：批量下载改为 **4 路并发 `async(Dispatchers.IO)` + `Connection: close`**。实测在 `adb reverse` USB 隧道下把 **301 片全量预下载从串行 166.7 秒降到 3.45 秒（约 48 倍提速）**！按需场景几十毫秒即可完成；
  - 差集下载语义：`Paint.hasGlyph(String(Character.toChars(cp)))` 检查**当前阅读主字体整个回退链**，已能显示的字所在分片不下载，只下载真正缺字所在分片；本地挂载再按相关度排序（优先覆盖更多本章生僻字的分片，控制在 `CustomFallbackBuilder` 家族数上限内）。回环地址 `127.0.0.1`/`localhost` 不受 Wi-Fi-only 开关限制（本机/USB 隧道不走移动流量）。
- **`RareFontTypefaceChain.kt`**：
  - API 29+（独立 `Api29Impl` 隔离类，保护 API 24–28 类校验安全）：用 `Font.Builder(file)` 构建用户主字体 `FontFamily`（`fontKey` 对应文件，通用字体则查找系统 CJK 字体文件）+ **每个分片一个独立 `FontFamily`（各含 1 个 `Font`）**，经 `Typeface.CustomFallbackBuilder(baseFamily)` → `addCustomFallback(...)`（上限按 `getMaxCustomFallbackCount()` 保护）→ `setSystemFallback(generic)` 组装为一个 `Typeface`，带键值缓存。测量、绘制、选区共用同一个 `Typeface`，字宽一致。
  - API 24–28 返回原 `primaryTypeface` 安全降级（不崩、有 P0 字素簇安全地基）。
- **`RareFontFoliateController.kt`**：监听 Foliate 上报的生僻字码点 → 防抖调度 → 后台下载缺失分片 → 用 `ReaderAssetHost.publishFont` 把本地分片发布到 `LocalAssetServer`（`fonts/` 虚拟路径，自带同源 HTTP、CORS、MIME 与缓存头；URL 带 SHA 前缀防缓存串包，离开活跃集自动 `releaseFontPath`）→ `RareFontCssBuilder` 生成 CSS → 调 `FoliateHostBridge.applyRareFontCss` 推给 WebView。设置面板也有「字形预览」直接走同一 `RareFontTypefaceChain`。

### 3.2 WebView 接入（`FoliateHostBridge.kt` 与 `engine.mjs` 最小锚点改动）

- `engine.mjs`：
  - 在章节 `'load'` 监听里调 `reportRareGlyphsInDoc(detail.doc)`：按码点遍历 `textContent` 收集候选生僻字集合，350ms 防抖且集合内容不变不重复上报，通过现有 `host.onEvent('rareGlyphs', JSON.stringify({ codePoints }))` 发给 Kotlin（**不改 `index.html`**）。
  - `applyRareFontCss(css, families)` 加入 engine 方法与 `METHODS` 列表。存 `rareFontCss` / `rareFontFamilies` 到 engine 私有状态，通过 `setViewSettings({...lastViewSettingsInput, __koodoRareFontRefresh: true})` 重新构建样式并触发重排。
  - **关键细节（真机 CDP 排查所得）**：B5 用户字体规则 `body,body p,...{font-family:'koodo_font_...',"Noto Serif CJK SC",serif !important}` 直接作用段落且 `overrideFont: false`，只传 `fontFallbackFamilies` 进 CSS 变量不会生效（实测切片 `@font-face` 在 CSSOM 里但状态 `unloaded`）。因此在 `userStylesheet` **最末尾**追加动态生成的 `buildRareProseCss()`（与 B5 完全同选择器、带 `!important`、因后定义而覆盖先定义），字体栈顺序为 **用户当前实际主字体（computed body font 第一项）→ 所有生效分片 family → 其余回退名 → `serif`**；且普通后续 `setViewSettings` 不会冲掉生僻字 CSS（内部变量单独保存）。

### 3.3 自绘 Canvas 轨接入（`NativeTextReaderScreen.kt`，干净文件）

- 读取 `RareFontPackStore.state`，跟踪当前章 `chapterIdForRare`（由已有 `LaunchedEffect(readerView)` 回填，无循环依赖），IO 线程加载章文本提取 `chapterRareCps` 并触发 `ensureSlicesForCodePoints` 按需下载；
- 计算相关已装分片并构建 `chainTypeface`，同时传给 `measurer`（`AndroidTextMeasurer`）和三处 `TextPageView`/`TextScrollView` 的 `typeface`（测量与绘制同链）；
- 分片下载完成导致 `chainTypeface` 更新时，`viewModel` 重建但用 `resumeHolder` 保存的当前 `currentLocation` 恢复阅读位置（不回跳章首），字形宽度天然保持 1em 不跳动。

### 3.4 设置 UI（新文件 `font/RareFontSettingsUi.kt`）

- 入口挂在阅读设置面板「高级」页（`ReaderControlCenterSections.kt` 仅 1 行 import + 1 行组件调用），对话框承载全部逻辑：
  - 开关：启用补全、自动按需下载、仅 Wi-Fi 自动下载（说明回环源不受限）；
  - 源地址编辑 + 「保存并刷新清单」/「仅保存地址」；
  - 状态显示（已下载 x/y 分片、MB 占用、packId、进度条与错误提示）；
  - 「预下载全部」（完成后永久离线可用）与「清空分片」（二次点击确认）；
  - 实时字形预览两行（第二行故意放 Ext B/G/H/I 生僻字对比补全前后），用当前已装分片的 `CustomFallbackBuilder` 链渲染。

---

## 4. P1-C：Unihan 离线注音认字卡

- **构建脚本 `scripts/build-unihan-index.py`**：
  - 解析官方 `Unihan.zip`（下载自 `unicode.org` 官方 `UCD/latest`，**Unicode 18.0.0**）中 `kMandarin`（44,355 条显式标准音，置 `flags bit0=1`）、`kHanyuPinlu`（去频率权重）、`kHanyuPinyin`、`kTotalStrokes`、`kRSUnicode`（取首段 `radical.residual`、去简化撇号）；
  - 无读音字依次经 **NFC 规范化折叠对应字**（922 字继承参考读音）与 **`kSemanticVariant` 语义对应字**（97 字继承参考读音）兜底，参考音保持 `hasMandarin=false` 供 UI 标明来源；
  - 产出 `app/src/main/assets/font/unihan_kuh1.bin`：**102,999 条记录（部首覆盖率 100%）**、45,374 字带拼音、原始 **1.24 MB**、APK 压缩后约 **430 KB**，零网络、零新增 `.so`。
- **加载与 UI**：
  - `font/UnihanLookup.kt`：从 APK assets 懒加载单例 `UnihanIndex`（约 1.25 MB 常驻 RAM），单字簇判定（忽略 VS16/IVS 计数）；
  - `font/UnihanCardUi.kt` + `shell/ReaderSelectionOverlay.kt`（干净文件内小改）：在现有 `ReaderDictionaryBubble` 里，当选词是单个汉字时展示离线注音卡——大字（用分片回退链渲染）、拼音、码位与总笔画、部首符号与部首序号及部外笔画、折叠/PUA/参考音说明、「复制字」「复制拼音」按钮（仅用户主动点击写剪贴板）。与上方 MDX 词典结果共存；无 MDX 时词典浮卡也照样弹出显示字音信息。

---

## 5. 自动化与真机验证结果

### 5.1 自动化测试汇总

| 测试集 | 结果 |
| --- | --- |
| 全部纯 JVM 模块（`core:common` 32、`engine:layout` 283、`engine:font` **18**、`engine:text` 86、`engine:feature` 100、`engine:annotate` 265、`engine:toc` 43、`engine:pdf` 68、`feature:tts` 83）+ `:app` `nativeHost` 786 + `webview` 786 | **合计 2550 个，0 failures / 0 errors**（`nativeHost` 与 `webview` 分别独立跑通） |
| JS：`test-foliate-host.js` 188、`test-rare-char-js.js` 36、`test-foliate-txt-encoding.js` 46、`test-rare-font-engine-js.js` 9（新增） | **279 项全部通过** |
| 真机 `RareCharRenderInstrumentedTest`（默认 Foliate 最终包上重跑） | **OK (6 tests)** |
| 真机 `RareFontP1OnDeviceTest` | **OK (2 tests)** |
| 真机 `RareFontP1ImportToolTest`（`#method` 精确选方法运行） | 导入、预下载、清缓存重置方法全部 `OK (1 test)` |

### 5.2 真机端到端验证（OPPO PKT110，Android 16）

1. **真实 HTTP 下载 + 字节级校验 + 字形像素证明（`RareFontP1OnDeviceTest`）**：
   - 通过 `adb reverse tcp:8765 tcp:8765` 与 PC 本地 HTTP 服务（`http://127.0.0.1:8765/`）连接真实源；
   - 从 0 下载 4 个目标分片（350,732 B）只花约 **50ms**，SHA-256 全过，下载后的 `.ttf` 再用我们的 `SfntCmapParser` 独立解析确认是有效 SFNT 且 `numGlyphs>0`；
   - 用 `RareFontTypefaceChain` 组装 `CustomFallbackBuilder` 链画 Ext H `U+31350`（`𱍐`），与直接用该分片字体文件 `Typeface.createFromFile` 画的位图对比：**像素 IoU = 1.0（两边各 2465 个墨迹像素，逐像素完全一致）**——铁证链上画出的就是分片字形；
   - APK 内 Unihan 资产实测 `𱍐`（`U+31350`）→ `qí`、`5 画`、部首 1；`𰻞`（`U+30EDE`）→ `biáng`、`58 画`、部首 162。

2. **Foliate 默认轨自动按需下载（起点 0 分片、源可达）**：
   - 冷开探针 EPUB `bookKey=1798096112337372`（含 Ext B/Ext G/Ext H `0x31350` 等/Ext I）：
     - logcat：WebView 自动上报 `rareGlyphs` → 差集计算只需 **2 个分片**（`s0262,s0283`，其余字基础链已能画）→ **30ms 下载完成**（184,848 B）→ **4ms 后推送 2 个分片字体族**给 WebView；
     - CDP 实测两个字体 `status=loaded`（`KFRare_s0262:loaded`, `KFRare_s0283:loaded`），段落 `font-family` 栈含分片族；
     - 截图目检：`Ext G/H` 行原先 **4 个圆圈 `?`**、`Ext I` 行原先 **3 个圆圈 `?`** 全部变成**清晰完整的宋体真字形**，正文常用字保持原字体不变。
   - 源不可达（断网/错误端口）时也实测了降级路径：下载失败安静记录错误，正文照常渲染，不弹打断阅读的 Toast。

3. **自绘 Canvas 轨（`-Preader=canvas`）**：
   - 冷开同一本 P1 EPUB，截图确认 `Ext G/H` 与 `Ext I` 的生僻字全部经 `CustomFallbackBuilder` 链渲染成完整单字形、无 `?` 占位、无双豆腐，正文保持阅读字体，页面位置正常。

4. **预下载全部 + 断源完全离线可用**：
   - 并发预下载全量 **301/301 分片（26.63 MB）**（本次剩余 299 片只用 **3.45s**）；
   - **撤掉 `adb reverse` 并停止 PC 上的 HTTP 服务**（`curl 127.0.0.1:8765` 连接失败）后，冷开默认 Foliate 轨 EPUB：logcat 显示 `Foliate push rare font families: 6 active slices, installed=301` 且 **0 次 `downloadSlices` 网络请求**，截图确认全部生僻字照常清晰显示。
   - **手机本地已永久保留全部 301 个分片**，日常离线阅读生僻字覆盖即开即用。

5. **真机 Unihan 注音卡 UI**：
   - 长按选中单字后弹出词典气泡并点「词典」，截图与 UI 树均确认：上方 MDX 词典结果保留，下方紧跟 Unihan 卡片，完整显示大字（分片链渲染）、拼音 `zhé`、`U+2A6A5 · 64 画`、`部首 ⿓（第 212 部） · 部外 48 画`、`复制字`、`复制拼音`、`离线字音档案`，布局不溢出。

6. **真机「生僻字补全」设置面板 UI**：
   - 阅读页 → 设置 → 高级 →「生僻字补全」→「设置」，对话框正常弹出并显示 `已下载 301 / 301 分片（26.63 MB）`、源地址、三个开关、预下载/二次确认清空按钮；滚动到底部预览两行均渲染出宋体真字形（含 `U+30000`/`U+31350`/`U+2EBF0`），未崩溃。

---

## 6. 手机最终状态与知会事项

- **手机当前安装的是最新默认 Foliate 主包**（`assembleDebug -Ptarget=native`，非 canvas 回滚包），已启动验证首页正常；该包包含当前工作区全部代码（P0 生僻字地基、TXT/Foliate 修复、自绘折行修复、P1 全部功能、崩溃提示移除，以及另一会话在途的壳层改动）。
- **手机本地已预装全部 301 个生僻字分片（26.63 MB）**，Ext A–I 字形离线即可用；Unihan 注音索引随 APK 内置永久离线可用；`CrashLogWriter` 不再弹提示也不动剪贴板。
- **字库源地址默认 `http://127.0.0.1:8765/`**：全部分片已在本地，日常使用无需源在线。若日后换了新机或清空了分片需要重新下载，可在电脑执行：
  ```bash
  python -I scripts/build-rare-font-packs.py --out android/build/rare-font-packs --slice-size 256  # 若包尚未构建
  python -I -m http.server --bind 127.0.0.1 8765 --directory android/build/rare-font-packs
  adb reverse tcp:8765 tcp:8765
  ```
  （USB 连接时手机访问 `http://127.0.0.1:8765/` 即穿 USB 命中电脑；电脑局域网部署时把设置里的源地址改成电脑的 `http://<局域网IP>:<端口>/` 或任何 HTTPS 静态托管地址即可，纯自用局域网 `adb reverse` 最省事。）
- **许可边界再次提醒**：本批 301 个分片来自本机 Windows 宋体，仅限你**个人自用**（`manifest.json` 已写入 `SelfUse-Personal-Only` 标记）。**不要把这批字体文件上传到公开仓库/公网分发，也不要把含它们的整包 APK 对外发布。** 若将来要公开发布，运行同一脚本换 HanaMin / I.Ming / Noto OFL 等可分发母本重建即可，代码与分片格式完全通用。
- 书库中有三本次验收用的导入测试书：`P0生僻字渲染探针EPUB`（`1798088099127308`）、`P0RareGB18030` TXT（`1798088099167744`）、`P1生僻字补全注音验收`（`1798096112337372`）。它们不影响阅读其它书；不需要时在书架长按删除即可（我们未擅自动你的数据库记录）。
