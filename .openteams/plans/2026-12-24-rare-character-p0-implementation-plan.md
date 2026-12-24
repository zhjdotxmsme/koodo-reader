# 生僻字方案二 · P0（地基止血）实施任务拆解

- **日期**：2026-12-24
- **对应设计文档**：[2026-12-24-rare-character-support-design.html](../specs/2026-12-24-rare-character-support-design.html)（用户已选定方案二：统一分层回退 + 差集分片按需下载 + Unihan 离线注音）
- **本阶段目标（P0）**：让生僻字在进入字体回退之前不再被解码/实体/断行/绘制拆坏；自绘轨测量与绘制同源同字号且按完整字（字素簇）处理；WebView 自定义/内置字体真正能通过 HTTP 同源加载；选词、双击查词、书脊、RSVP、摘要、TTS 切批不再产生半个代理项。**本阶段不接在线字体分片下载（P1 做），但字体回退链与字号口径修好后，系统字库与用户本地导入字库立即能发挥真实效果。**
- **行号基准**：本文行号基于 2026-12-24 当前工作区（HEAD `e2641df7` + 在途未提交改动）实测。后续若另一批改动使行号继续偏移，**以「文件路径 + 类/函数名」搜索为准**，不要按死行号机械替换。


> ## ✅ P0 执行结果（2026-12-24 12:40 已落地代码，未提交 git、未装机覆盖）
>
> 已按 B1 → B5 完成全部代码与单元测试实现，B6 已完成全量自动化测试与本地打包（仪器测试已编译并打包成测试 APK，未安装到手机以免冲掉另一批正在验收的包）。
>
> **自动化测试全绿（0 失败 0 错误）**：
> - JVM / 原生模块单测（XML 实测计数）：`core:common` 32、`engine:layout` 279、`engine:text` 86、`engine:feature` 100、`engine:annotate` 265、`engine:toc` 43、`engine:pdf` 68、`feature:tts(debug)` 83 —— 共 **956** 个；`:app` `testNativeHostDebugUnitTest` **786** 个、`testWebviewDebugUnitTest` **786** 个，全部通过。
> - Node v24 JS 测试：`test-foliate-host.js` **180 passed**（含在途另一批新增的 margin 用例）、新增 `scripts/test-rare-char-js.js` **36 passed**、`test-pdfengine.js` **71 checks passed**。
> - 构建产物（本地新生成，未安装）：
>   - 原生包 `app/build/outputs/apk/nativeHost/debug/app-nativeHost-debug.apk`（47,179,699 B）
>   - 仪器测试包 `app/build/outputs/apk/androidTest/nativeHost/debug/app-nativeHost-debug-androidTest.apk`（362,112 B，含 `RareCharRenderInstrumentedTest` 3 个真机用例）
>
> **实施过程中的精确范围微调（诚实记录）**：
> 1. `PaginatorOptions.fontSizePx` / `LayoutLine.fontSizePx` 保持原有 **sp（逻辑像素）单位约定**（保住 `ReaderStyleInjectorTest` 与 CSS `font-size` 一致约定），在 `AndroidTextMeasurer`（原有 `* density` 保留）和绘制端 `TextLayoutDraw`（补 `* scope.density`）与 `drawLayoutLine`（补 `* this.density`）各乘一次 density——修掉「测量按 px*density、绘制按未乘 density」导致的绘制小 density 倍问题；同时去掉 `TextReaderViewModel` 对 `fontScaleInternal` 的二次相乘（`settings.fontSize` 已含 `features.fontScale`）。
> 2. `TextLineRenderer` 与 `AndroidTextMeasurer` 统一通过 `ClusterAdvances.positionAdvances`（`Paint.getTextRunAdvances` 整串 shaped advances）+ 纯 JVM `ClusterPrefixMath.buildPrefix` 计算字素簇区间与字距，测量/绘制/字距数学同源；逐 `Char` 的 `resolveChar` 测量绘制彻底退出自绘主链，字体回退交给 `Typeface` 内部 Minikin FontCollection（且 `Typeface.Builder` 在 API 26+ 指定 `setFallback("serif"/"sans-serif")` 修掉「宋/楷体缺字串黑体」）。
> 3. `.ttc` 导入选择 face 弹窗和 TXT 手动编码下拉（涉及缓存索引 key 含编码名）按拆解中的安全边界顺延到 P1：P0 已支持底层 `ttcIndex` 参数与正确 generic 链、支持 **GB18030 四字节自动识别解码**（并顺手修掉 UTF-8 探针 4096 字节截断导致误判 GBK 的既有 bug），文件选择列表对系统 `.ttc` 不再整份复制进私有目录，WebView 侧对 `.ttc` 跳过生成无效 `@font-face`（CSS 不支持 TTC 容器）。
>
> **真机仪器测试后续执行命令（需用户解锁指纹锁屏并同意覆盖装机后运行）**：
> ```bash
> ADB="E:/Download/adb/adb.exe"
> "$ADB" install -r app/build/outputs/apk/nativeHost/debug/app-nativeHost-debug.apk
> "$ADB" install -r app/build/outputs/apk/androidTest/nativeHost/debug/app-nativeHost-debug-androidTest.apk
> "$ADB" shell am instrument -w -r -e class com.koodoreader.reader.reader.RareCharRenderInstrumentedTest com.koodoreader.reader.test/androidx.test.runner.AndroidJUnitRunner
> ```

---

## 0. 并行工作区与工程纪律（必读，违反会弄坏别的分支工作）

1. **当前工作区有另一批约 233 个未提交改动**（另一会话的壳层 P0/P1/P2 修复，已装机等用户解锁手机做截图验收）。本方案目标文件经核对：
   - **绿区（当前无未提交改动）**：`:core:common`、`:engine:layout`、`:engine:text`、`:engine:feature`、`:engine:annotate`、`:engine:toc`、`:engine:pdf`、`feature/tts` 的源码与 `build.gradle`，以及 `app` 下的 `FontFallbackResolver.kt`、`SelectionLookupPolicy.kt`、`AndroidTextMeasurer.kt`、`TextLineRenderer.kt`、`TextLayoutDraw.kt`、`TextReaderViewModel.kt`、`NativeTextReaderScreen.kt`、`LineSelectionController.kt`、`LayoutSelection.kt`、`QuoteCard.kt`、`LocalAssetServer.kt`、`ReaderAssetHost.kt`、`SpineShelfView.kt`、`SpineShelfLogic.kt`、`FormatChapterLoaders.kt` 等。
   - **黄区（与在途改动共享，只有 7 个文件）**：`FontManager.kt`、`FontPrefs.kt`、`NativeEpubScreen.kt`、`FoliateHostBridge.kt`、`ReadestViewSettings.kt`、`assets/foliate/engine.mjs`、`assets/foliate/readest-style.mjs`（另 `text-rules.mjs` 也在途修改）。
2. **严禁事项**：
   - 禁止 `git checkout --` / `git restore` / `git reset` / `git stash` 清理工作区；
   - 禁止 `git add -A` / `git add .`；未经用户明确要求**一律不 `git commit`**（如后续用户要求提交，只显式 add 本任务文件，并先向用户确认 7 个共享文件里混有另一批改动如何处理）；
   - 触碰 7 个黄区文件前，先 `git diff -- <文件>` 看对方已改内容，**只 Edit 目标函数的最小片段，保留其余全部在途改动**；
   - 编辑任何文件前先重新 Read 当前内容（不凭记忆里的旧文本替换）。
3. **真机装机保护**：当前手机可能正在另一批改动上做截图验收，且设备有指纹安全锁屏（`mIsShowing=true` 时需用户手动按指纹解锁，不可代输密码绕过）。**P0 默认只跑 JVM 单测、JS 脚本测试与编译构建；`adb install` 覆盖安装前必须先征得用户明确同意**，避免冲掉另一批正在验收的安装包。
4. **P0 范围边界（YAGNI）**：`OcrEngine` token 化、兼容字双键检索索引、手动 PUA 映射表、跨轨 CFI 结构重构、PDF pdf.worker 补丁统一放 P1/P2，不塞进 P0 拖慢验收。

---

## 1. 环境与测试命令速查（本机已验证约定）

### JDK 17 环境（每次跑 gradle 必须前置）

```bash
export JAVA_HOME="D:/jdk-17/jdk-17.0.13+11"
export PATH="/d/jdk-17/jdk-17.0.13+11/bin:$PATH"
cd /e/open-source/koodo-reader/android
```

### 测试任务与避坑

- **纯 JVM 模块**任务名是 `test`（没有 `testDebugUnitTest`），模块全部使用 **JUnit 5（`org.junit.jupiter`）**：
  - 消息参数放在**最后一个参数**（如 `assertEquals(expected, actual, "失败说明")` / `assertTrue(cond, "说明")`；JUnit4 的 `assertTrue("msg", cond)` 会编译失败）；
  - 未引入 Robolectric；`app/build.gradle` 有 `unitTests.returnDefaultValues = true` → **本地 JVM 单测禁止调用 `Paint`、`Typeface`、`StaticLayout`、`Canvas`**（它们不会抛错而是静默返回 0/false/null 造成假绿或假红）；纯 JVM 模块测试也不要引用 Android 类。
- **`:app` 测试必须写显式 flavor 任务名**（`testDebugUnitTest` 会静默跳过 `:app` 还显示 BUILD SUCCESSFUL）：
  - native 壳单测：`./gradlew -Ptarget=native :app:testNativeHostDebugUnitTest`
  - 若需同时确认默认 webview flavor 的单测未破：`./gradlew :app:testWebviewDebugUnitTest`
  - 结果新鲜度看 `app/build/test-results/testNativeHostDebugUnitTest/**/*.xml` 时间戳，不要只看管道后的退出码（`| tail` 会吃掉 gradle 退出码）。
- **原生自绘 / WebView 渲染正确性（Paint/StaticLayout/Canvas）**：写仪器测试或真机探针验证，或做成**不依赖 Android 绘制类**的纯 JVM 布局策略测试 + 真机 `androidTest`。P0 对 `app` 内自绘测量/绘制的数值一致性验收以**真机 `androidTest`** 为准（`app/src/androidTest` 目录若不存在则新建标准目录并确认项目 testInstrumentationRunner 默认配置可用）。

### JS 测试（Node 版本避坑）

- 本机 PATH `node` 是 v16.20.2，**不能用它跑 ESM 测试脚本**；用绝对路径 v24：
  ```bash
  cd /e/open-source/koodo-reader
  "C:/Users/54389/AppData/Roaming/nvm/v24.18.0/node.exe" scripts/test-foliate-host.js
  "C:/Users/54389/AppData/Roaming/nvm/v24.18.0/node.exe" scripts/test-rare-char-js.js   # 本计划新建
  ```
- ESM 语法快速检查：`"C:/Users/54389/AppData/Roaming/nvm/v24.18.0/node.exe" --input-type=module --check < android/app/src/main/assets/foliate/engine.mjs`（其它 `.mjs` 同理；`paginator.js`、`epubcfi.js` 等是 ESM，语法检查同样用 `--input-type=module --check` 走 stdin）。
- 现有 `scripts/test-foliate-host.js` 已加载 `engine.mjs` 与 `readest-style.mjs`（151 个基线用例，在改动前先跑一次确认基线全绿，记下基线通过数）。

### 原生包构建（编译验证用）

```bash
export JAVA_HOME="D:/jdk-17/jdk-17.0.13+11"
export PATH="/d/jdk-17/jdk-17.0.13+11/bin:$PATH"
cd /e/open-source/koodo-reader/android
./gradlew -Ptarget=native :app:compileNativeHostDebugKotlin   # 快速编译检查
./gradlew assembleDebug -Ptarget=native                       # 完整可装包构建
# 产物：app/build/outputs/apk/nativeHost/debug/app-nativeHost-debug.apk（核对文件 mtime）
```

---

## 2. P0 批次总览与执行顺序

按「先绿区纯 JVM → 后 app 自绘绿区 → 最后黄区共享文件收口」排序，最大限度避开在途 233 文件改动：

| 批次 | 主题 | 主要文件（重叠标记） | 验证门槛 | 预估工作量 |
|---|---|---|---|---|
| **B1** | UTF-16 字素簇原子底座 + HTML 数字实体 + GB18030 自动识别解码 | `core:common`、`engine:layout`（仅 `HtmlEntities`）、`engine:text`（全部 CLEAN） | 三个模块 `test` 全绿，含跨块 GB18030 与辅助平面实体单测 | 1.0–1.5 天 |
| **B2** | 断行/字距间隙码点安全 + 选区坐标对齐 + 切半重灾区收口（选词策略/RSVP/书脊/摘要/TTS/memo 批量接口） | `engine:layout`、`engine:feature`、`engine:annotate`、`engine:toc`、`engine:pdf`、`feature:tts`、`app` 多数 CLEAN（`NativeEpubScreen` 内少量 `.take` 可留到 B5 一起改） | 上述 JVM 模块 `test` + `:app:testNativeHostDebugUnitTest` | 1.5–2.5 天 |
| **B3** | 自绘轨测量/绘制同源同口径 + 字体 Typeface 系统链 serif/sans 修正 + 旧页/bionic/选区 Paint 统一 | `FontFallbackResolver`、`FontManager`(黄)、`AndroidTextMeasurer`、`TextLineRenderer`、`TextLayoutDraw`、`NativeTextReaderScreen`、`NativeEpubScreen`(黄，自绘绘制段小改) | JVM 测 memo/纯函数部分 + `compileNativeHostDebugKotlin` + 自绘一致性 androidTest（或真机脚本探针） | 2.0–3.0 天 |
| **B4** | Web 端 UTF-16 边界 helper + 长按选词认全 Ext B/VS + 可见范围/CFI/摘要防切半 + 正则 `u` 兼容 | 新增 `text-boundaries.mjs`（绿）、`paginator.js`（绿）、`epubcfi.js`（绿）、`search.js`（绿）；`engine.mjs`（黄，仅 3 处小改） | 新建 `scripts/test-rare-char-js.js` + 原有 `test-foliate-host.js` 全绿 + 语法检查 | 1.0–1.5 天 |
| **B5** | Foliate 自定义字体同源 HTTP 注入 + `readest-style` 字体栈修复 + `disableAuthorCss`/字体变量联动（黄区收口） | `ReaderAssetHost`（绿）、`LocalAssetServer`（绿）；`FontManager`/`NativeEpubScreen`/`ReadestViewSettings`/`readest-style.mjs`/`engine.mjs`（黄，最小 hunk） | JVM（CSS 生成纯函数抽离部分）+ `test-rare-char-js.js` + `test-foliate-host.js` + native 编译构建 | 1.5–2.0 天 |
| **B6** | P0 全量回归、自绘仪器测试、真机探针验收（装机需用户同意） | 测试文件、`androidTest` | 全部测试绿 + 探针字位图/宽度断言通过 + 在途改动零回退核对 | 1.0–1.5 天 |

**依赖关系**：B1 → B2（B2 依赖 B1 的 `Utf16Clusters`）；B3 依赖 B2 的 memo 批量接口与断行边界保证；B4 与 B2/B3 可独立并行（纯 JS）；B5 放最后收口共享文件；B6 收尾。

---

## 3. 批次 B1 任务卡（纯 JVM 绿区，零在途冲突）

