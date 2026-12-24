# 电子书格式规范要点：EPUB / MOBI / AZW / PDF

> 用途：阅读器解析、渲染、导入与转换时的速查笔记。
> 日期：2026-12-22

## 0. 总览

| 格式 | 标准/归属 | 容器 | 版面模型 | 文本 | 典型 DRM |
| --- | --- | --- | --- | --- | --- |
| EPUB | W3C（EPUB 3.3，2023 Rec） | ZIP（OCF） | 可重排 + 固定版面 | XHTML/CSS | 无标准 DRM（Adobe ADEPT、Readium LCP 等外挂） |
| MOBI | Mobipocket（Amazon 收购） | Palm Database（PDB） | 可重排 | HTML 子集 + 私有压缩 | Mobipocket DRM |
| AZW/AZW3 | Amazon | PDB（AZW3/KF8 同容器） | 可重排（AZW4 为固定版面） | HTML/CSS（KF8） | Amazon DRM |
| PDF | ISO 32000-1/2 | 单文件对象流 | 固定版面 | 内容流 + 字体 | 标准加密 + 第三方 DRM |

---

## 1. EPUB（W3C）

### 1.1 本质
- 不是单一文档格式，而是 **ZIP 容器 + 一组 Web 文档（XHTML/CSS/SVG/图片）**。
- 当前版本 **EPUB 3.3**（2023 年成为 W3C Recommendation），向后兼容 EPUB 2 的内容。
- 设计目标：可重排（reflowable）、可访问、支持富媒体、可离线阅读。

### 1.2 容器结构（OCF，Open Container Format）
```
mimetype                 ← 必须第一个文件、不压缩，内容固定为 application/epub+zip
META-INF/
  container.xml          ← 指向 OPF 包文档的位置
  encryption.xml         ← 可选：DRM / 字体混淆
  manifest.xml           ← 可选
  metadata.xml           ← 可选
  rights.xml             ← 可选
OEBPS/（或任意目录名）
  package.opf            ← 包文档：元数据 + 清单 + 书脊
  nav.xhtml              ← EPUB3 导航文档（目录）
  toc.ncx                ← EPUB2 兼容目录
  chapter1.xhtml ...
  style.css
  images/...
```
- `mimetype` 必须位于 ZIP 第一项且**存储（stored，无压缩）**，否则严格校验会失败。
- 目录名没有规定，`OEBPS` 只是惯例；一切路径以 `container.xml` 与 OPF 中的相对路径为准。

### 1.3 包文档（OPF）
- `<metadata>`：`dc:title`、`dc:creator`、`dc:identifier`（ISBN/UUID）、`dc:language`、`dcterms:modified`（EPUB3 必需）、`meta property`、封面声明等。
- `<manifest>`：列出包内全部资源，每项含 `id`、`href`、`media-type`、可选 `properties`（`nav`、`cover-image`、`scripted`、`svg`、`mathml`、`remote-resources` 等）。
- `<spine>`：阅读顺序（引用 manifest 的 id），`linear="no"` 表示辅助内容。
- `<guide>`：EPUB2 遗留，常用于封面/目录入口。
- `page-progression-direction="rtl"` 用于从右向左的书籍。

### 1.4 内容文档
- 默认 **XHTML**（EPUB 的 XHTML 内容文档子集）：HTML5 语义 + 严格 XML 语法。
- 可嵌入 CSS、SVG、位图（JPEG/PNG/GIF/WebP/SVG）、音视频、MathML、脚本（需标记 `scripted`）。
- 内容原则上自包含；远程资源必须声明。

### 1.5 导航与阅读体验
- EPUB3 用 **nav.xhtml**（`properties="nav"`）取代 EPUB2 的 `toc.ncx`；`toc.ncx` 为兼容保留。
- 固定版面：`rendition:layout`（`reflowable` / `pre-paginated`）、`rendition:orientation`、`rendition:spread`，适合漫画、画册。
- **Media Overlays**：SMIL 将文本与音频对齐，实现朗读高亮/有声书。
- 支持 landmarks、page-list 等导航列表。

### 1.6 可访问性
- EPUB Accessibility 1.1：`schema:accessibilityFeature`、`accessMode`、`accessibilitySummary` 等元数据。
- 要求语义化结构、替代文本、正确阅读顺序与语言标注。

### 1.7 加密与字体
- `META-INF/encryption.xml` 描述被加密/混淆的资源。
- DRM 不在标准内（Adobe ADEPT、Apple FairPlay、Readium LCP 等）。
- 字体常用 **obfuscation**（混淆，非加密）保护授权字体。

### 1.8 校验与实践
- 官方校验器 **EPUBCheck**（Java）。
- 常见错误：mimetype 被压缩或位置不对、manifest 漏项、spine 引用不存在、XHTML 不合法、`dcterms:modified` 缺失/格式错误。
- 解析链路：ZIP → `META-INF/container.xml` → OPF → manifest/spine → 渲染。
- 兼容脏文档：XML 解析失败时退回容错 HTML 解析；无 nav 时读 `toc.ncx`。

---

## 2. MOBI

