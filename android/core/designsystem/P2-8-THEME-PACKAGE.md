# P2-8 主题包说明

对应任务：P2-8 主题包（应用主题 + 阅读主题 + 封面图集 + 底栏图标 + 联动/清理/特效/分享模板）

## 已交付（core/designsystem，纯 JVM + 单测）

新增 `ThemePackage.kt`，纯 Kotlin（无 android.*），与现有 `AppearanceCodec` 同风格的手写 JSON 编解码：

### 1. 打包格式（清单 1）
- `ThemeResources`：应用主题（`ThemeSpec`）+ 阅读主题（`ThemeSpec`）+ 封面图集 id + 底栏图标 id —— 四类资源。
- `ThemeDecor`：卡片阴影/圆角/边框宽度与颜色/模糊、选项卡背景、仿真书架颜色。
- `ThemePackage`：id/name/version + resources + decor + 动态特效 + 启动图集 + 分享模板 + 引用背景图集合。

### 2. 导入：四项资源一起切换（清单 2）
- `ThemePackageApplicator.apply(pkg)` 一次返回四类资源 + decor + 特效 + 启动图集，宿主一次性应用。

### 3. 导出：连带资源打包（清单 3）
- `ThemePackageApplicator.export(pkg)` 返回 `ExportBundle(json, assetIds)`：主题 JSON + 需连带导出的全部资源 id。

### 4. 删除：可选清理未引用背景图（清单 4）
- `ThemeAssetReferenceCounter`（add/remove/count/unreferencedByOthers）：按引用计数，只有最后一个包引用的资源才进入可清理列表；
  `allAssetIds()` 覆盖背景图 + 启动图集 + 封面图集 + 阅读主题背景图。

### 5. 动态特效 + 启动图集（清单 5）
- `ThemeDynamicEffect`（NONE/SNOW/RAIN/METEOR，wire 值持久化）；
  `ThemeSplash(kind: IMAGE/GIF/LOTTIE, assetId)` 数据模型，可序列化/反序列化。

### 6. 自定义分享模板（清单 6）
- `ShareTemplate(name, html)` + `ShareImageRenderer.render(template, values)`：把 `{{key}}` 占位符替换为
  HTML 转义后的值，产出可用于生成分享图的 HTML（宿主用 WebView 渲染为 bitmap）。

## 宿主集成点（本次未做 —— 需要 Android 平台胶水）
- **持久化**：把 `ThemePackage` JSON 存入 SharedPreferences/DataStore；`ShellAppearancePrefs` 现只有 appThemeMode/readerThemeKind，需扩展。
- **资源落地**：当前 Android 端无本地背景图目录（背景图为远端 `official-background-{index}`），需建立 asset-id→文件映射供引用计数清理。
- **渲染**：卡片阴影/边框/模糊、选项卡背景、书架颜色需接入 `KoodoBookCard`/`ShellChrome`；
  飘雪/雨幕/流星与 GIF/Lottie 启动图需宿主Animator/依赖（当前无 Lottie/Coil 依赖）。
- **底栏图标**：`ShellScaffold` 现用固定 `painterResource(R.drawable.ic_*)`，需改成按 `bottomBarIcons` id 取图。
- **分享图**：把 `ShareImageRenderer.render()` 的 HTML 用 WebView `drawToBitmap` 生成图片。
- 主题包内字体属 P1-5 同步资源范围，未纳入本卡。

## 自验
`./gradlew :core:designsystem:test --offline`：**BUILD SUCCESSFUL**，`ThemePackageTest` 9 条全过
（编解码往返、非法 JSON→null、资源 id 汇总、特效/启动类型 wire 往返、四资源一次切换、导出包、
引用计数保共享资源、可清理列表、分享模板转义）。