### [ ] B1-1 新建 `Utf16Clusters`：全项目统一的码点/字素簇安全工具

- **文件（新增）**：`core/common/src/main/kotlin/com/koodoreader/core/common/Utf16Clusters.kt`
- **测试（新增）**：`core/common/src/test/kotlin/com/koodoreader/core/common/Utf16ClustersTest.kt`（先看 `core/common/src/test` 包名布局，保持与现有 `FontItemTest.kt` 一致）
- **不依赖 Android 类、不引入新模块依赖**（`core/common` 零运行时依赖，纯 Kotlin + JDK `Character`）。
- **字素簇（cluster）定义（生僻字场景的最小不可拆原子）**：
  1. 一个 cluster 从**一个完整 codePoint**（BMP 字符 1 个码元，合法代理对整体一个 codePoint 2 个码元；孤立代理单独视作 1 个码元防御不崩溃）开始；
  2. 向右吞并**紧跟的所有变体选择符**（`0xFE00..0xFE0F`、`0xE0100..0xE01EF`）与**组合符**（`Character.getType(cp)` 属于 `NON_SPACING_MARK`、`COMBINING_SPACING_MARK`、`ENCLOSING_MARK`）；
  3. 若吞并位置遇到 **`U+200D`（ZWJ）**，连同 ZWJ 与其后紧邻的完整 codePoint 一并粘进同一 cluster（避免 emoji/合字在 ZWJ 两侧被分到不同字体 run）；
  4. **必须警惕的字节坑**：`U+E0100` 是**辅助平面码点，UTF-16 长度为 2 个码元**（`Character.charCount(0xE0100) == 2`），不是 1 个 `Char`！测试里禁止拿 `'…'.toChar()` 表示它，统一用 `String(Character.toChars(0xE0100))`。例如 `val s = String(Character.toChars(0x20000)) + String(Character.toChars(0xE0100))` 的 `s.length` 是 **4** 个 UTF-16 码元，且它是一个完整 cluster `[0, 4)`。

- **公开 API（签名严格按此实现，供后续所有批次调用）**：
  ```kotlin
  package com.koodoreader.core.common

  object Utf16Clusters {
      fun isVariationSelector(cp: Int): Boolean      // FE00..FE0F 或 E0100..E01EF
      fun isCombiningMark(cp: Int): Boolean          // Mn / Mc / Me（用 Character.getType(cp) 判断）
      fun isIdeographic(cp: Int): Boolean            // Character.isIdeographic(cp)
      fun isPua(cp: Int): Boolean                    // E000..F8FF / F0000..FFFFD / 100000..10FFFD

      /** start 必须 >= 0；返回紧跟 start 之后的 cluster 结束 UTF-16 下标（保证 > start，除非 start >= length）。 */
      fun nextClusterEnd(text: CharSequence, start: Int): Int
      /** 返回严格位于 end 之前的上一个 cluster 起点（prevClusterStart）。 */
      fun prevClusterStart(text: CharSequence, end: Int): Int
      /**
       * 把任意下标吸附到「所在 cluster 的起点」（向下取整，绝不向上跨过半个字）：
       *  - index <= 0 → 0；index >= length → length（或调用方按需要决定，统一 length）；
       *  - 若 index 是低代理位置（前一个是高代理）→ 先退到高代理位置；
       *  - 若 text[index] 本身是 VS 或组合符 → 往前退到所属的基 codePoint 起点；
       *  - 若 index 落在 ZWJ 或 ZWJ 后那个字上 → 继续退到含该 ZWJ 序列的 cluster 起点。
       */
      fun snapToClusterStart(text: CharSequence, index: Int): Int

      /** 返回 text 的全部 cluster 边界（含 0 和 length，如 intArrayOf(0, 1, 5, length)），长度 >= 2。 */
      fun clusterBoundaries(text: CharSequence): IntArray
      /** 按 cluster 切分的字符串列表（不含空串）。 */
      fun splitClusters(text: CharSequence): List<String>

      /** 截断到不超过 maxCodeUnits 的完整 cluster 前缀；maxCodeUnits <= 0 返回 ""。 */
      fun takeSafe(text: CharSequence, maxCodeUnits: Int): String
      /** 两端均先向下吸附到 cluster 起点；end < start 返回 ""。 */
      fun substringSafe(text: CharSequence, start: Int, end: Int): String
      /** 调试/测试断言用：不存在未配对的孤立 surrogate。 */
      fun hasOnlyWellFormedSurrogates(text: CharSequence): Boolean
  }
  ```

- **单测用例（全部 JUnit 5，消息参数最后）**：
  - 纯 ASCII、纯 BMP 汉字、混合代理对（`U+20000` Plane 2、`U+30EDE` Plane 3 高代理为 `D880+`——顺带防止旧代码只认 `D840..D87F` 的错误假设）；
  - `U+FE00`（1 码元）与 `U+E0100`（2 码元）紧跟基字时**必须并入同一 cluster**；组合符 `\u0301` 并入基字；
  - 对每一个字符串，在 `0..text.length` **每一个下标**调用 `snapToClusterStart`，验证：结果 ∈ `clusterBoundaries` 集合、`result <= index`（`index == length` 时等于 `length`），且 `nextClusterEnd` 和 `prevClusterStart` 互逆；
  - `takeSafe` 在 `maxCodeUnits = 0,1,2,3,4,5` 下返回值都不超上限且 `hasOnlyWellFormedSurrogates` 为 true；
  - `substringSafe` 两端落在任意代理中间/VS 位置都不产出孤立代理；
  - 空串、`maxCodeUnits` 负数、`index` 越界不抛异常。

### [ ] B1-2 修复 HTML 数字实体辅助平面被替换为 U+FFFD

- **文件（CLEAN）**：`engine/layout/src/main/kotlin/com/koodoreader/engine/layout/HtmlEntities.kt`（当前 27–46 行）
- **测试（新增）**：`engine/layout/src/test/kotlin/com/koodoreader/engine/layout/HtmlEntitiesRareCharTest.kt`（先 grep 现有 `HtmlEntities` 相关测试，确保不覆盖原断言、原行为不回归）
- **改法**：
  - 把私有 `Int.toCharOrNull(): Char?` 改为 `Int.toEntityTextOrNull(): String?`：
    - `this < 0` → `null`（保持原样输出实体字符串）；
    - 若在代理区 `0xD800..0xDFFF` 或 `> 0x10FFFF`（含原来对代理项返回 U+FFFD 的行为）→ `"\uFFFD"`；
    - 其余合法码点（含 `0x10000..0x10FFFF`）→ `String(Character.toChars(this))`；
  - `decode(s)` 两个分支直接调用 `?.let { String(Character.toChars(...)) }` 或改为新的 `String` 返回函数，不再 `.toString()` 拼单个 Char；
  - 同步更新 KDoc 第 9 行说明（改为「合法辅助平面码点（如 U+20000+）解码为对应代理对字符串；非法代理区/超 0x10FFFF 码点映射为 U+FFFD；未知实体原样保留」）。
- **单测**：`&#x20000;`、`&#x2A6A5;`、`&#x30EDE;`、`&#131072;`、`&#x20000`（无分号形式，正则本身允许）；组合 HTML `HtmlTokenizer`/`HtmlFlattener` 若已有测试可跑一遍确认链路；保留非法代理 `&#xD800;` → U+FFFD、`&#x110000;` → U+FFFD、未知 `&foo;` 原样透传的旧契约；断言连续两个不同 Ext B 实体拼接后长度为 4 且包含完整两对代理。

### [ ] B1-3 支持 GB18030 四字节 TXT 自动识别与解码（不改坏现有 GBK 识别）

- **背景代码事实（已核实当前文件）**：
  - `engine/text/src/main/kotlin/com/koodoreader/engine/text/Charsets.kt`：`Legacy` enum 只有 `GBK/BIG5/SHIFT_JIS/EUC_KR`，`GBK_LAYOUT` 双字节 lead `0x81..0xFE`、trail `0x40..0x7E, 0x80..0xFE`（不含数字区 `0x30..0x39`）。
  - `CharsetDetector.kt` `detect(bytes, probeBytes)`（当前 113 行起）：BOM → 严格 UTF-8 校验 → `sample.size < MIN_SAMPLE_BYTES(24)` 早退 → `Legacy.values().map { score(it, sample) }` 打分。
  - `TextDecoder.kt:402` 附近（以及 `StreamingTextIndex.kt:402`）用 `Charset.forName(...)` 解析编码名，天然支持标准 `"GB18030"`；`StreamingTextIndex.kt:308` 有 `String(bytes, charset)`、313 行附近已有 `CharsetDecoder` 增量解码窗口逻辑。
- **文件（均 CLEAN）**：
  - `engine/text/src/main/kotlin/com/koodoreader/engine/text/Charsets.kt`
  - `engine/text/src/main/kotlin/com/koodoreader/engine/text/CharsetDetector.kt`
  - 视单测结果决定是否小改：`engine/text/src/main/kotlin/com/koodoreader/engine/text/TextDecoder.kt`、`StreamingTextIndex.kt`
- **设计（不要把 GB18030 塞进 `Legacy` enum 参与打分！原因：GBK 文本本身也 100% 是 GB18030 合法文本，放进同一个打分循环会让 GBK 与 GB18030 候选同分互搏，触发 `margin < 0.05` 罚 confidence 后双双落败退回 UTF-8）**：
  1. `Charsets` 增加 `const val GB18030 = "GB18030"` 常量与 `const val GB18030_LAYOUT_NOTE` KDoc 说明，**不往 `Legacy` enum 添加成员**（`layoutOf` 的 `when(legacy)` 无需改动，其它 `when(legacy)` 穷举分支也不受影响）。
  2. 在 `CharsetDetector.detect(bytes, probeBytes)` 的 **UTF-8 校验失败之后、`sample.size < MIN_SAMPLE_BYTES` 早退之前**，插入前置结构检测 `detectGb18030(sample)?.let { return it }`：
     - 写内部可单测函数 `internal fun analyzeGb18030Structure(sample: ByteArray): Gb18030Evidence`（数据类含 `fourByteCount: Int`、`twoByteCount: Int`、`invalidCount: Int`、`completeByteLength: Int`）：
       - 状态机从 `i = 0` 顺序扫描：
         - `b = u8(i)`，`b < 0x80`（ASCII）→ `i++`；
         - `b in 0x81..0xFE`：看 `i+1`：若 `i+1 < size` 且第二字节在 `0x30..0x39`：
           - 若 `i+3 < size` 且第三字节在 `0x81..0xFE`、第四字节在 `0x30..0x39` → **合法四字节序列**，`fourByteCount++`，`i += 4`；
           - 否则若 `i+3 >= size` 且前缀符合「`81..FE 30..39` 但剩余不足 4 字节」→ 视为**窗口末尾截断**，记录 `completeByteLength = i` 并结束扫描（不计 invalid，因为只是 probe 窗口切断了序列）；
           - 否则（`81..FE 30..39` 后面不是合法第 3/4 字节）→ `invalidCount++`，`i += 2`（跳过已知两字节，避免错位连环误判）；
         - 第二字节在 GBK trail（`0x40..0x7E` 或 `0x80..0xFE`）且 `i+1 < size` → `twoByteCount++`，`i += 2`；若 `i+1 >= size` → 末尾半截双字节，记 `completeByteLength = i` 结束；
         - 其它 → `invalidCount++`，`i++`。
     - 判定阈值（严格防误判 GBK/Big5/Shift_JIS 普通文本）：
       - 关键事实：`81..FE` 后紧跟 `0x30..0x39` 在 GBK、Big5、Shift_JIS、EUC-KR 双字节编码里**全部是非法序列**（它们的 trail 都不含 `0x30..0x39`），所以出现结构完整的 `81..FE 30..39 81..FE 30..39` 强指向 GB18030；
       - 仅当 `fourByteCount >= 1` 且 `invalidCount == 0`（严格无错位非法步）且 `completeByteLength >= 4` 时，用 `Charset.forName("GB18030").newDecoder()`（配 `CodingErrorAction.REPORT`）解码 `sample.copyOf(completeByteLength)`：若解码成功且不含 `U+FFFD`，返回 `CharsetGuess(charset = Charsets.GB18030, confidence = (if (fourByteCount >= 3) 0.95 else 0.90), bomLength = 0, reasons = listOf("GB18030 4-byte sequences=$fourByteCount, twoByte=$twoByteCount, invalid=$invalidCount"), pairs = fourByteCount * 2 + twoByteCount)`（构造字段已核对为 `charset, confidence, bomLength, reasons, pairs, koreanEvidence`）；解码失败则不返回，继续走原 GBK 等打分路径兜底。
  3. 检查 `TextDecoder.decode` / `TextDecoder.decodeWith` 与 `StreamingTextIndex`：
     - 确认 `Charset.forName("GB18030")` 直接可用（JDK17 有 `GB18030` charset）；
     - 跑测试检查 `StreamingTextIndex` 用非 4 倍数窗口（如 `windowBytes = 4099` 或最小允许窗口值）读取含 GB18030 四字节的长文本时，`308` 行 `String(bytes, charset)` 路径或 decoder 路径是否在窗口末尾留下孤立字节替换成 U+FFFD：如果是，确保每次窗口截断都按上一 decoder 的 `underflow` 余字节数（`ByteBuffer.remaining()`）把未消费余字节拼进下一窗开头（这应已由 313 行增量 decoder 处理——**以跨窗单测实测为准**，有 bug 才最小修补）。
- **测试（新增 `engine/text/src/test/kotlin/com/koodoreader/engine/text/Gb18030CharsetTest.kt`）**：
  - 用 JDK `Charset.forName("GB18030")` 把字符串编码为字节（测试里能独立证明 GB18030 编码器与解码器往返正确）：内容含多个 Ext B 字（`𠀀` U+20000、`𠮷` U+20BB7、Plane 3 的 `𰻞` U+30EDE）+ 常用中文 + 英文 + 换行（长度 > 4KB，让四字节序列落在 4090–4110 附近跨 probe/跨窗口）；
  - 断言 `CharsetDetector.detect(bytes).charset == Charsets.GB18030`；`TextDecoder.decode(bytes)` 与原文 `replace("\r\n","\n")` 规范化后一致且不含 `U+FFFD`，Ext B 字符完整存在；
  - `StreamingTextIndex.Options(windowBytes = …)`（字段名已核实为 `windowBytes`，取一个非 4 倍数如 4099，若该字段有最小值校验则取大于最小值的非 4 倍数）下对全文建索引并抽查 `load(chapterId)` 文本含完整 `𰻞` 而非半代理或 U+FFFD；
  - 负样本回归：纯 GBK 编码的中文段落仍检测为 `GBK`（不是 GB18030）；纯 Big5 繁体仍 `Big5`；UTF-8 含 Ext B 的文本仍优先判 `UTF-8`；含大量随机字节（伪四字节 + 多处错位非法字节）不误判 GB18030；
  - 单测运行：`./gradlew :engine:text:test :core:common:test :engine:layout:test`。

---

## 4. 批次 B2 任务卡（纯 JVM 绿区为主）

### [ ] B2-1 为需要的纯 JVM 模块补 `core:common` 依赖