### 2.1 本质
- Mobipocket 于 2000 年代推出，后由 Amazon 收购；Kindle 早期格式。AZW 基本是 MOBI + Amazon DRM。
- 基于 **Palm Database（PDB）** 容器，文本是压缩后的 HTML 子集，不是 ZIP。
- 可重排（reflowable），面向小屏幕阅读器。

### 2.2 PDB 容器
- 78 字节数据库头：数据库名（32 字节）、属性、版本、创建/修改时间、备份时间、修改号、应用信息、排序信息、类型/创建者码（MOBI 为 `BOOK`/`MOBI`）、唯一 ID 种子、下一个记录 ID、记录数等。
- 之后是记录信息表：每条 8 字节（4 字节偏移、1 字节属性、3 字节唯一 ID），末尾通常留 2 字节。
- 记录按偏移顺序排列，记录 0 是头记录。

### 2.3 记录 0：PalmDOC 头 + MOBI 头
**PalmDOC 头（16 字节）**
- 压缩方式：`1` 无压缩、`2` PalmDOC LZ77、`17480` HUFF/CDIC。
- 未使用字段、文本长度、文本记录数、记录大小（常见 4096）、加密类型（0 无、1 旧 Mobipocket、2 Mobipocket DRM）、未知字段。

**MOBI 头**
- 标识 `MOBI`、头长度、MOBI 类型（图书、PalmDoc、HTML、News、PICS、Word 等）。
- 文本编码（CP1252 或 UTF-8）、唯一 ID、文件版本（4/5/6 为旧 MOBI，8 为 KF8）。
- 书名偏移/长度、locale、输入/输出语言、最低版本。
- 第一个图片记录索引、Huffman 记录偏移与数量、EXTH 标志等。
- 还有索引相关字段（orthographic、inflection、index names、first non-book index）。

**EXTH 头**
- 紧随 MOBI 头，标识 `EXTH`，存放扩展元数据：作者（100）、出版者（101）、描述（103）、ISBN（104）、主题（105）、出版日期（106）、贡献者（108）、版权（109）、来源（112）、ASIN（113）、封面偏移（201）、缩略图（202）、语言（524）、CDE 类型（501）、更新标题（503）等。
- KF8 双格式文件还通过 EXTH 记录标记 KF8 边界与资源信息。

### 2.4 正文与资源记录
- 文本记录按 PalmDOC LZ77 压缩（或 HUFF/CDIC），解压后拼接成 HTML。
- 文本记录尾部可能附加索引数据、多字节重叠等“trailing entries”。
- 图片等资源作为独立记录，MOBI 头记录首个图片索引；图片记录有 12 字节头（GIF/BMP/JPEG 魔数）。
- 索引记录：`INDX` + `TAGX`/`CNCX`，用于目录（NCX）、指南、拼写等。

### 2.5 解析要点
- 必须按 PDB 记录表偏移读取；记录可能带 2 字节对齐填充。
- 先解 PalmDOC，再按 MOBI 头字段定位图片与索引。
- 旧 MOBI 的 HTML 很脏：不闭合标签、私有标签、编码声明不可靠，需要容错解析。
- 工具参考：KindleUnpack、libmobi、Calibre。

---

## 3. AZW / AZW3 / KFX（Amazon Kindle）

### 3.1 AZW
- 扩展名 `.azw`，本质是 **MOBI 容器 + Amazon/Mobipocket DRM**。
- 无 DRM 的 AZW 与 MOBI 基本相同；有 DRM 时正文和资源被加密，PalmDOC 头的加密类型非 0。
- 早期 DRM 依赖设备 PID / Kindle 序列号；后续迁移到更复杂的方案。

### 3.2 AZW3（KF8）
- 2011 年起 Kindle 的新格式，又称 **KF8**，扩展名 `.azw3`（也常与旧 MOBI 合并为双格式文件）。
- 仍是 PDB 容器，但内容是 **HTML5 + CSS** 的 EPUB 风格资源，而非旧 MOBI 的 HTML 子集。
- 关键结构：`FDST` 记录描述资源分区；`SKEL`（骨架）、`FRAG`（片段）描述如何把 HTML 片段拼成文档；资源表指向 CSS、字体、图片、SVG 等。
- 双格式文件里同时有旧 MOBI 段和 KF8 段，旧阅读器读前半，新阅读器跳到 KF8 边界。
- 支持嵌入字体、CSS、更完整的目录与固定版面特性。

### 3.3 AZW4 / KFX
- **AZW4**：Print Replica，面向教材，内部接近 PDF 的固定版面。
- **KFX**：更新的 Kindle 格式，不再是 PDB；使用类似 SQLite 的容器与 Amazon Ion 序列化，DRM 与转换工具链更封闭。
- 解析实践：优先用 Calibre / KindleUnpack 处理 MOBI/AZW3；KFX 需要专用工具且受 DRM 限制。

---

## 4. PDF（ISO 32000）

### 4.1 标准
- **ISO 32000-1:2008**：PDF 1.7，首个完全公开的 PDF 标准。
- **ISO 32000-2:2020**：PDF 2.0，取代 1.7。
- 源自 Adobe 的 PostScript/Carat 体系，强调“打印外观在任何设备上一致”。

