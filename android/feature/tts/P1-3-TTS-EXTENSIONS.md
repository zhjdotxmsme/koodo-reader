# P1-3 听书 TTS 扩展说明

对应任务：P1-3 听书 TTS（TtsEngine 流式契约 + 云端引擎 + 多角色 + 句级高亮跟随）

## 已交付（纯 JVM 逻辑 + 单测，feature/tts 模块）

### 1. TtsEngine 抽象 + 工厂（清单 1）
- `TtsSynthesisEngine.kt`：`TtsEngine.synthesize(text, voice, rate): Flow<ByteArray>` 契约；
  `TtsSynthesisEngineId`（SYSTEM / AZURE / VOLCENGINE / POLLY / CUSTOM_HTTP，wireValue 持久化兼容）；
  `TtsVoice`、`TtsCredentials`、`TtsCredentialStore`（+ `InMemoryTtsCredentialStore`）与命名空间化的 `TtsCredentialKeys`。
- `CloudTtsEngines.kt`：`TtsEngineFactory` / `DefaultTtsEngineFactory` —— 唯一允许的引擎获取入口，
  无硬编码。`TtsHttpTransport` 注入网络 hop；`CloudTtsProvider` 的 `buildRequest`/`parseResponse`
  是纯函数，JVM 可测。

### 2. 云端引擎（清单 2）
- `AzureTtsProvider`：SSML POST + `Ocp-Apim-Subscription-Key`，XML 转义、rate 映射。
- `VolcengineTtsProvider`：JSON POST + Bearer token，响应 base64 音频解码。
- `PollyTtsProvider`：SSML JSON，签名所需 credential/region 透传给宿主 transport。
- `CustomHttpTtsProvider`：可配置 endpoint 的 JSON POST，Authorization Bearer。
- 四者都通过工厂创建；凭据只读 `TtsCredentialStore`，不记录到日志。

### 3. 长文本切分（清单 3）
- `TtsChunking.split(text, maxParagraphs, maxChars)`：按段落数 + 字数双上限切批，
  单段超限时按空白优先硬切；批次带 charStart/charEnd，可回指原文。

### 4. 多角色音色（清单 4）
- `TtsMultiRole`：识别 `张三：` / `Alice:` / `—` 对话行，按说话人稳定分配音色池索引，
  叙述用基础音色。

### 5. 定时关闭 + 章末停（清单 5）
- `TtsSleepTimer`：注入时钟，`armMinutes` / `setStopAtChapterEnd` / `checkExpired` /
  `onChapterFinished(remainingChapters)` → `STOP` 或 `NEXT_CHAPTER`。纯函数可测。

### 6. 句级高亮跟随（清单 6）
- `TtsHighlightFollower`：把 `TtsUtterance.charStart/charEnd` 映射到渲染层的 blockIndex，
  `fromBlocks` 用与读者相同的纯文本拼接构造行跨度；宿主只需把结果转成
  `Map<Int, Long>` 交给现有 `TextPageView.highlightBlockColors`。

## 宿主集成点（本次未做 —— 需要 Android 平台胶水）
以下属于 app 模块，需另行接线，纯 JVM 单测覆盖不到：
- `ForegroundTtsService` 用 `DefaultTtsEngineFactory` 创建云端引擎，注入基于 `HttpURLConnection`
  的 `TtsHttpTransport`（与翻译模块 `AppHttpTransport` 同构）；
- 凭据读写把 `EncryptedSecretStore` 适配成 `TtsCredentialStore`（AES-256-GCM，Keystore 主密钥）；
- 云端音频通过 `AudioTrack`/`ExoPlayer` 播放（系统引擎仍走 `TextToSpeech`）；
- `startTts` 时用 `TtsChunking` + `TtsMultiRole` 生成句/角色队列，用 `TtsSleepTimer` 控制停止；
- `TtsHighlightFollower` 的输出接入 `TextPageView` 的高亮 map。

## 自验
- `./gradlew :feature:tts:test --offline --rerun-tasks`：**BUILD SUCCESSFUL，76 tests**
  （新增 `TtsSynthesisEngineTest` 2、`CloudTtsEngineTest` 5、`TtsChunkingTest` 4、
  `TtsMultiRoleTest` 3、`TtsSleepTimerTest` 4、`TtsHighlightFollowerTest` 3）。
- 无 Android SDK / 设备依赖，纯 JVM 运行。