- **核实依赖现状**（已查各 `build.gradle`）：`core:common` **零 `project` 依赖**（测试依赖除外），因此以下依赖方向**绝不会产生循环依赖**，且全是 `org.jetbrains.kotlin.jvm` 纯 JVM 模块（无 Android 依赖引入）。
- **修改 `dependencies {}`**：
  - `engine/layout/build.gradle`：加 `implementation project(':core:common')`
  - `engine/feature/build.gradle`：加 `implementation project(':core:common')`
  - `engine/annotate/build.gradle`：加 `implementation project(':core:common')`
  - `engine/toc/build.gradle`：加 `implementation project(':core:common')`
  - `engine/pdf/build.gradle`：加 `implementation project(':core:common')`
  - `feature/tts/build.gradle`：加 `implementation project(':core:common')`（它已有 `:engine:text`、`:engine:feature`）
  - `app` 已有 `implementation project(':core:common')`（`app/build.gradle:198`）无需改。
- **验证**：`./gradlew :engine:layout:compileKotlin :feature:tts:compileKotlin` 通过且依赖树无环。

### [ ] B2-2 断行与 CJK 字距间隙：codePoint / cluster 化，禁拆代理与 VS

- **文件（均 CLEAN）**：
  - `engine/layout/.../BreakOpportunities.kt`（`isIdeograph` 39–48 行、`isProhibitedBreak` 88–89 行、`countIdeographGaps` 141–149 行、`breakEnds` 104–128 行附近——改前重读函数全文）
  - `engine/layout/.../LayoutEngine.kt`（`decideBreak` 二分 481–494 行、`shape` 571–645 行）
  - `engine/layout/.../LayoutModel.kt`（`charOffsetAt` 256–264 行）
  - `engine/layout/.../ReaderScript.kt`（24–43 行 CJK 统计）
  - 测试：现有 `BreakOpportunitiesTest.kt`（已有 248–251 行代理对测试，只增不删）、`LayoutEngine` 相关测试；新增 `LayoutRareCharBreakTest.kt`
- **具体改法**：
  1. `BreakOpportunities`：
     - 新增 `internal fun isCjkBreakableUnit(cp: Int): Boolean`（用 `Utf16Clusters.isIdeographic(cp)` 或覆盖原 `isIdeograph` 的假名/Hangul/全角语义但收 `Int` 码点，使原有断行规则对假名/Hangul 行为不回归，汉字部分同时支持 Ext A–J 全部汉字——建议参数改名 `isCjkBreakableUnit(cp: Int)` 并把假名/全角区间照原范围写，汉字用 `Character.isIdeographic(cp)`）；
     - 原 `isIdeograph(ch: Char)` 保留为兼容委托或替换为码点版本并更新内部调用，**断行扫描按 `Character.codePointAt(text, i)` + `Character.charCount(cp)` 步进**，不再 `for (i in text.indices)` 逐 `Char` 判 CJK；
     - `isProhibitedBreak(text, end)`：在已有 `isHighSurrogate/isLowSurrogate` 判断基础上补充：**`end < text.length && Utf16Clusters.isVariationSelector(text.codePointAt(end))` → true**（绝不在基字与紧跟的 VS/SVS/IVS 选择符之间断行）；组合附加符（`Mn/Me`）前同样禁止断开；
     - `countIdeographGaps(text, start, end)`：改为按 cluster 序列（`start` 与 `end` 先经 `snapToClusterStart` 对齐）统计相邻两个 cluster 的**首码点都满足 CJK 字类**的间隙数，删除逐 `Char` `text[i+1]` 判断。
  2. `LayoutEngine`：
     - `decideBreak` 的 `BREAK_WORD` 分支（481–494 行二分循环）：计算候选 `mid` 后先 `val alignedMid = Utf16Clusters.snapToClusterStart(text, mid)`；若 `alignedMid <= start`（说明 `start+1` 落在某个多码元 cluster 内部导致吸附回 `start`），用 `Utf16Clusters.nextClusterEnd(text, start)` 作为最小候选，保证循环收敛、单调推进且切点永远是合法 cluster 边界；最终返回 `BreakDecision(fitAligned, forced = true, ...)`。
     - `shape` 主循环（574–644 行）：
       - 所有写入 `ShapedLine(start, end, text)` 的 `trimmedEnd` 在确认前执行：`var safeEnd = Utf16Clusters.snapToClusterStart(text, trimmedEnd); if (safeEnd <= start) safeEnd = Utf16Clusters.nextClusterEnd(text, start)`（防止一个超宽字/IVS 被 trim 成 `trimmedEnd == start` 后触发 617 行异常跳过逻辑）；注意同步修正 617 行的空行分支：`start` 推进时推进到 `decision.end` 的合法 cluster 边界（`decision.end` 已保证是 cluster 边界）。
       - 643 行跳空白循环：`while (start < text.length && isCollapsibleWhitespace(text[start])) start++` 中 `text[start]` 若只判 ASCII/BMP 空白不会切代理（补充判断 `Character.isWhitespace(text.codePointAt(start))` 并 `start += Character.charCount(cp)` 更稳，行为不变）。
       - `sliceWidth` 的 `raw - ls` 修正公式（604–607 行）**保留不动**：因为 `start` 与查询 `e` 现在全部对齐在 cluster 边界，`MemoizingTextMeasurer` 的 cluster 级字距累加在该边界上严格满足线性契约（B3-1 实现 memo 时必须遵循这一点）。
  3. `LayoutModel.kt` `charOffsetAt` 与 `ReaderScript.kt` 统计循环改为 codePoint/cluster 步进；`LayoutModel.kt` 末尾兜底偏移返回行末尾 `start + text.length`（先吸附）而不是 `text.length - 1`（旧兜底对以 Ext B 结尾的行会指向低代理下标）。
- **单测**：
  - 保留现有 `BreakOpportunitiesTest` 全部测试绿；
  - 新构造字符串包含：`"龍𠀀𰻞㐂\u{FE00}尾"`（Kotlin 代码中用 `String(Character.toChars(0x30EDE))` 与 `\uFE00` 拼接，确保源码字面量编码无歧义）分别配 `MonospacedTextMeasurer` 与混合宽 `TableTextMeasurer`（为代理对簇设宽度 = 1em，测试 measurer 也顺带提供按完整字符串宽度的实现，见 B2-5 说明）；
  - 在 8 种窄列宽（含列宽小于 1.2 个字宽的极窄场景）+ `WordBreak.NORMAL` + `OverflowWrap.BREAK_WORD` 下分页：断言每行 `text` `hasOnlyWellFormedSurrogates == true`，所有行非空白字符拼接顺序等于原文字符序列，`line.start`/`line.end` 全部是 cluster 边界，任何断点前后都不是「基字 | VS」相邻；gap 统计包含 Ext B 两侧间隙。

### [ ] B2-3 选区几何、手柄与跨块偏移对齐（统一 `block.globalStart`）

- **文件**：
  - `engine/layout/.../SelectionGeometry.kt`（**唯一实现**，全仓只有这一份，位于 `com.koodoreader.engine.layout`；`LineSelectionController`、`TextPageView`、`TextScrollView`、`NativeEpubScreen` 都 import 它）
  - `app/src/main/java/com/koodoreader/reader/reader/LineSelectionController.kt`（CLEAN，当前 58–125 行）
  - `app/src/main/java/com/koodoreader/reader/reader/LayoutSelection.kt`（CLEAN，当前 39–43、59–62 行）
  - 测试：`engine/layout` 现有 `SelectionGeometry` 相关测试 + 新增 `SelectionGeometryRareCharTest.kt`；`app/src/test` 新增选区坐标纯函数测试（若控制器里用了 Android `Rect` 等类，把区间合并/摘录计算提成纯 Kotlin 内部函数再测，不直接在 JVM 实例化 `android.graphics.Rect`）。
- **改法**：
  1. `SelectionGeometry`：
     - 删除私有 BMP-only `isCjk(ch: Char)`，改用码点判断（汉字用 `Utf16Clusters.isIdeographic(cp)`，假名/Hangul 保留原区间但按码点 `text.codePointAt(idx)` 读取）；
     - `initialWordRange(text, pos)`：先 `p = Utf16Clusters.snapToClusterStart(text, pos.coerceIn(0, text.length))`；若 `p == text.length` 退到上一个 cluster；对所在 cluster（`[cs, ce)`）判其基 codePoint 类型：
       - 汉字/假名等 CJK 字 → 返回 `cs to ce`（**自动完整包含 Ext B 代理对及紧跟的 IVS/VS**，不再 `pos to pos+1`）；
       - 拉丁/词字符 → 向左右按 codePoint 扫描相邻词字符所在 cluster 扩展 `[a, b)`，扫描端点全部对齐 cluster 边界；
       - 兜底非词字符 → 返回该 cluster 自身区间 `cs to ce`（绝不再返回单码元 `pos to pos+1`）。
     - `localOffsetAtX` 二分得到候选 `n` 后返回 `Utf16Clusters.snapToClusterStart(line.text, n)`（与 `charXAt` 的输入也保持一致，或改由传入 `measure` 回调统一——保持现有函数签名不变只加边界对齐）；
     - `clampHandleDrag` / `adjustedRangeForDrag`：输入 `newOffset` 先经 `snapToClusterStart`（对 end 方向手柄若按右端扩张语义可吸附到 `nextClusterEnd` 或保持 start 吸附——只要保证 `a <= b`、不交叉且都不落在代理中间即可，推荐两端统一 `snapToClusterStart` 后用 `<` 约束最小差一个完整 cluster），返回结果保证 `hasOnlyWellFormedSurrogates`；
     - `visualsForRange` 过滤与行内 from/to 切片前对齐边界。
  2. **跨块偏移统一加 `globalStart`（已核实 bug）**：
     - `LayoutLine.start/end` 是**块内偏移**（`LayoutModel.kt:59`），而 `LineSelectionController` 与 `LayoutSelection.globalOffsetAt` 直接拿 `line.start` 比较跨行区间，没加 `layout.blocks[line.blockIndex].globalStart`（`PageRenderer.kt:108,123` 有正确写法）。
     - 给 `LineSelectionController` 增加可选的偏移映射参数（构造函数参数 `blockGlobalStart: (Int) -> Int = { 0 }`，默认 `{ 0 }` 保持旧调用编译不破；在 `TextPageView`、`TextScrollView`、`NativeEpubScreen` 构造/使用处传入 `{ blockIndex -> layout.blocks.getOrNull(blockIndex)?.globalStart ?: 0 }` 或基于行所属块计算的闭包），让内部维护的 `start`/`end` 统一使用**「块在文档全局的偏移 + 行内偏移」**的全局 UTF-16 坐标；`excerpt(lines)` 与 `visualsForRange` 用同一坐标基准计算（把 `line` 的全局范围映射回 `line.text` 局部子串时用 `globalOffset - globalLineStart` 并夹紧到 `0..line.text.length` 后 `substringSafe`）。
     - `LayoutSelection.kt:39-43` 的 `globalOffsetAt` 同样补 `block.globalStart`（先看该文件完整定义确认其坐标契约）。
  3. `LineSelectionController.excerpt` / `LayoutSelection` 内所有 `substring(from, to)` 改为 `Utf16Clusters.substringSafe(...)`，行拼接保持原有规则但不对半切开代理。
- **单测**：
  - `engine/layout`：测 `initialWordRange` 对 `"甲𠀀\u{E0100}乙"` 的不同点击位置（下标 0、1、2、3、4 等）返回值均为完整字簇区间，切片结果长度等于该字簇 UTF-16 长度（如 `"𠀀"` 长 2，`"𠀀+IVS"` 长 4），无半代理；
  - 测 `clampHandleDrag`/`adjustedRangeForDrag` 在任意 `newOffset`（含代理中间）下返回合法边界且区间不倒置；
  - `app` 纯 JVM 测试：构造两个块（`block0` 文本 `"甲乙丙丁"`、`block1` 文本 `"𠀀𠮷天地"`，`globalStart` 分别 0 与 4），各自两行块内 `start` 都为 0/2，验证长按 `block1` 第 0 行不会把 `block0` 的行框进选区，`excerpt` 只返回用户所选段的对应完整汉字。

### [ ] B2-4 双击查词策略、RSVP 分词、备用选词器与各类固定长度截断

- **文件（除特别标注外均 CLEAN）**：
  1. `app/.../shell/SelectionLookupPolicy.kt`（14–36 行）：
     - `isLookupTerm` 内把 `text.count { it.isLetterOrDigit() }`、`text.any { isCjk(it) }` 以及 `MAX_CJK_LOOKUP_CHARS = 14` 长度比较改为按 codePoint/字素簇统计：`val clusters = Utf16Clusters.splitClusters(text)`，汉字簇用 `Utf16Clusters.isIdeographic(cp)`，字母数字用 `Character.isLetterOrDigit(cp)`；CJK 字数上限按 **cluster 数** ≤ 14 判定（不是 UTF-16 length ≤ 14），总簇数 ≤ 64 合理上限。
     - 测试：`app/src/test/.../SelectionLookupPolicyTest.kt`（有则追加，无则新建）：纯 `"𠀀"`（UTF-16 长 2）和 `"𰻞"` 以及 `"𠮷"` 全部 `isLookupTerm == true`；纯标点/孤立代理返回 false；15 个汉字仍拒绝。
  2. `engine/feature/.../SpeedReading.kt`（92、110–119 行 `chunked(limit)` 与 `orpIndex`）：
     - 先 Read 全文看清 `chunked` 所在函数签名，把按 `Char` 的 `token.chunked(limit)` 改为按 `Utf16Clusters.splitClusters(token)` 每 `limit` 个簇一组拼回字符串（保持 `limit` 语义为字符个数）；
     - `orpIndex(word: String): Int` 返回值语义改为「pivot cluster 的 **UTF-16 起始下标**」，实现：取 `boundaries = Utf16Clusters.clusterBoundaries(word)`（簇数 `n = boundaries.size - 1`），按簇数 `n` 计算 pivot 簇序号 `pivotIdx = when { n <= 1 -> 0; n <= 5 -> 1; n <= 9 -> 2; n <= 13 -> 3; else -> 4 }.coerceIn(0, n - 1)`，返回 `boundaries[pivotIdx]`。
     - 消费端在 `NativeEpubScreen.kt` 的 `SpeedReadingLayer`（**黄区文件**，当前工作区在 5198–5200 行附近，按 `chunk.orpIndex` grep 定位）同步改为 cluster 感知：不要再用 `getOrNull(orpIndex)` 取单 `Char`，改为新增 `SpeedReading` 纯 JVM 方法 `splitAtPivot(word: String, orpStart: Int): Triple<String, String, String>`（内部把 `orpStart` 对齐到边界，返回 `text.substring(0, s)`、`text.substring(s, e)`、`text.substring(e)`，其中 `e = nextClusterEnd(text, s)`），UI 三个 `Text` 直接用这三个字符串。
     - 单测（`engine/feature` 纯 JVM `test`）：`"𠀀"`（长 2）的 `orpIndex` = 0，`splitAtPivot` 返回 `("" , "𠀀", "")`；`"a𠀀b"` 的 pivot 是 `"𠀀"` 完整字，`before="a"`、`after="b"`；混合 IVS 的 pivot 字符串包含完整 VS。
  3. `engine/annotate/.../WordSegmentation.kt`（79–80、105–116、142–156 行）：
     - `scriptOf` 改收 `Int codePoint`（用 `Character.codePointAt`），删除 `D840..D87F` 手写高代理区间（高代理范围漏了 Plane 3 的 `D880+` 还会把低代理误判成 `OTHER`）；`isLetter` 用 `Character.isLetter(cp)`，CJK 用 `Character.isIdeographic(cp)`（假名/Hangul 区间也按码点写全）；循环 `for (i in 1 until text.length)` 改为 `var i = Character.charCount(firstCp); while (i < text.length) { val cp = ...; val next = scriptOf(cp); ... i += Character.charCount(cp) }`。
     - 测试：给现有 `WordSegmentation` 测试补 Ext B（Plane 2 与 Plane 3）用例，断言 `"𠀀"` 是一个完整 `Word(0, 2, Script.CJK)`，`wordAt` 切片无半字。
  4. 固定窗口截断统一改 `takeSafe` / `substringSafe`（先 grep 当前行号，只改文本内容切片，**不要动二进制/协议字段偏移**）：
     - `app/.../epubhost/QuoteCard.kt`（33–35 行 `quote.take(MAX_QUOTE_CHARS - 1)` → `Utf16Clusters.takeSafe(quote, MAX_QUOTE_CHARS - 1)`；折行 94–100 行 `breakText` 返回 `count` 后用 `rest.substringSafe(0, count)` 对齐）；
     - `app/.../reader/ChapterLoaderProgress.kt`（52–57 行 `.take(maxLen)` → `takeSafe`；注意 47 行附近 `cursor = end + 1` 与换行拼接偏移如有既知不一致附注释说明但不扩大 P0 改动范围，只在测试覆盖安全切半）；
     - `app/.../reader/IncrementalBookSearch.kt`（26–33 行 `offset-40` / `offset+query.length+40` → `substringSafe`）；
     - `engine/toc/.../SearchIndex.kt`（107–115 行 `contextBefore/contextAfter` → `substringSafe`；`matchedText` 保留）；
     - `engine/pdf/.../PdfSearchEngine.kt`（175–185 行摘要 → `substringSafe`）；
     - `feature/tts/.../TtsChunking.kt`（79–91 行）：`val window = remaining.substring(0, Utf16Clusters.snapToClusterStart(remaining, minOf(maxChars, remaining.length)).let { if (it == 0) minOf(maxChars, remaining.length) else it })`——更简洁写法：先算 `maxCut = if (remaining.length <= maxChars) remaining.length else Utf16Clusters.snapToClusterStart(remaining, maxChars).coerceAtLeast(1)`（并保证若 `maxCut` 落在 cluster 内部则推进到 `nextClusterEnd` 保证至少一个完整字：`val hardEnd = ...`），再 `window = remaining.substring(0, hardEnd)`，若 `cut` 选空白断点时也保证 `take` 落在 cluster 边界（空白是单码元 ASCII 空格天然安全）；
     - `app/.../shell/ui/ReedenUi.kt`（985、1055–1057 行 `collapsedLen = lineEnd - 4` → 用 `Utf16Clusters` 安全收缩）、`NotesExport.kt`（223–228 行 `sanitizeFileSlug` `.take(40)` → `takeSafe`）、`app` 内 `NativeEpubScreen.kt` 的 `.take(80)` / `.take(120)` 展示前缀（留到 B5 改黄区文件时一并替换，避免现在重复打开黄区文件）。
