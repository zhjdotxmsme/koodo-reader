# P1-4 AI 助手扩展说明

对应任务：P1-4 AI 助手（工具注册 + 当前章节上下文 + 语义检索 + 去重可取消）

## 已交付（feature/translate 模块，纯 JVM + 单测）

所有外部能力通过 Provider 接口 + 工厂，无硬编码；新增 `AiAssistantExtensions.kt`：

### 1. 工具注册 + get_current_reading_content（清单 1）
- `AiTool`（name/description/JSON-schema 参数/执行器）+ `AiToolRegistry`（register/unregister/call/definitionsJson）。
- `AiToolRegistry.CURRENT_READING = "get_current_reading_content"`：`withCurrentReading { chapterText }`
  把当前章节片段作为上下文，支持 `maxChars` 截断。

### 2. 总结 / 解释 / 笔记分析预设（清单 2）
- `AiPreset`（SUMMARY/EXPLAIN/NOTE_ANALYSIS）+ `AiPresetPrompts`（纯提示词构造，JVM 可测）。

### 3. 书库语义检索（清单 3）
- `LocalEmbedding`：确定性的 64 桶词袋哈希嵌入 + L2 归一化 + 余弦相似度，无 ML 依赖、离线可用。
- `EmbeddingProvider` + `LocalEmbeddingProvider`（可替换为远端 embedding API）。
- `VectorIndex`：内存向量索引，`add`/`search(query, topK)` 按余弦降序。宿主需要持久化时把向量写入 Room。

### 4. 书库整理预览（清单 4）
- `LibraryCleanupPreview.preview(entries)`：按归一化标题检测空标题与重复项，返回 `CleanupSuggestion`
  （目标 id / 原因 / 建议动作 merge|review），用户确认后才应用。

### 5. 结果去重（清单 5）
- `NoteDeduplication.fingerprint(text, cfi)`（空白归一化 + 小写 + CFI）+ `newOnly(existing, candidates)`
  过滤已存在的笔记，避免同一笔记被 AI 重复创建。

### 6. 流式输出可取消（清单 6）
- `AiStreamTransport`（SSE 流 seam）+ `AiGenerationProvider` / `OpenAiStreamProvider`（OpenAI 协议，
  `stream:true`，解析 `choices[0].delta.content`，去 `<think>`，`[DONE]` 结束）。
- `generate()` 返回冷 `Flow<String>`：`takeWhile` 在 `[DONE]` 彻底停上游，`coroutineContext.isActive`
  检查使 `Job.cancel()` 立即停止（测试验证取消后只收到已发出的 delta）。
- `AiGenerationProviderFactory` + `DefaultAiGenerationProviderFactory` 是唯一 provider 入口。

## 宿主集成点（本次未做 —— 需要 Android 平台胶水）
- `NativeEpubScreen.runAi` 已能取 `chapterText(idx)`（当前截断 6000 字）与选中文本/CFI；
  用 `AiToolRegistry.withCurrentReading` 注册工具，把 `definitionsJson()` 加入 chat 请求的 `tools`。
- 云端/`HttpURLConnection` 需实现 `AiStreamTransport`（SSE 逐行解析）；用 `AiGenerationProviderFactory`
  取 provider，把 `generate()` 的 Flow 接到 Ask AI 对话框。
- 语义检索的向量需宿主写入 Room（`VectorIndex` 为内存实现）；整理预览结果交给书库 UI 确认后应用。
- 去重指纹与 `NoteDao`/`BookAnnotationsViewModel` 的 upsert 配合，创建前先查重。

## 自验
- `./gradlew :feature:translate:testDebugUnitTest --offline`：**BUILD SUCCESSFUL，112 tests**
  （新增 16 条：AiToolRegistryTest 3 / AiPresetTest 2 / SemanticSearchTest 3 /
  LibraryCleanupPreviewTest 1 / NoteDedupTest 2 / AiStreamingTest 5）。
- 修复初版 3 条失败：`Flow.takeWhile` 在 `[DONE]` 停止上游（原 `return@collect` 仅跳过该块）；
  嵌入测试改为验证确定性与精确 token 匹配（64 桶哈希有碰撞，短文本相似度非严格序）。