### 4.2 文件结构
```
%PDF-1.7
<间接对象 1>
<间接对象 2>
...
xref                  ← 交叉引用表（或 xref 流）
trailer               ← /Root /Info /ID /Encrypt 等
startxref             ← 指向 xref 的字节偏移
%%EOF
```
- 支持**增量更新**：追加新对象、新的 xref 段和 trailer，旧内容仍保留。
- PDF 1.5+ 可用**交叉引用流**和**对象流**压缩 xref 与对象，文件尾部不一定有传统 `xref` 表。
- 线性化（Linearized / Fast Web View）：为渐进式下载重排文件。

### 4.3 对象模型
- 基本类型：布尔、整数/实数、字符串（字面量或十六进制）、名字 `/Name`、数组、字典 `<< >>`、流（字典 + 原始数据）、`null`。
- 间接引用：`n g R`（对象号 + 世代号）。
- 流可带 `/Filter`（可串联）与 `/DecodeParms`。

### 4.4 文档结构
- Catalog（`/Root`）→ `/Pages` 页面树 → `/Page`（`/MediaBox`、`/CropBox`、`/Rotate`、`/Resources`、`/Contents`、`/Annots`）。
- `/Contents` 是内容流（或流数组），描述绘制指令。
- `/Info` 字典：Title、Author、Subject、Keywords、Creator、Producer、CreationDate、ModDate。
- `/Metadata`：XMP 元数据流（更现代、更结构化）。
- Trailer：`/Root`、`/Info`、`/ID`、`/Encrypt`。

### 4.5 内容流与文本
- 常用操作符：`q`/`Q`（状态栈）、`cm`（变换）、`BT`/`ET`（文本对象）、`Tf`（字体）、`Td`/`TD`/`Tm`（定位）、`Tj`/`TJ`/`'`/`"`（显示文本）、`Do`（XObject）、`re`/`f`/`S`（路径与填充/描边）。
- **没有逻辑阅读顺序**：内容按绘制顺序排列，提取文本需要推断行列与顺序。
- 文本提取难点：字体编码、字距（TJ 调整）、连字、旋转/裁剪、多栏、表格、页眉页脚、扫描件无文本层。
- 有标签的 PDF（Tagged PDF）才有逻辑结构（`/StructTreeRoot`、`/StructElem`、`/Alt`），利于无障碍与语义提取。

### 4.6 字体
- Type1、TrueType、Type3（字形为内容流）、CIDFont Type0（CFF/OpenType）与 Type2。
- 编码：WinAnsi、MacRoman、Identity-H 等；`/ToUnicode` CMap 是文本提取的关键。
- 字体可能嵌入（子集或完整）或未嵌入，未嵌入时依赖系统字体，外观会漂移。

### 4.7 图像与滤镜
- 图像 XObject：`/Subtype /Image`，含宽高、颜色空间、位深。
- 常见滤镜：`FlateDecode`（zlib）、`DCTDecode`（JPEG）、`JPXDecode`（JPEG 2000）、`CCITTFaxDecode`（传真）、`JBIG2Decode`、`LZWDecode`、`RunLengthDecode`、`ASCIIHexDecode`、`ASCII85Decode`。

### 4.8 加密与权限
- 标准安全处理器：RC4 40/128 位、AES-128、AES-256（PDF 2.0）。
- 用户密码（打开）与所有者密码（权限）；可限制打印、复制、修改等。
- 证书加密、第三方 DRM（Adobe ADEPT、Readium LCP）可叠加。

### 4.9 子标准与变体
- **PDF/A**（ISO 19005）：长期归档，要求自包含、禁加密、色彩管理。
- **PDF/X**：印刷出版。
- **PDF/E**：工程文档。
- **PDF/UA**：无障碍。
- **PDF/VT**：可变数据印刷。

### 4.10 阅读器实践
- 固定版面，重排（reflow）需要自行解析内容流、字体度量与版面分析，效果通常有限。
- 渲染可用 MuPDF、PDFium、Poppler、平台原生渲染器（Android 的 PdfRenderer 等）。
- 文本提取、搜索、TTS、翻译依赖 ToUnicode 与版面重建。
- 大文件注意对象流、增量更新、加密与图片解码的内存峰值。

---

## 5. 解析/导入建议（面向 koodo-reader）

1. **先按魔数判断，再信扩展名**：EPUB 是 ZIP（PK），MOBI/AZW 是 PDB，PDF 是 `%PDF-`。
2. **EPUB**：走 OCF → OPF → spine 的标准链路，兼容 EPUB2（NCX、guide）。
3. **MOBI/AZW**：先区分是否有 DRM（加密类型），无 DRM 才解析；AZW3 需识别 KF8 段。
4. **PDF**：固定版面直接渲染；需要重排/搜索/TTS 时再提取文本，并明确失败回退策略。
5. **统一元数据映射**：title、creator、publisher、language、identifier（ISBN/ASIN）、cover、description。
6. **容错优先**：真实电子书大量不合规，解析器要有降级路径并记录诊断信息。