- **测试门槛**：`./gradlew :engine:feature:test :engine:annotate:test :engine:toc:test :engine:pdf:test :feature:tts:test` + `./gradlew -Ptarget=native :app:testNativeHostDebugUnitTest`。注意 `PdfSearchEngine` / `SearchIndex` 测试若已有测试类直接追加新用例方法（新增测试方法不碰别人已改断言）。

### [ ] B2-5 书架书脊竖排按字素簇拆行（防书名的 Ext B 被拆成两行）

- **背景（当前工作区精确位置已核实）**：
  - `app/.../shell/shelf/SpineShelfView.kt:241-258` 与 `274-276` 两处都是 `text = cleanTitle.toList().joinToString("\n")`；其中封面纸签分支 `maxLines = cleanTitle.length`。
  - `SpineShelfLogic.kt:313` `cleanSpineTitle(rawTitle, maxChars)` 内部尾部（328 行之后，改前读完整个函数）有按 `maxChars` 截断逻辑。
- **改法（CLEAN 文件）**：
  - `SpineShelfLogic.cleanSpineTitle` 的截断改 `Utf16Clusters.takeSafe(...)`（若实现是按 `take(maxChars)` 截断，替换为按字符簇个数上限截断：`Utf16Clusters.splitClusters(s).take(maxChars).joinToString("")`）；
  - `SpineShelfView.kt` 两处：`val titleLines = Utf16Clusters.splitClusters(cleanTitle)`，`text = titleLines.joinToString("\n")`，两处 `maxLines` 都设为 `titleLines.size`（原 `cleanTitle.length` 在代理对时等于码元数不准，统一用 `titleLines.size`）。
- **测试**：`app/src/test/java/com/koodoreader/reader/shell/shelf/SpineShelfLogicTest.kt` 已存在，新增独立测试方法（或新增 `SpineShelfRareTitleTest.kt` 测 `SpineShelfLogic.cleanSpineTitle` + `Utf16Clusters.splitClusters`）：含 2 个 Ext B 与 1 个 BMP 的书名截到 `maxChars = 3` 应得 3 个完整字，`joinToString("\n")` 按 `\n` split 后恰好 3 行、每行 `hasOnlyWellFormedSurrogates` 为 true。

---

## 5. 批次 B3 任务卡（自绘轨测量/绘制一致性 + Typeface 链修正）

> **核心策略（重要设计决策）**：P0 **不推翻** `engine/layout` 的 `TextMeasurer` 接口与 `LayoutEngine` 字距/两端对齐契约（该契约要求 `width(text) == prefixWidth(text, len)`、单调非降、`n` 个单位成本为 `n*advance + (n-1)*ls`）。我们把「最小测量/绘制单位」从错误的 **UTF-16 `Char`（半个码元）** 改为正确的 **字素簇（cluster）**，并让回退通过 **Typeface 自身的 Minikin FontCollection 系统链**完成（修掉默认接黑体链的问题），这样整行绘制由 Minikin 原生处理字体回退，测量由 `Paint.getTextRunAdvances` 原生 shaped 结果给出，两者严格一致。多自定义字库串联（`CustomFallbackBuilder`）留 P1 组链内核接入，接口在这里预留。

### [ ] B3-1 `TextMeasurer` 增加批量前缀填充接口，`MemoizingTextMeasurer` 按 cluster 填充

- **文件（均 CLEAN）**：
  - `engine/layout/.../TextMeasurer.kt`
  - `engine/layout/.../MemoizingTextMeasurer.kt`（66–75 行循环）
- **接口扩展（带默认实现，现有 JVM 假 measurer 无需被迫改签名）**：
  ```kotlin
  /**
   * Optional fast path: fill `outPrefix[0..text.length]` with prefix widths of `text`
   * for the given font size and letter spacing. Must agree with
   * `prefixWidth(text, i, fontSizePx, letterSpacingPx)` at cluster boundaries and be
   * monotonically non-decreasing. Return false to let the caller use the per-cluster fallback.
   */
  fun fillPrefixWidths(text: String, fontSizePx: Float, letterSpacingPx: Float, outPrefix: FloatArray): Boolean = false
  ```
  （`MonoSpaced`/`Table` 测试 measurer 不需要实现它，走默认 false 分支。）
- **`MemoizingTextMeasurer` 改造**：
  - `prefixWidth` 中 `upTo < end` 需要扩充缓存时：
    - 先 `val batch = FloatArray(text.length + 1)`；若 `inner.fillPrefixWidths(t, fontSizePx, letterSpacingPx, batch)` 返回 true：直接 `batch.copyInto(prefix, 0, 0, end + 1)`（`prefix` 尺寸保证 `t.length + 1`），把 `upTo` 设为 `end`（或一次填满全串 `t.length` 更省事——`prefixWidth` 之后任意 `e <= t.length` 直接命中数组，`upTo = t.length`；记住当 `t !== text`（引用不同）或参数变了必须重填，保持现有 58 行判断逻辑）；
    - 否则（默认 false 分支，供纯 JVM 测试 measurer）走 **cluster 级回退循环**：从 `i = upTo` 开始，按 `nextClusterEnd(t, i)` 取完整字素簇 `[i, next)`：
      - `wCluster = inner.width(t.substring(i, next), fontSizePx, 0f)`；
      - 把 `wCluster` 记在簇首下标，簇内其余 UTF-16 位置宽度记 0（或按位置线性分摊使 `prefix` 严格单调非降——推荐线性分摊 `wCluster * (k - i) / (next - i)`，这样非边界查询也平滑且 `prefix` 严格单调）；
      - `letterSpacingPx` **只在簇与簇之间加一次**（即对 cluster 起点 `i`（`i > 0`）加 `ls`，簇内部码元前不加 `ls`）；
      - 更新 `prefix[k+1] = prefix[k] + advanceAt(k)`，`upTo` 推进到 `next`（注意若本次请求 `end` 落在某 cluster 内部，也按完整 cluster 计算填充至 `next`，返回时 `prefix[end]` 已是插值，不破坏后续缓存一致性）。
- **单测（`:engine:layout:test`）**：
  - 自定义一个实现 `fillPrefixWidths` 的 fake measurer，验证 memo 调它且结果与逐次 `prefixWidth` 在 cluster 边界一致；
  - 默认 false 分支：用记录调用参数的 fake inner measurer（检查传入 `inner.width` 的字符串**永远不包含半个代理对**，传入的字簇总是完整 `String`）验证 `MemoizingTextMeasurer` 不再传 `substring(i, i+1)` 半字；并验证在 `start`、`end` 都是 cluster 边界时，`prefixWidth(end) - prefixWidth(start)` 满足 `(m个簇总advance) + (m-1)*ls`（`m` 为 `[start,end)` 内簇数，与 `LayoutEngine.sliceWidth` 的 `raw - ls` 公式一致）。

### [ ] B3-2 `AndroidTextMeasurer` 用 `getTextRunAdvances` 实现整串 shaped 前缀宽度（真机仪器测试验证）

- **文件（CLEAN）**：`app/src/main/java/com/koodoreader/reader/epubhost/AndroidTextMeasurer.kt`
- **改造要点**：
  - 移除 `fallback.resolveChar(text[i], family)` 逐字换字体逻辑（字体回退交给 `family` Typeface 自带的 FontCollection 链，见 B3-3；P1 换自定义多字库链时 `family` 直接换成组装好的链 Typeface，这里一行都不用改！）。
  - `paints` 缓存 key 保留 `(fontSizePx, typeface)`（在单一后台排版线程使用；文档注明非线程安全，不要跨线程共享实例——或者加 `synchronized(paints)` 防御 `NativeEpubScreen` 复用实例时的并发，加锁开销在 `HashMap` 级可忽略）。
  - 统一 density 口径（见 B3-4 决定唯一职责方）：`paint.textSize` 与绘制 `Paint.textSize` **必须是同一个物理 px 值**，不再一处乘 density 一处不乘。
  - `letterSpacing` 处理：为了与 `TextMeasurer` 契约「每 cluster 间加一次 `letterSpacingPx`」及 `TextLineRenderer` 的 cluster 级推进完全一致，`paint.letterSpacing = 0f` 保持 0，字距由下面统一的 cluster advance 累加模型处理。
  - `fillPrefixWidths(text, fontSizePx, letterSpacingPx, outPrefix)` 实现（Android 侧重写）：
    ```kotlin
    if (text.isEmpty()) { outPrefix[0] = 0f; return true }
    val p = paint(fontSizePx, family)
    val n = text.length
    val rawAdv = FloatArray(n + 8)
    val clusters = IntArray(n + 8)
    // Paint.getTextRunAdvances 返回实际写入的 glyph/cluster entry 数 count（<= n），
    // 第 k 项对应 UTF-16 起始位置 clusters[k]，宽度为 rawAdv[k]（API 23+ 可用）。
    val count = p.getTextRunAdvances(text, 0, n, 0, n, Paint.TEXT_RUN_FLAG_NONE, rawAdv, clusters)
    // 按 clusters[k] 把宽度聚合到每个 cluster 的起点区间；同一 cluster 只会有一个 entry 或连续 glyph，
    // 简化稳健做法：以返回的 clusters[k] 升序位置为节点累加总 advance，建立「位置 -> 累计 shaped advance」节点表，
    // 再对每个 UTF-16 下标 i 在其相邻节点区间线性插值，最后给 cluster 起点附加簇间 letterSpacingPx（i>0 且 i 为 cluster 起点时加一次 ls）。
    ```
    - **实现时必须核对的两条 AOSP 语义**（写进代码注释防误读）：
      1. 返回值 `count` 是有效 entry 个数，**只读 `[0, count)`**，`clusters[k]` 是第 `k` 项 advance 对应的 UTF-16 偏移（不等于 `k`）；
      2. 若 `clusters` 中出现代理对中间下标或重复值，做去重排序合并累加保证节点表按偏移升序；末尾保证节点 `(n, 总 advance)`，对 `i` 在相邻节点 `(x0, w0)` 与 `(x1, w1)` 间线性插值，保证 `outPrefix` 严格非降且 `outPrefix[n] == 总 advance + (簇数-1)*ls`（注意 `measureText` 本身不含 letterSpacing，因为 `paint.letterSpacing = 0f`）。把最后附加的 letterSpacing 写成显式后处理循环：先插值出纯 advance 前缀 `advPrefix[i]`，再从 `i=1` 起若 `i` 是 cluster 起点则累加 `ls` 到后续所有前缀（一次性差分数组或一次顺序扫描完成，O(n)）。
  - `width(text, ...)`、`prefixWidth(text, endExclusive, ...)`、`lineHeightPx`、`ascentPx` 走同一 `paint(fontSizePx)` 配置（`lineHeightPx` / `ascentPx` 固定用主字体 metrics，避免个别高回退字体撑大行距）。
- **测试**：本地 JVM 不测 `Paint`（铁律）；放仪器测试 / 真机探针（B6-2 统一写）验证：`getTextRunAdvances` 聚合出的 `fillPrefixWidths` 与 `paint.measureText(text, 0, e)`（在 `letterSpacing` 由 paint 原生设置的等价性用两组公式比对误差 < 1px）以及绘制后字形位置匹配。

### [ ] B3-3 `FontManager` 类型字体加载链修正（黄区，最小 hunk）+ `FontFallbackResolver` 兼容收口

- **文件**：`app/.../shell/FontManager.kt`（**M 黄区**：当前未提交改动是在导入/删除时清 `lru`，保留它们！）与 `app/.../shell/FontFallbackResolver.kt`（CLEAN）。
- **`FontManager` 改法（先 `git diff FontManager.kt` 确认在途 diff，只改以下目标函数）**：
  1. 缓存键防陈旧：`typefaceForFile(file: File, ttcIndex: Int = 0, genericFallback: String = "serif")` 内部 LRU key 从单 `file.absolutePath` 改为包含文件指纹的字符串 `"${file.absolutePath}|${file.length()}|${file.lastModified()}|$ttcIndex|$genericFallback"`（文件内容被外部途径覆盖后自动加载新 Typeface，不再吃旧缓存）；LRU 仍在 `synchronized(lru)` 下读写。
  2. 系统链从「永远 sans-serif 黑体」改为「按书体风格 serif / sans-serif」：
     - API 26+ 用 `Typeface.Builder(file).setTtcIndex(ttcIndex).setFallback(genericFallback).build()`（传 null 不调用 setFallback，返回 null 走兜底 try/catch）；注意 `setFallback` 传 `"serif"` 或 `"sans-serif"`，不传 null（传 null 会使 `build()` 返回 null —— javadoc 已核实 `setFallback(null)` 语义是 build 失败兜底名，若为 null 且出错返回 null，非空字符串 `"serif"` 正常构建）。
     - 内置霞鹜文楷（`bundled:lxgw_wenkai_lite`）与 generic `"serif"` 传 `"serif"`；`inter` 或 generic `"sans-serif"` 传 `"sans-serif"`；自定义导入字体默认给 `"serif"`（阅读正文常用宋/楷/衬线）并允许参数覆盖。
  3. **停止把系统 `.ttc` 整份复制进私有目录**：`fontFileFor`（当前 148–168 行）对 `/system/fonts` 文件直接返回 `File("/system/fonts", ...)`（可读，不复制）；新增 `typefaceForSystemFile(file: File, ttcIndex: Int = 0, genericFallback: String = ...)` 用 `Typeface.Builder(file).setTtcIndex(ttcIndex).setFallback(genericFallback)` 加载，不再默认复制且 TTC 支持指定 index（P0 UI 若来不及做 TTC face 选择弹窗，至少按 `zh` locale 智能选择常见 SC index：对 `NotoSansCJK`/`NotoSerifCJK` TTC 的常规 face 顺序 SC 通常是 index 2（JP=0, KR=1, SC=2, TC=3, HK=4）——**不同 ROM 顺序可能不同，不要硬编码猜 index**；P0 保守做法：TTC 维持 index 0 但**加参数支持传入 ttcIndex**，用户 TTC 导入与 face 选择弹窗放 P1 一次性做完整并读取 `name` 表 face 名展示，避免 P0 硬编码错误 index 把 SC 用户切成日文 glyph）。
     - **更正说明**：经此核对，P0 范围对 TTC 的处理收敛为「代码接口支持 `ttcIndex` 参数、系统 ttc 不再整份复制进 filesDir」，「导入 .ttc + 弹窗列出 face 名供选择 + 按 `name` 表 SC/TC/JP 推荐」明确挪到 P1 字体管理增强，不在 P0 靠猜 index 引入新错字。这比原草案更稳。
  4. `typefaceFor` 对 `GENERIC_CSS` 分支（当前 129–134 行）目前固定 `Typeface.create(key, Typeface.NORMAL)`，保留即可（`serif`/`sans-serif`/`monospace` 各自系统链正确）。
- **`FontFallbackResolver.kt` 兼容收口**：
  - 自绘轨测量/绘制在 B3-2 / B3-4 后不再调用 `resolveChar(ch: Char, ...)`。
  - 为兼容其他潜在外部引用（先 grep 全仓 `resolveChar|SystemFallbackResolver` 确认调用方仅剩 `AndroidTextMeasurer`、`TextLineRenderer` 与构造处），可以把旧逐 Char 方法标记 `@Deprecated` 或直接重构为 `resolveText(text: CharSequence, primary: Typeface?, genericFallback: String = "serif"): Typeface`（整串探测：只对完整码位/cluster 遍历，且 `probe` 加 `synchronized(probe)` 或改为 `ThreadLocal.withInitial { Paint(...) }` 防跨线程竞态；修 `primary.hashCode()` 碰撞 key 改用 `Pair<Typeface, Int>` 对象 key）。若确认全仓无外部调用方，最干净是**简化或移除 `SystemFallbackResolver` 在自绘行绘制链上的逐字介入**（`NativeTextReaderScreen` 传 `fallback = null` 或传新的轻量类型工厂），让 `TextLineRenderer` 走整行/字素簇级原生 FontCollection 回退——消除逐字探测开销和假阴性来源。

### [ ] B3-4 自绘测量与绘制字号 px 统一、移除二次 fontScale、统一渲染出口

- **背景（已核实的 3 处错位）**：
  - `AndroidTextMeasurer.kt:75` 设 `textSize = fontSizePx * density`，`lineHeightPx`/`ascentPx` 也用乘了 density 的 paint；
  - 绘制端 `TextLayoutDraw.kt:102`（`textSize = line.fontSizePx`）与 `NativeEpubScreen.kt` 自绘 paint（grep `line.fontSizePx` 定位）设的是未乘 density 的 `line.fontSizePx`；
  - `TextReaderViewModel.kt:160` `fontSizePx = layoutOptions.fontSizePx * fontScaleInternal`，而 `layoutOptions.fontSizePx` 本身已含 `state.fontScale`（`NativeTextReaderScreen` 又把 `features.fontScale` 传进 `setFontScale`）。
- **统一口径决策（清晰无歧义）**：规定 **`LayoutTokens.fontSizePx` 与 `LayoutLine.fontSizePx` 一律为「物理像素 px」（已经乘过 density）**，`TextMeasurer` 与绘制 `Paint.textSize` 都**直接赋 `fontSizePx`，谁都不再乘 density**：
  - 在会话构造/参数装配的单点（`NativeTextSession` 或 `PagedDocumentSession` 把 `LayoutTokens` 的 `fontSizePx` 交给 `LayoutEngine` 的位置，以及 `TextReaderViewModel` 的 `layoutOptions` 构造处）一次性完成 `sp 值 × density` 的换算，并删掉 `TextReaderViewModel.kt:160` 的二次 `fontScaleInternal` 相乘（`fontScaleInternal` 字段若还服务字号调节 UI 预览保留，但排版参数只应用一次缩放）；
  - 修改前先 Read `NativeTextSession.kt:32-53`、`PagedDocumentSession.kt:255-280`、`ReaderTypography.kt:109-115`、`TextReaderViewModel.kt:145-170` 确认 `fontSizePx` 的真实上游来源，如果上游某条路径传进来的本来就是 px（而不是 sp），则统一规则写为「`LayoutLine.fontSizePx` 是 px，各 session 构造处显式换算一次并注释写明」——**验收标准不依赖上游假设：测量 paint 的 `textSize` 与绘制 paint 的 `textSize` 在仪器测试中断言完全相等**。
- **绘制端统一（`TextLineRenderer.kt` + `TextLayoutDraw.kt` + `NativeTextReaderScreen.kt`）**：
  1. `TextLineRenderer.drawLine`（保留函数签名或移除未用 `fallback` 参数时同步改调用方——**为最小化对 `NativeEpubScreen` 黄区的签名破坏，保留 `fallback` 参数但标记 `@Deprecated` 忽略或仅在非 null 时走兼容分支，推荐改为不使用逐字 fallback**）：
     - `paint` 进函数时不改其 `typeface`（`family` 已带系统回退链），不再 `new Paint(paint)` 每行分配；
     - **快路径**：`letterSpacingPx == 0f && stretchPx == 0f` → `canvas.drawText(text, x, baselineY, paint)` 一次画整行（kerning、连字、字体内部回退、IVS 全部原生保留）；
     - **字距/两端对齐拉伸路径**（`letterSpacingPx != 0f || stretchPx != 0f`）：用与 B3-2 测量端**同一个内部工具函数**（可提取一个纯 Android 的 `ShapedClusterAdvances` 工具对象放在 `app/.../reader/ClusterAdvances.kt`，同时被 `AndroidTextMeasurer` 和 `TextLineRenderer` 调用，保证测量和绘制走的是同一行代码，而非两份相似算法！）得到 cluster 区间与各自 advance：
       - 遍历 cluster `[cs, ce)`，`drawPaint` 设 `letterSpacing = 0f`，画 `canvas.drawText(text, cs, ce, cursor, baselineY, paint)`（用 `Canvas.drawText(String, start, end, x, y, paint)` 避免 `substring` 分配——注意 `drawText(String, int, int, ...)` 会对 `[start,end)` 子串成形但上下文 context 只给子串；IVS 在 `[cs,ce)` 内完整，安全）；
       - `cursor` 累加该 cluster 的 `advance`（取自 `getTextRunAdvances` 聚合值，与 B3-2 `outPrefix[ce]-outPrefix[cs]` 同源）+ 下一个 cluster 前的 `letterSpacingPx` + 间隙 `perGapStretch`（`wordGaps > 0` 时按该 cluster 是否空白 gap 分配；否则 `ideographGaps > 0` 时按当前 cluster 基 codePoint 与下一个 cluster 基 codePoint 是否都 `isCjkBreakable` 分配——与 `countIdeographGaps` 新逻辑一致）；
       - 测出末端 `cursor` 与测量端 `line.width` 的差异在仪器测试中断言 `< 1.0px`（舍入误差内）。
  2. `TextLayoutDraw.kt`（`paints` cache）：key 目前只按 `textSize`，若同一 `textSize` 下有不同 typeface 会串 paint（当前 `paintFor(textSize)` 后在外面 `.apply { this.typeface = typeface }` 覆写所以可以，但顺手确认 `color` 等字段每次设置；`textSize` 统一后用 `line.fontSizePx` 不再重复换算）。
  3. `NativeTextReaderScreen.kt`（CLEAN）与 `NativeEpubScreen.kt`（**黄区**，仅改自绘相关小片段）：
     - `NativeTextReaderScreen.kt:108` 附近构建 `fallbackResolver` 与 `AndroidTextMeasurer` 处：统一传一个共享的 `readerTypeface`（来自 B3-3 修正后的 `FontManager.typefaceFor`）与统一 `density` px 口径，不再把逐字 `SystemFallbackResolver` 塞进测量器；选区测量 `selectionMeasurePaint`（在 `TextPageView.kt:105` / `TextScrollView.kt:135` 或 `NativeEpubScreen` 的 `lineMeasure`，grep `selectionMeasurePaint` / `lineMeasure` 定位）设置与正文**相同的 `typeface` 与 `textSize = line.fontSizePx`**，不再用默认 typeface 测整行。
     - `NativeEpubScreen.kt` 翻页旧页 `drawLayoutLine`（grep `drawLayoutLine` 定位，原在 3070 行附近）调用补上与新页相同的 `typeface`、`color` 与 `textSize`，不再漏传导致旧页变黑字默认字体。
     - `NativeEpubScreen.kt` bionic 分支（grep `BionicReading.split` 定位）：对 `run.text` 画的时候用同一个配置了 `typeface` 和 `textSize = line.fontSizePx` 的 `paint`，并把 `x` 的推进从裸 `measureText(run.text)` 改为包含 `letterSpacingPx` 间隙（或在 bionic 开关开启时也走统一 `TextLineRenderer` 并只对 emphasized 区间加画 fakeBold——P0 稳妥最小改法：bionic 分支每个 run 绘制完推进 `x += paint.measureText(run.text) + run.codePointCount 对应字距补偿`，并与测量端 bionic 宽度口径核对；若发现测量端 bionic 根本没加粗宽度，记录为独立注释并在测试里断言开启 bionic 时行不越界，P1 再精修 bionic 度量）。
- **测试**：`compileNativeHostDebugKotlin` 绿 + B6 自绘一致性仪器测试。

---

## 6. 批次 B4 任务卡（Web JS：UTF-16 边界安全，绿区为主）

### [ ] B4-1 新建纯函数模块 `text-boundaries.mjs`（零 DOM 依赖，Node 可直接单测）

- **文件（新增，绿区）**：`app/src/main/assets/foliate/text-boundaries.mjs`（纯 ESM，不 import 任何浏览器/foliate 模块，这样 Node 直接 `import()` 单测无环境负担）
- **导出函数**：
  - `isVariationSelectorCodePoint(cp)`：`0xFE00..0xFE0F || 0xE0100..0xE01EF`
  - `isIdeographicCodePoint(cp)`：优先 `IDEographic_RE = /\p{Ideographic}/u.test(String.fromCodePoint(cp))`（预编译正则常量避免每次新建），捕获异常时回退手写区间；
  - `snapToClusterStart(text, index)`：与 B1 `Utf16Clusters.snapToClusterStart` **完全相同的规则**（先用 `text.codePointAt`/`charCodeAt` 判代理对把 index 对齐到 codePoint 起点；若当前位置是 VS 则往前找基 codePoint；注意 JS `for...of` 或 `codePointAt` 取 cp 时 `String.fromCodePoint(cp)` 判 `\p{M}` 组合符）；
  - `nextClusterEnd(text, index)`、`takeSafe(text, maxCodeUnits)`、`sliceSafe(text, start, end)`；
  - `snapUtf16OffsetForCfi(text, offset)`：专门给 CFI/可见范围端点用——若 `offset` 落在高、低代理之间（`charCodeAt(offset-1)` 高代理且 `charCodeAt(offset)` 低代理），**吸附到代理对结束位置 `offset + 1`**（保证可见范围不把当前页第一个字切掉一半），其它情况直接返回原 `offset`（不吸附 VS，避免改变正常 CFI 偏移，CFI 层只需保证不切代理对即可）。这个函数把「选词/排版内部用 cluster 原子」与「CFI 偏移只做代理对完整性保护」区分清楚，避免 CFI 精度被不必要的 VS 吸附改变。
  - `appendFallbackFamilies(fontFamilyValue, fallbackFamilies, genericTail)`：纯字符串解析 CSS `font-family` 逗号列表（按单/双引号状态 split，处理转义 `\"`），若列表尾部已含 generic `serif/sans-serif/monospace` 则把 fallback families 插到 generic 项**之前**，否则追加在末尾并补上 generic；family 去重；跳过含 `icon`/`fontawesome`/`material icons` 的列表。供 B5 `readest-style.mjs` 调用（`readest-style.mjs` 是 ES module 可以 import 它，Node 测试脚本也直接 import 它）。

- **测试（新增，绿区）**：`/e/open-source/koodo-reader/scripts/test-rare-char-js.js`（参照 `scripts/test-foliate-host.js` 的 `check`/`eq` 自包含计数结构，不引第三方测试框架），覆盖 `text-boundaries.mjs` 全部函数 + 后面 B5 的 `readest-style.mjs` 字体栈断言。运行：仓库根下用 v24 node 执行。

### [ ] B4-2 `paginator.js` / `epubcfi.js` / `search.js` 端点与摘要防切半（均 CLEAN 绿区）

- **`paginator.js`**（当前 423–454 行 `uncollapse` / `bisectNode` 附近，先 Read 最新片段）：
  - import `{ snapUtf16OffsetForCfi }` from `'./text-boundaries.mjs'`（先确认 `paginator.js` 所在目录与相对路径：它与 `engine.mjs` 同在 `assets/foliate/`，import `'./text-boundaries.mjs'`）；
  - `bisectNode` 回调构造 `makeRange(doc, node, start, end)` 前把 `start`/`end` 用 `snapUtf16OffsetForCfi(node.nodeValue, x)` 对齐到不切代理对的整数偏移；`uncollapse` 里的 `endOffset + 1` / `endOffset - 1` 同样对最终 offset 调用该函数（并确保 `setStart/setEnd` 不越界 `0..nodeValue.length`）。
- **`epubcfi.js`**（当前 325–353 行 `toRange` 附近）：
  - `toRange` 在 `range.setStart(node, offset)` / `setEnd` 之前，如果 `node.nodeType === Node.TEXT_NODE`（或用 `node.nodeValue != null` 判断不依赖全局 `Node` 常量，方便非浏览器测试）且 `typeof node.nodeValue === 'string'`，对 `offset` 调 `snapUtf16OffsetForCfi(node.nodeValue, offset)` 保护外部/跨引擎传来的 CFI 不落在代理对中间（正常偏移不变）。
- **`search.js`**（当前 35–36、195–196 行）：
  - `trimmedStart.slice(-CONTEXT_LENGTH)` 改为取后半段且起点用 `sliceSafe`（保证左端不在低代理前）；`trimmedEnd.slice(0, CONTEXT_LENGTH)` 改为 `takeSafe(trimmedEnd, CONTEXT_LENGTH)`；`match` 本身切片保持原精确 Range 区间不动。
  - `regexSearch`（153–182 行）零宽回退 `re.lastIndex = m.index + 1`：若 `m.index + 1` 落在代理对中间则改为 `m.index + 2`（复用 `text-boundaries.mjs` 的一个简单 next-codePoint 位置小工具，防止用户正则零宽匹配时 `exec` 在代理中间乱跳）。
- **测试**：在 `scripts/test-rare-char-js.js` 中用最小 fake DOM（实现 `nodeValue`、`startOffset`、`setStart/setEnd` 记录对象的纯 JS 对象，不依赖 jsdom）或直接单测 `text-boundaries` 应用到这些场景的逻辑；如 `epubcfi.js` 可在 Node 直接 import，直接用最小 fake `document` 对象跑 `CFI.toRange` 断言 setStart/setEnd 收到的是对齐后的偏移。

### [ ] B4-3 `engine.mjs` 长按选词与重锚定安全（黄区，仅最小 2–3 处 hunk）

- **文件**：`app/src/main/assets/foliate/engine.mjs`（**M 黄区**：先 `git diff` 并 grep 定位函数当前行，原报告位置 `wordRangeAtPoint` 在 161–188 行，当前 `isCjk` 在 170 行左右；重锚定 `MAX_REANCHOR_CHARS` 相关用 grep 找 `slice(0, MAX_REANCHOR_CHARS)` 或 `80`）
- **改法（最小替换）**：
  1. `wordRangeAtPoint`（按函数名 grep 定位，替换函数体内选词区间计算部分）：
     - import `{ isIdeographicCodePoint, snapToClusterStart, nextClusterEnd }` from `'./text-boundaries.mjs'`（把 import 加在文件顶部已有 import 附近，不动其它 import）；
     - `pos` 夹紧到 `0..text.length` 后：`let a = snapToClusterStart(text, pos)`；若 `pos === text.length` 取末尾前一个 cluster；若点击位置落在某字右边界习惯归右还是归左——保持简单：先取 `[a, nextClusterEnd(text, a))`，若该位置不是 CJK 字再退看前一个 cluster（保持原有点击在字符后半侧选该字的直觉）；
     - 把 `isCjk(ch)` 改为接收完整 codePoint 字符串并判 `isIdeographicCodePoint(ch.codePointAt(0)) || /[\u3040-\u30FF\uAC00-\uD7A3]/.test(ch)`（假名/Hangul 兼容保留）；`isWord(ch)` 改为 `ch != null && /[\p{L}\p{N}_]/u.test(ch)`（带 `u` 标志后 `\p{L}` 对完整 codePoint 字符串里的辅助平面字母也能匹配！原代码 `text[pos]` 只取单码元导致 `/u` 也救不了代理对）；
     - 左右扫描拉丁词字符时用 `text.codePointAt(a - 1)`（前一个 codePoint 起点 `a = prevClusterStart`）与 `text.codePointAt(b)` 步进，不再 `a--`/`b++` 走单码元；
     - 最终 `r.setStart(node, a); r.setEnd(node, b)` 保证 `b - a` 落在完整字簇边界。
  2. 重锚定 needle `slice(0, MAX_REANCHOR_CHARS)`（按 grep 找到的位置）：改用 `takeSafe(query, MAX_REANCHOR_CHARS)` 替代裸 `query.slice(0, ...)`，保证正则 pattern 尾部不会带孤立高代理；`new RegExp(pattern)` 如无必要保持原有转义逻辑（不要改变匹配行为，只保证切片不切代理）。
- **测试**：
  - 在 `scripts/test-rare-char-js.js` 中对 `engine.mjs` 导出的选词入口（看 `engine.mjs` 是否 export `wordRangeAtPoint` 或挂在 bridge/导出对象上——先 grep `export` 看 `engine.mjs` 的导出结构，若未直接导出该内部函数，把核心纯逻辑抽成 `text-boundaries.mjs` 里的 `wordRangeOffsetsAt(text, pos)` 纯函数，`engine.mjs` 的 `wordRangeAtPoint` 只调它并 `setStart/setEnd`！这样 Node 直接测 `wordRangeOffsetsAt` 即可，不需要 fake DOM，且 `engine.mjs` 改动压缩到 5 行内——强烈推荐这个「逻辑进纯函数模块、DOM 壳子极简」的做法）；
  - 跑 `test-foliate-host.js` 原有 151+ 用例不回归。

---

## 7. 批次 B5 任务卡（黄区收口：Foliate 字体 HTTP 同源注入与字体栈）

> 涉及 6 个在途修改文件：`FontManager.kt`、`NativeEpubScreen.kt`、`ReadestViewSettings.kt`、`engine.mjs`、`readest-style.mjs`（`FoliateHostBridge.kt` 若不改它的方法签名就不必动它——本设计用 `NativeEpubScreen` 已有的 `assets`/`extraUserStylesheet` 通道，**可以不碰 `FoliateHostBridge.kt`**，把共享文件压到最少！）。每改一个先 `git diff` 确认在途修改点，只改目标函数。

### [ ] B5-1 `LocalAssetServer`（CLEAN）与 `ReaderAssetHost`（CLEAN）支持字体发布

- **`LocalAssetServer.kt`（CLEAN）**：
  - 给 `writeHeader` 增加默认参数 `cacheControl: String = "no-cache"`，把硬编码的 `"Cache-Control: no-cache\r\n"` 换成 `"Cache-Control: $cacheControl\r\n"`（避免同时出现两条 `Cache-Control` 头导致浏览器取值不确定）；
  - 在 `serveFile`（及必要时 `serveAsset` 不需要，字体都走 `extras` 文件）判断虚拟路径 `path.startsWith(FONT_PATH_PREFIX)`（`FONT_PATH_PREFIX = "__fonts__/"`，注意 `normalizePath`/`AssetPaths.normalize` 返回不带前导斜杠的路径，所以判断字符串常量 `"__fonts__/"`）时调用 `writeHeader(..., cacheControl = "public, max-age=86400, immutable", extra = ... + "Access-Control-Allow-Origin: *\r\n")`（206 与 200 两个分支都带上）；其余请求头行为完全不变。
- **`ReaderAssetHost.kt`（CLEAN）**：
  - 新增 `fun publishFont(file: File, uniqueId: String): String?` 与 `fun releaseFont(file: File, uniqueId: String)`：
    - 虚拟文件名必须全 ASCII 且防清洗碰撞：不要用 `ReaderFiles.virtualPath`（它会把非 ASCII 全替换成 `_` 导致两个中文名字体映射到同一路径互相覆盖）；直接构造 `val ext = file.extension.lowercase().ifBlank { "ttf" }; val safeId = uniqueId.replace(Regex("[^A-Za-z0-9_-]"), "_"); val virtualPath = "__fonts__/${safeId}.$ext"`，调 `srv.exposeFile(virtualPath, file)` 并返回 `"$baseUrl/$exposedPath"`（注意 `exposeFile` 返回值是 `normalizePath(path)` 的结果字符串——直接 `val key = srv.exposeFile(virtualPath, file); return "$baseUrl/$key"` 最准确，不自己再拼一遍斜杠）；
    - `releaseFont` 用相同规则算出 `virtualPath` 调 `server?.releaseExposed(virtualPath)`。或者更稳的写法让 `publishFont` 返回 `(url: String, virtualPath: String)` 或要求调用方保存 `virtualPath` 用于释放——设计为返回 `data class PublishedFont(val url: String, val virtualPath: String)` 并让 `releaseFont(virtualPath: String)` 直接释放，杜绝拼接不一致。
  - 若不想给 `ReaderAssetHost` 加 data class 也可以返回 `String` URL 并另加 `releaseExposedPath(path)`，选一种简单清晰的即可。
- **测试**：`LocalAssetServer` 依赖 Android `AssetManager` 不能在纯 JVM 测，但 `writeHeader` 的格式与 `__fonts__` 分支逻辑若抽成纯函数 `internal fun fontHeadersExtra()` 可单测；也可在 `androidTest` 或真机 Foliate 冒烟中直接 HTTP GET 该 URL 验证 200 与 MIME。

### [ ] B5-2 `FontManager.foliateFontDeclaration` 改用同源 HTTP URL（黄区最小改）

- **文件**：`app/.../shell/FontManager.kt`（黄区，先 grep 当前 `fun foliateFontDeclaration` 行号）
- **现状（已核实）**：拼 `file://${file.absolutePath}` 作为 `src:url(...)`，并输出 `body, p { font-family: '$family', serif !important; }`。
- **改法**：
  - 新增重载（保留旧签名委托以免破坏 `ReadestViewSettingsTest` 等既有测试编译——先看现有 `app/src/test/.../ReadestViewSettingsTest.kt` 是否直接测 `foliateFontDeclaration`，grep 确认）：
    `fun foliateFontDeclaration(context: Context, fontKey: String?, assetHost: ReaderAssetHost): FoliateFont?`
  - 逻辑：
    - `key = fontKey?.takeIf { it.isNotBlank() } ?: return null`；`GENERIC_CSS`（`serif`/`sans-serif` 等 generic key）不需要生成 `@font-face` 文件 URL，直接返回基于 generic 的 CSS 变量声明或 `null`（返回 null 让 `readest-style` 的 `defaultFont` 走 generic 处理即可）；
    - 解析文件：自定义/内置字体走现有 `fontFileFor`；系统字体文件若要支持则复用修正后的加载解析（非 TTC 可直接 HTTP 发 `.ttf/.otf` 文件——WebView Chromium 本身支持 ttf/otf；`.ttc` 容器在浏览器 `@font-face` 中不支持！所以若文件后缀为 `.ttc`，WebView 不生成该字体的 `@font-face` URL，返回 generic 提示或跳过并回退系统链，在 KDoc 写明「浏览器 CSS 不支持 TTC 集合文件，P1 如需系统 ttc 内嵌再用 FontFace 提取或提示选其它字体」——这是真实浏览器约束，任务卡提前堵住）；
    - 通过 `assetHost.publishFont(file, uniqueId = key.hashCode().toUInt().toString(16))` 得到同源 HTTP URL，返回对象里附带 `virtualPath`（扩展 `FoliateFont` data class 增加带默认值的 `val virtualPath: String? = null` 字段，向后兼容旧构造调用）；
    - `family = "koodo_font_" + (key.hashCode().toUInt().toString(16))`（固定合法 ASCII 以字母开头，双引号包裹）；
    - 生成 CSS（**不写 `body, p !important` 暴力规则**，改为 CSS 变量 + 正文继承变量，让 `readest-style` 字体栈机制来消费）：
      ```css
      @font-face { font-family: "<family>"; src: url("<同源httpUrl>") format("<opentype或truetype，按扩展名>"); font-weight: 400; font-style: normal; font-display: block; }
      :root { --koodo-user-font: "<family>"; }
      ```
      （CSS 自定义属性 `--koodo-user-font` 放 `:root`；`readest-style.mjs` 读取 `defaultFont` 时把该 family 直接编进 `--serif`/`--sans-serif` 列表首项——见 B5-4，这样正文所有经 `var(--serif)`/`var(--sans-serif)` 的元素以及 `:where(html)` 默认继承都会用上它，不再出现只有 `p` 换字体、`h1`/`div` 没换的分裂问题。）
    - 失败兜底：若 `assetHost.available == false`（服务器未启动），返回 `null` 不输出失效 `file://`，由阅读器正常走系统字体（不白屏）。

### [ ] B5-3 `NativeEpubScreen` 传入 `assets` 并管理字体映射释放（黄区最小改）

- **文件**：`app/.../epubhost/NativeEpubScreen.kt`（黄区，先 grep `foliateFontDeclaration` 当前行，在 2316 附近已偏移，重定位）
- **现状**：`val foliateFontDecl = remember(context, features.fontKey) { FontManager.foliateFontDeclaration(context, features.fontKey) }`。
- **改法**：
  - `remember(context, features.fontKey, assets.baseUrl, assets.available)` 中调 `FontManager.foliateFontDeclaration(context, features.fontKey, assets)`（`assets` 即页面已有的 `ReaderAssetHost` 实例，前面已核实 `FoliateHostBridge` 就是拿 `assets.baseUrl` 构造的）；
  - 加 `DisposableEffect(features.fontKey, assets.baseUrl)` 在 `onDispose` 时释放上一个 `foliateFontDecl?.virtualPath`（注意顺序：`DisposableEffect` 在 key 变化时先 dispose 旧的再重组新的，使用一个 `rememberUpdatedState` 或记录当前已发布 `virtualPath` 的 ref 防止新键刚发的新映射被旧 dispose 误删——**因为 `uniqueId` 只按 `fontKey` 哈希，切换 `fontKey` 时新旧 key 不同不会互删；但同 key 因端口/baseUrl 变化重 publish 时 `onDispose` 若在 recomposition 新 effect 执行后才跑可能把新映射删掉**！Compose 的 `DisposableEffect` 规则是「先执行新 effect 前还是先清理旧 effect？」——Compose 是 `onDispose` 先于新 effect 执行（`RememberObserver` 的 `onForgotten` 在新观察者 `onRemembered` 之后但 effect 重启是先 dispose 旧再 launch 新，为稳妥避免任何时序歧义，用 `SideEffect` + 保存 `lastPublishedRef` 手动 diff 释放：当 `lastPublishedRef.value != currentVirtualPath` 时释放旧 path 再更新 ref，退出 Composable 时用 `DisposableEffect(Unit)` 只释放 ref 当前保存的最新 path）。把这段防误删逻辑明确写进代码注释。

### [ ] B5-4 `readest-style.mjs` 字体栈修正 + `engine.mjs` 传参与 `overrideFont`/`disableAuthorCss` 协同（黄区）

- **文件**：`readest-style.mjs`（黄区 M）、`engine.mjs`（黄区 M，若前面 B4-3 已动过它就是本轮第 3 处小改）、`ReadestViewSettings.kt`（黄区 M，检查是否需传 `genericRole`）。
- **现状核实（之前已定位）**：
  - `readest-style.mjs` `buildFontFamilyLists`（57–85 行）：serif 列表里 `Georgia` 重复；sans 列表把 `defaultCJKFont`（配的是 `'Noto Serif CJK SC'` 衬线！）塞到第二项导致 sans 正文可能混宋体；`getFontStyles` 只判断 `defaultFont.toLowerCase() === "serif"`，选具体字体 family（如 `koodo_font_...`）时走 `--sans-serif` 变量（不含用户选的 family）；`monospace` 不进 `--monospace`；`engine.mjs` 两处 `overrideFont: false` 硬编码（当前 1062、1349 行）。
  - `engine.mjs` 默认参数硬编码 `serifFont: 'Georgia', sansSerifFont: 'Arial', monospaceFont: 'Consolas', defaultCJKFont: 'Noto Serif CJK SC'`（当前 920–929、1058、1345 附近两处对象字面量）。
  - `disableAuthorCss` 在 `engine.mjs` 里**已有独立机制**（当前 946、985、1259–1260、1306 行）：开启后 `stripAuthorStyles(detail.doc)` 直接剥掉书内样式表——此时书内元素的自定义 `font-family` 已不存在，正文会继承 `:where(html)` 的 `font-family: var(--serif 或 --sans-serif)`。
- **改法**：
  1. **`readest-style.mjs`**：
     - 新增导出的纯函数 `computeFontFamilyVars({ serifFont, sansSerifFont, monospaceFont, defaultCJKFont, defaultFont, cjkSansFont })`（放在 `readest-style.mjs` 顶层并 export，供 Node 直接单测），返回 `{ serif: '...', sansSerif: '...', monospace: '...' }` 字符串，规则：
       - 若 `defaultFont` 是具体自定义 family 名（非 `serif`/`sans-serif`/`monospace` generic 关键词，大小写 trim 比较）：根据 `serifFont`/`sansSerifFont` 槽位（或判断 `defaultFont` 与 `serifFont` 相等则进 serif 链、相等 sansSerifFont 则进 sans 链，都不等则同时加到两者首位——简单稳妥：同时插到 `serif` 链首和 `sansSerif` 链首的合适位置，由 `html` 上选用哪个变量决定哪个生效，这样无论选中字体被分到哪个槽，对应正文字体栈首项都是用户选的字体！）：
         `serif` = `quoteList([customFont, serifFont, defaultCJKFont, ...CJK_SERIF_FONTS, generic? no, 'Noto Serif CJK SC', 'serif'])`，末尾保留 `'serif'` 通用关键字（`readest-style` 下游会在列表外再拼 `serif` generic，注意 `quote` 函数若把 `'serif'` 也包上双引号变成 `"serif"` 就成字体名了！检查 `readest-style.mjs` 的 `quote` 辅助函数——原代码 L60 附近 `quote` 是只给非 generic 加引号还是全部加引号，改前 Read 确认，保证末尾 generic 保持**不带引号的裸关键字**）；
         `sansSerif` = `quoteList([customFont, sansSerifFont, cjkSans('Noto Sans CJK SC'), ...CJK_SANS_SERIF_FONTS, 'sans-serif'])`（**不混 `Noto Serif CJK`**，修掉衬线串进 sans 的 bug）；
         `monospace` = `quoteList([monospaceFont, customFont? 不加自定义进等宽正文除非 monospace 是默认, ...CJK_SANS_SERIF_FONTS, 'monospace'])`；
         列表内部去重（`Set` 保序），过滤空串和不存在于 Android 的 `Georgia/Arial/Consolas` 硬编码——在 `engine.mjs` 默认参数里把它们改为 Android 可用通用名：`serifFont: 'Noto Serif'`, `sansSerifFont: 'Noto Sans'`, `monospaceFont: 'monospace'`, `defaultCJKFont: 'Noto Serif CJK SC'`（并在 `readest-style` 的 `CJK_SERIF_FONTS` 保留 `"Noto Serif CJK"` 与 `"Noto Serif CJK SC"` 及 `serif` 兜底）。
       - 若 `defaultFont` 本身是 `"serif"` / `"sans-serif"` / `"monospace"` generic 关键词：对应主链首项就是它自己（如 `monospace` 时 `defaultFont` 应让正文 `font-family` 使用 `--monospace` 变量！修 `getFontStyles`：选变量时 `df === 'monospace' ? '--monospace' : df === 'serif' ? '--serif' : 如果 defaultFont 非 generic 且匹配传入的自定义 family 则使用包含它的对应变量`）。
     - 在 `getFontStyles` 生成 CSS 里确保变量与 `:where(html)` / `html body` 规则使用上述 `computeFontFamilyVars` 返回值（最小改动原模板结构，不动颜色和间距部分）。
     - 接上 `appendFallbackFamilies`（从 `./text-boundaries.mjs` import，B4-1 已建好）：当传入的 `viewSettings`（在 `getStyles` 参数里能读到 `settings`）带有 `fontFallbackFamilies`（字符串数组，B5 预留 P1 分片 family 接口，P0 默认可为空数组或系统 CJK 提示名数组如 `['Noto Serif CJK SC', 'Noto Sans CJK SC']`）时，把它追加到变量列表尾部 generic 之前——**P0 就预留好 P1 分片链注入点，P1 时 Kotlin 只需把分片 family 数组塞进 `viewSettings.fontFallbackFamilies` 即可，不用改样式模板了**！（注意序列化桥：`FoliateHostBridge.kt:514` 附近 `put("...")` 是 Kotlin `JSONObject` 组装的，往 `viewSettings` 里加数组要改 `FoliateHostBridge.kt`（黄区）——为了 P0 不碰 `FoliateHostBridge`，P0 先让 `engine.mjs` 在 `setViewSettings` 里支持可选 `opts.fontFallbackFamilies` 数组字段（若 undefined 默认为 `[]`），而 Kotlin 侧 P0 暂不发送或后续 P1 一次性在 `FoliateHostBridge` 加 `.put("fontFallbackFamilies", JSONArray(...))`。任务卡写明：P0 只在 `engine.mjs` 支持该可选字段默认值，不改 `FoliateHostBridge.kt`。）
  2. **`engine.mjs`**（仅改 4 个小点，每处几行）：
     - 两处（或实际 grep 到的全部处）默认参数对象：`overrideFont: !!(viewSettings?.overrideFont)` 或从 `appearance` 已有键读取（先看函数入参叫什么：`setViewSettings` 接收的 `viewSettings` / `settings` 对象变量名，保持与同函数 `fontWeight` 等字段读取风格一致），默认 false 不改变未设置行为；
     - 两处 `serifFont/sansSerifFont/monospaceFont` 改成 Android 可用名（若外部 `appearance` 传了值优先用传入值，默认值改 `serif`/`sans-serif`/`monospace` generic 或 `Noto Serif`/`Noto Sans` 加 generic 兜底）；
     - 默认 `defaultFont`（`engine.mjs` 1204 行附近 `appearance.defaultFont`）能正确传给 `readest-style`（`ReadestViewSettings.kt` 已把 `foliateFontFamily` 塞进 `defaultFont`，前面已核实 `ReadestViewSettings.kt:159-164` —— 所以只要 `readest-style` 修好 `defaultFont` 为具体 family 名的分支，`koodo_font_xxx` 就会自动进栈，不需要改 `ReadestViewSettings.kt` 多少！检查 `ReadestViewSettings.kt` 当前实现，如果 `foliateFontFamily` 字段被 `defaultFont` 取值覆盖了就确认传入一致）。
  3. **`ReadestViewSettings.kt`**（黄区，先读 155–185 行当前内容）：
     - 确认 `foliateFontFamily` 与 `defaultFont` 的关系：若 `foliateFontFamily != null` 就让它成为 `defaultFont` 并传给 `readest-style` 的首选项，保证 `FontManager` 生成的 family 真正被 `readest-style` 放进链首（而不是只靠旧 `body, p` 规则）。
- **测试**：
  - `scripts/test-foliate-host.js`（已 import `STYLE_MJS`）原有测试全绿；
  - `scripts/test-rare-char-js.js` 直接 import `readest-style.mjs` 的新导出 `computeFontFamilyVars`（以及必要的 `getStyles` 检查输出字符串），断言：
    - 传入自定义 family `koodo_font_abc` 时，serif 与 sans 列表首项均为 `"koodo_font_abc"`，serif 链尾是不带引号的 `serif`、sans 链尾是不带引号的 `sans-serif`、monospace 链尾是 `monospace`；
    - sans 链不含 `"Noto Serif CJK"` 衬线名（除非用户显式选它）；
    - `defaultFont = "monospace"` 时 `getStyles` 输出正文用 `--monospace`；
    - `appendFallbackFamilies` 把分片 family 插在 generic 前且去重；
    - `FontManager` 的 CSS 生成部分若是纯函数（可把纯拼 CSS 字符串的部分提成 `internal fun buildFontFaceCss(family: String, httpUrl: String, isOtf: Boolean): String` 不依赖 Android Context），在 `:app` JVM 单测断言 CSS 不含 `file://`、含 `font-display: block`、`format` 与后缀匹配、不含 `body, p` 硬编码规则。

---

## 8. 批次 B6 任务卡（总验收与真机探针）

### [ ] B6-1 自动测试全量回归（每次交付前必跑）

按顺序执行（在 `android/` 下，前置 JDK17 环境变量）：

1. **基线对照（开工 B1 前先跑一次记录基线）**：
   - JVM 绿区模块基线：`./gradlew :core:common:test :engine:layout:test :engine:text:test :engine:feature:test :engine:annotate:test :engine:toc:test :engine:pdf:test :feature:tts:test`
   - 记录各模块 test-results XML 里的 `tests/failures/errors/skipped` 数量；若基线本身就有失败，先记录具体类名和用例名（区分既有失败 vs 本次引入失败），不要去修无关的既有失败业务代码。
2. **P0 完成后全量执行**：
   - 上述全部 JVM 模块 `test`（或 `--rerun-tasks` 防止任务 up-to-date 没真跑）；
   - `:app` 显式任务：`./gradlew -Ptarget=native :app:testNativeHostDebugUnitTest` 与 `./gradlew :app:testWebviewDebugUnitTest`（在途另一批也有未提交测试改动，若发现失败先对照是否属于在途修改的功能，报告给用户而不是悄悄改别人的断言）；
   - 原生编译与打包：`./gradlew assembleDebug -Ptarget=native`，核对 `app/build/outputs/apk/nativeHost/debug/app-nativeHost-debug.apk` 的修改时间晚于本次执行开始时间。
3. **JS 验证（在仓库根 `E:\open-source\koodo-reader`）**：
   - `"C:/Users/54389/AppData/Roaming/nvm/v24.18.0/node.exe" scripts/test-foliate-host.js`
   - `"C:/Users/54389/AppData/Roaming/nvm/v24.18.0/node.exe" scripts/test-rare-char-js.js`
   - 对改动过的所有 `.mjs` 与 ESM `.js`（`engine.mjs`、`readest-style.mjs`、`text-boundaries.mjs`、`paginator.js`、`epubcfi.js`、`search.js`）执行 `node --input-type=module --check` 语法检查通过。
4. **工作区安全核对**：
   - `git status --short` 确认**没有任何在途原有文件被删除或意外还原**（随机抽查 5 个本次未触碰的脏文件 `git diff` 行数未变）；
   - 本次新增/修改文件清单单独列成报告给用户（区分「新建文件」「绿区修改」「黄区最小叠加修改」），不执行 `git add`/`git commit`。

### [ ] B6-2 自绘测量=绘制与 Ext B/IVS 字形真机/仪器验证（不装机先备好测试）

> 因本地 JVM `unitTests.returnDefaultValues = true` 且 Paint/StaticLayout 必须真机运行，以下为真机验收项（写代码不依赖解锁手机，执行装机前先征得用户同意）。

1. **`app/src/androidTest` 仪器测试（新增，纯 androidTest 不碰 Robolectric）**：
   - `ReaderFontFallbackInstrumentedTest.kt`：
     - 用 `FontManager.typefaceFor(context, "bundled:lxgw_wenkai_lite")` 以及系统 `serif` 构造 `readerTypeface`，断言 `AndroidTextMeasurer`（统一 px 口径后）的 `paint.textSize` 与绘制端 `TextLineRenderer` 使用的 `paint.textSize` 相等；
     - 用真实 Canvas + Bitmap 跑 `TextLineRenderer.drawLine` 绘制 `"汉字𠀀𰻞\uFE00混排"`（含零字距快路径与非零字距/两端对齐拉伸两条分支），测量绘制返回或末端 cursor 与 `AndroidTextMeasurer.width(...)` / `prefixWidth(...)` 差值 `< 1.5px`（采样对比多组字号 `textSize = 24f, 42f`）；
     - 断言输出 bitmap 非全空白且对 `𠀀` 所在区间像素与已知 `.notdef` 参考字形像素不完全一致（或记录真机绘制截图供肉眼复核）；
     - `Charset.forName("GB18030")` 在 Android 运行时解码 `𰻞` 字节数组得到完整字符串（验证 Android ICU 支持 GB18030，若某特定 ROM 不支持则记录回退策略）。
2. **手动真机探针清单（给用户或后续验收执行）**：
   - 做一本小型测试 TXT/EPUB 文件（可写一个小脚本生成）：正文含 Ext A（`䶮`、`㐂`、`䨻`）、Ext B（`𠮷`、`𠀀`、`𪚥`）、Ext G（`𰻞`）、Ext H（`𱍐`）、HTML 实体书写的 `&#x20000;`（EPUB 内）以及 GB18030 编码保存的 TXT 版；
   - 在默认 Foliate WebView 轨与自绘 Canvas 轨（`-Preader=canvas` 构建或开关）分别检查：
     1. 书名字体切到内置「霞鹜文楷」与导入一个本地 TTF：正文字体真的变了（Foliate 轨不再因 `file://` 失效）且非 `p` 容器（标题、`div`）风格一致；
     2. 在自绘轨长按 `𠀀`：只选中这一个字（不选中半字、不串邻段），弹出的查词卡/复制文本里该字是完整汉字（粘贴到系统便签/记事本验证不含 `�`），双击 `𠀀` 能触发查词流程；
     3. 阅读进度翻页后回跳、重进书进度位置不漂；竖排书脊含 Ext B 书名每行是一个完整字。

---

## 9. 与 P1 / P2 的衔接点（P0 预留的口子，避免 P1 返工）

P0 代码里预先留好以下干净接口，P1 直接填实现不用改结构：

1. **回退链注入预留**：`readest-style.mjs` / `engine.mjs` 已支持 `fontFallbackFamilies` 数组（默认空），P1 只需：
   - 在 `FoliateHostBridge.kt` 的 `setViewSettings` payload 里加一行 `.put("fontFallbackFamilies", JSONArray(chainFamilies))`；
   - Kotlin 侧决定好当前章节需要的分片 family 列表传进去，`@font-face` 规则（含离线算好的 `unicode-range`）通过 `extraUserStylesheet` 同源 URL 注入即可；
   - 「保留书内字体」模式调 B4-1 已写好的 `appendFallbackFamilies` 接进 `readest-style` 的 CSS 规则处理/后续 P1 章节 CSSOM 处理。
2. **原生 Typeface 工厂预留**：B3-2/B3-4 测量与绘制只认传入的 `readerTypeface`（一个 `Typeface` 对象），P1 在 API 29+ 只需把这个对象换成 `CustomFallbackBuilder` 组装好的链 Typeface，**测量/绘制/`getTextRunAdvances` 代码零改动**；API 24–28 则在 `AndroidTextMeasurer`/`TextLineRenderer` 共享的 `ShapedClusterAdvances` 里按 `FallbackRunPlanner` 分组为多个子串分别取 advances，接口已隔离在一处。
3. **选区/偏移安全底座**：B1 的 `Utf16Clusters` 与 B4 的 `text-boundaries.mjs` 是双端唯一字素簇工具，P1 的 Unihan 注音卡取词、词典规范化副本索引、PUA 识别都直接复用 `Utf16Clusters.isPua(cp)`、`takeSafe` 等。
4. **TTC 与手动编码缓存索引（P1 专项）**：
   - 导入 `.ttc` 并在导入/选择 UI 弹窗列出 face 名（读取 `name` 表 ID 1/4 字符串）让用户选，`FontItem` 增加 `ttcIndex: Int = 0` 字段（JSON 反序列化给默认值兼容旧 `FontPrefs` 数据），底层传 `Typeface.Builder.setTtcIndex`；
   - TXT 手动编码下拉（UI 放阅读设置/目录菜单）必须：**切换编码时更换 `guess.charset` 并使 `StreamingTextIndex` 的磁盘/内存索引缓存 key 包含编码名**，防止旧 UTF-8/GBK 字节偏移索引套到新编码字节流上造成跳错位置。

## 10. P1 / P2 路线包摘要（不在本次 P0 执行内，列此防范围漂移）

- **P1-A（约 1 周）差集字库包基建与构建管线**：
  - 新建纯 JVM 模块 `:engine:font`（`settings.gradle` 注册，参照 `engine/layout/build.gradle` 的 `org.jetbrains.kotlin.jvm` + JUnit 5 + `test` 任务模板）；
  - 实现 `SfntCmapParser`（cmap format 4/12/14 `>HLL` 10B 头 + TTC 头 + 边界防御）与 `CoverageTable`（排序区间数组二分 + UVS 对查询）及 `src/test/resources/fonts` 小夹具字体单测；
  - 编写 `scripts/build-rare-font-packs.py`（fontTools 子集，`no_hinting=True`，`layout_features` 补 `vert,vrt2,palt`，name 表 ID 1/4/6/16 改 `KFRare…` 避 RFN，`unicodes` 含关联 VS 选择符保留 format 14，256 字/片，输出 sha256、`ranges` 与精确 `unicodeRange`、附 `LICENSE.txt`）与 `scripts/verify-rare-font-packs.py`（CI 三方一致断言）；
  - 字库源发布前人工复核（文档 9.2 节：HanaMin 遵循的 GlyphWiki 现行日文许可页浏览器核对 + 固定母本 sha256）。
- **P1-B（约 1 周）分包下载存储、自绘与 WebView 挂载、设置页**：
  - 端口式 `RareFontPackStore`（`<filesDir>/fonts/rare_packs/`，原子改名，sha256 校验，LRU 配额保护活跃分片）+ `app` 侧 Downloader（默认仅 Wi-Fi、单飞、断点/失败退避）；
  - API 29+ `CustomFallbackBuilder` 链工厂（每字库一个 `FontFamily`，上限 64 保护，Typeface 缓存）与 API 24–28 run 回退接入；WebView 按章扫描码位 → 已装分片立即挂载 + 未装分片下载后追加 `@font-face` 并靠 paginator `document.fonts.ready` 重排恢复锚点；
  - 字体管理/阅读设置新增「生僻字补全」区（总开关、网络策略、Wi-Fi 一键全量预下载、已用空间与清理、回退候选排序、导入 `.ttc` 选 face、字体列表字形预览 `汉 字 䶮 𠮷`）。
- **P1-C（约 0.5–1 周）Unihan 离线注音认字卡与词典/搜索体验补全**：
  - `scripts/build-unihan-index.py` 生成 `'KUH1'`（头 12B + 拼音池 + 7 字节定长记录 `<codePoint u24le, pinyinIdx u16, strokes u8, radical u8>`，含拼音音节去重池，`kRSUnicode` 脏格式按规则只取主部首号、`kTotalStrokes` 取原值）；
  - 内置 `assets/font/unihan_kuh1.bin`（预计 APK deflate 后 ~0.35–0.45 MB）+ `UnihanLookup` 二分读取 + `ReaderSelectionOverlay` 词典浮卡未命中自动追加注音认字视图（含 NFC 折叠提示、PUA 提示、复制字/拼音/码位、214 部首名表）；
  - 词典 HTML 数字实体解码（复用修好后的 `HtmlEntities`）、OCR `OcrEngine` codePoint token 修复、PDF 重排接入统一字体栈 + 补 `standardFontDataUrl` 与相邻汉字 item 去空格拼接、TTC 导入与 TXT 手动编码。
- **P2（按价值选做，约 1–2 周）**：BabelStone Han G 源/G–H–I 原样包或经法务核对 APL 全文后的子集包、I.Ming 原样包（IPA 3.2 原样 sha256 校验不改文件）、IVS 专项真机矩阵与字库源扩充、原生轨书内嵌字体提取（含 IDPF 混淆 XOR 解混淆）入回退链、pdf.js 4.7.76 `charCodeAt(0)` 截断小补丁脚本、PUA 手动映射表、MIT `yi-bai/ids` 结构文本说明、商业 L3 字库源适配接口（若采购）。

---

## 11. 建议执行确认点

- 本拆解清单可直接按 **B1 → B2 → B3 → B4 → B5 → B6** 顺序执行；其中 **B1、B2（除 `NativeEpubScreen` 内 2–3 个 `.take` 挪去 B5）全部是零在途重叠的绿区文件**，即使另一批改动还在进行也不会改到别人已改的行。
- 如确认开工，建议第一步只先做 **B1 + B2 纯 JVM 部分**并跑完全部模块测试给你汇报结果（不碰黄区、不装机、不 commit），确认绿区成果无误后再推进 B3 自绘与 B4/B5 接线。这样既快速看到生僻字解析/断行/选词层面的硬修复，又对在途工作区最友好。

---

## 12. 真机装机验证报告（2026-12-24，OPPO PKT110 / Android 16 SDK 36 / 480dpi）

所有代码改动均在同一工作区内**未 commit、未 `git add`**；全程 `adb install -r` 覆盖安装，未卸载应用（`firstInstallTime` 保持 `2026-11-20` 不变，用户书库完好）。

### 12.1 自动化与仪器测试（真机实测）

| 项目 | 结果 |
| --- | --- |
| `RareCharRenderInstrumentedTest`（真机 Paint/Canvas/Typeface/LayoutEngine/选区） | **OK (6 tests)**（测量=绘制、ls=0/2/4.5 右缘一致、Ext B 单簇窄于两个 U+FFFD、GB18030/HtmlEntities、强制折行不劈开代理对/VS、长按与手柄拖动整簇选区） |
| `RareCharBookImportProbeTest`（真实 `ExternalBookOpener` 导入 EPUB + GB18030 TXT 并出字形探针图） | **OK (1 test)** |
| 纯 JVM 模块测试（`core:common` 32、`engine:layout` 283、`engine:text` 86、`engine:feature` 100、`engine:annotate` 265、`engine:toc` 43、`engine:pdf` 68、`feature:tts` 83）+ `:app` `nativeHost` 786 + `webview` 786 | **合计 2532 个，0 failures / 0 errors** |
| JS 测试（`test-foliate-host.js` 188、`test-rare-char-js.js` 36、新增 `scripts/test-foliate-txt-encoding.js` 46） | **全部通过** |

### 12.2 Foliate 轨 EPUB 与 GB18030 TXT（截图 + CDP 双重目检）

- **EPUB**（`P0生僻字渲染探针EPUB`）：`Ext A`（䶮㐂䨻）、`Ext B`（𠮷𠀀𪚥，含四龙四雷叠字）、数字实体 `&#x20000;`/`&#x4DAE;`、Ext B 混排全部以**单一完整真字形**渲染，无一例拆成两个豆腐块；`𰻞`（biáng, U+30EDE）经 ROM 字体正常显示。`Ext H`（如 U+31350）超出本机 ROM 字体覆盖显示 ROM 自带圆圈 `?` 占位（属于预期，归 P1 字库分片补全范围）。
- **GB18030 TXT 验证中发现并修复了两个 Foliate 宿主根因（一并让 MD / HTML / MHTML / DOCX 轨恢复正常）**：
  1. **UTF-8 硬解码**：`engine.mjs` TXT/MD/HTML 分支原先 `await file.text()`（Fetch `Blob.text()` 规范固定按 UTF-8 解码），导致 GB18030 汉字全部变 U+FFFD、连章节正则 `第一章` 都匹配失败退回标题 `Text`。
     - 修复：新增纯 ESM `assets/foliate/text-decode.mjs`（BOM UTF-8/16/32 + 全量严格 UTF-8 校验 + GB18030 四字节结构优先 + GB18030(GBK)/Big5/Shift_JIS/EUC-KR 四候选按字节对合法性、`COMMON_HAN` 高频汉字比、假名/谚文比、简繁特征字打分）；`engine.mjs` 用 `readTextFile(file)`（优先 `arrayBuffer()` 字节解码，无 `arrayBuffer` 的测试 mock 回退 `file.text()`）。
  2. **HTML 被当 URL 塞进 `iframe.src`**：这套 paginator 契约是 `section.load()` 返回 **URL 字符串**、`section.loadContent()` 返回给 `iframe.srcdoc` 的 HTML 字符串、`section.createDocument()` 返回 DOM；原 `makeHtmlBook`/`txtToHtmlBook` 却让 `load()` 返回 `<h1>…` HTML 片段。浏览器把它解析成 `/foliate/%3Ch1%3E…` 相对 URL，命中 `LocalAssetServer` 无扩展名 SPA 回退返回 `webapp/index.html`（React 壳），出现白页、`1 / 1`、`vex is not defined`。
     - 修复：合成书 section 改为 `load()` 返回缓存 `blob:` URL、`loadContent()` 返回统一完整 HTML 文档串（`createDocument()` 解析同一字符串保证 CFI 的 DOM 索引一致）、`unload()`/`close()` 释放 URL、补齐 `resolveHref`/`splitTOCHref`/`getTOCFragment`；文本替换规则改为从不可变原文重算的幂等 `_applyRules`（同步刷新 `loadContent`/`createDocument` 并使旧 blob URL 失效），且不再对真 EPUB 的 `load()` URL 跑 HTML 正则。
     - 防御性加固：`AssetPaths.isClientRoute` 对 `foliate/`、`pdfengine/`、`webapp/` 开头的路径返回 `false`（未知资源返回 404，绝不把 React `index.html` 塞进章节 iframe）。
  - **修复后真机复验**：GB18030 TXT 顶栏正确显示 `第一章 GB18030 生僻字测试`（两章正确切分），iframe 为 `about:srcdoc` 正常出字、无 `Uncaught`；CDP 读 DOM 验证每个生僻字 `codePointAt` 精确（`0x20BB7`/`0x20000`/`0x2A6A5`/`0x30EDE`）且无 U+FFFD，每字推进均为标准 1em（14px）。`text-decode` 单测覆盖 GB18030 四字节、纯 GBK、Big5、Shift_JIS、EUC-KR、UTF-16LE/BE/32LE/32BE BOM、UTF-8 BOM、65536 探测边界劈开四字节 UTF-8 等 11 类编码样本全部字节级精确还原。

### 12.3 自绘轨（`-Preader=canvas`）渲染、折行与长按选区

- 自绘探针位图（系统 `serif` 链与内置霞鹜文楷双面板）和 `-Preader=canvas` 实机阅读页均确认：`Ext A`/`Ext B`/实体/混排为完整单字形，无一对双豆腐。
- **装机目检发现并修复了两处自绘分页排版问题**（与测量绘制契约无关——`line.width` 与 `inner.width(line.text)` 经位图墨迹验证严格一致）：
  1. `breakEnds`（NORMAL）漏了顿号 `、`（U+3001）与句号 `。`（U+3002）**之后**的断行点（二者在 CJK Symbols & Punctuation 区而不在原 `isIdeograph` 的 U+FF00..U+FF60 全角区内），导致拉丁词与 `yǎn、` 之间找不到断点而提前在空格折行，再把 230px 余量全塞进唯一的词间空格。已在 NORMAL 分支补上 `0x3001`/`0x3002` 断后点（`isProhibitedBreak` 行首/行尾禁则照旧生效，`KEEP_ALL` 不变），并加 `ClausePunctuationBreakTest` 回归测试。修复后该行自然排满并在 `yǎn、` 后折行。
  2. `LayoutTokens` 列宽量化（`CjkColumn.fit`）与 `LayoutEngine` 的 `textIndentEm` 缩进、首行缩进格量化直接把 `LayoutTokens.fontSizePx`（`NativeTextSession` 传入的是 sp 数值 14）当布局坐标单位（物理 px）参与运算，格宽对不上真实汉字 em（42px/73.5px）。在不改动 `AndroidTextMeasurer` 既有 sp 入参契约的前提下，`TextMeasurer` 新增默认方法 `emAdvancePx(fontSizePx)`（默认返回 `fontSizePx` 本身，纯 JVM 测试 measurer 行为完全不变；`AndroidTextMeasurer` 覆写为 `fontSizePx * density`；`MemoizingTextMeasurer` 透传），`LayoutTokens` 新增带默认值的 `emSizePx`（默认 `fontSizePx`），由 `NativeTextSession`、`PagedDocumentSession` 传入 `measurer.emAdvancePx(options.fontSizePx)`，`LayoutEngine` 内 em 缩进和格量化统一改用 `measurer.emAdvancePx`。
- **长按生僻字整字选区验证**：
  - 实机模拟 1.2 秒长按 `Ext B` 行 `𠮷`（U+20BB7），截图确认绿色高亮框**精确包住这一个完整字素簇**，左右手柄位置端正，高亮颜色 + 复制/搜索/翻译/笔记/词典选区卡片正常弹出；
  - 新增仪器测试 `lineSelectionLongPressAndHandleDragKeepRareClustersWhole` 通过：验证 `LineSelectionController` 对 Ext B 代理对、`葛+FE00`（BMP IVS）、`葛+E0100`（补充平面 IVS）长按选出的 `excerpt` 恰好是完整簇，且拖动手柄到代理对中间偏移时自动对齐簇边界、绝不产生孤代理对。
  - 注：设备 `crash.log` 中最后一次崩溃记录日期为 `2026-12-21`（旧 `NativePdfScreen` padding 记录），**本次 2026-12-24 全部测试过程零崩溃**。

### 12.4 收尾状态与遗留事项（供用户知悉）

- **手机当前安装的是恢复后的默认 Foliate 主包**（`assembleDebug -Ptarget=native`，`reader=foliate`，2026-12-24 14:19 安装），并已启动确认 Foliate 探针 EPUB 渲染正常、退回首页。该包包含当前工作区全部在途改动（含另一会话的壳层改动与本批 P0/TXT/断行修复）。
- 书库中留有验证用导入的两本测试书（`P0生僻字渲染探针EPUB` 与 `P0RareGB18030…` TXT，`bookKey` 分别为 `1798088099127308`、`1798088099167744`），因 `1/1` 一页读完在「本月读完」中显示了两本；不需要时可在书架长按删除。`/sdcard/Download/` 下的同名临时测试副本已清理。
- 设备上看到的「检测到上次崩溃，日志已复制到剪贴板」Toast 是 `2026-12-21` 旧 PDF 崩溃记录因测试期间多次 `force-stop` 未正常消费标记而重复弹出，非本次 P0 引发。
- **下一步 P1 未做**（差集字库分片按需下载、Unihan 离线注音认字卡等）：等用户确认字库源托管/下载地址后按方案二推进。

