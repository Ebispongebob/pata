# Pata Android 架构与并行开发契约

本文档定义纯原生 Android 端（Kotlin + Jetpack Compose + Material 3）与 macOS 原生版 100% Vault 互通的数据协议、模块所有权矩阵以及本地构建/测试/模拟器运行命令。

---

## 1. 数据 Schema 与 macOS 兼容关键点

唯一权威存储协议以仓库 `docs/02-foundation/schema.md` 为准。Android Core 与 macOS Core 共享同一 Vault 目录结构，**不引入 SQLite、JSON 侧车或跨文件 WAL**：

```text
vault/
  tasks/                 # 每 Task 一个 Markdown（Frontmatter + 内嵌 Activity 块）
  notes/                 # 每 Note 一个 Markdown（含草稿与逐字稿，允许子目录）
  plans/YYYY-MM-DD.md    # 每日期一个 DayPlan（task_ids + 独立 Today Activity 块）
  files/                 # 原始 PDF / Office / 图片 / MP3，无 Frontmatter，无 File ID
  .pata/notebooks.json   # 空笔记本目录保留 {"notebooks": ["工作", "学习"]}
```

### 1.1 通用与 Frontmatter 兼容要点

- **ID 规范**：Task `t-`、Note `n-`、Activity `a-` 后接小写 ULID；DayPlan 以 `YYYY-MM-DD` 标识。
- **时间格式**：日期为 `YYYY-MM-DD`；事件时间（`at`、`created_at`、`updated_at`、`completed_at`）为带时区 RFC 3339（如 `2026-10-15T10:30:00+08:00`）。
- **未知字段保留**：所有顶层实体与内嵌 Activity 的未知合法 YAML 字段必须存入 `extra: Map<String, String>` 并在回写时原样保留。
- **操作来源（阶段 14）**：`created_by` / `by` 仅允许 `"agent"` 或省略（省略即「我」）；Android GUI 写入一律省略，但编辑/保存既有文件时必须保留原值；遇到其他非空值按单文件解析错误隔离。
- **Task 状态（D29）**：仅 `todo` / `done` 两态；历史存量 `doing` 读取时规整为 `todo`；状态变化追加 `status_events`（`completed` / `reopened`），重复设置同一状态不追加事件。
- **Task `description` 与 Body**：`description` 位于 Frontmatter（纯文本，支持换行与 `[[名称]]`）；Task Body **仅**存放内嵌 Activity 块。
- **Note 末尾空白保留**：Note（含草稿）保存时原样保留正文末尾空白，不自动增删换行。

### 1.2 内嵌 Activity 块格式与转义

```markdown
<!-- pata:activity
id: a-01m4zzz
at: 2026-10-15T14:20:00+08:00
tags: [Pata, 设计]
note_refs:
  编辑器设计方案: n-001
-->
正文多行纯文本，可引用 [[编辑器设计方案]]。
<!-- /pata:activity -->
```

- `<!-- pata:activity`、`-->`、`<!-- /pata:activity -->` 必须各自占完整独立行。
- 正文行如去除前导空白与反斜杠后恰好等于开始/结束标记，序列化时行首补一个 `\`，反序列化时剥离一个 `\`，保证连续往返无损。
- 禁止块嵌套、缺少结束、重复 `a-` ID、非法 `at` 或无效 YAML；含损坏块的文件**隔离拒写**，绝不自动覆盖或删改原文件，其他文件继续可用。
- **标签动态继承**：Task Activity 的有效标签为 `activity.tags ∪ task.tags`（仅在索引/查询时动态计算，不反写）；Today 独立 Activity 仅看自身 `tags`。全局标签聚合大小写不敏感，展示保留首次出现的原始写法。

### 1.3 `[[` 链接与 `note_refs` 规则

- **Note 正文**：使用标准 Markdown 相对链接（如 `[方案](./design.md)`），忽略代码块与行内代码、图片、外部 URL。
- **Task `description` 与 Activity 正文**：纯文本 `[[名称]]` + 本作用域局部 `note_refs` 绑定真实 Note ID（Task 描述与每条 Activity 各自独立，禁止合并）。`\[[名称]]` 为转义字面量。
- **失效防接管不变量（阶段 7）**：已绑定 `note_refs` 的名称只认绑定 ID；若目标 Note 已删除，必须返回 `null` 并提示失效，**绝不得按同名新 Note 标题回退**。未绑定的 `[[名称]]` 仅在正式 Note 标题唯一匹配时解析。
- **文件引用（阶段 9）**：`[[` 候选同时列出正式 Note（不含草稿）与 `files/` 资源；选中文件插入标准 Markdown 相对路径链接（按宿主实际目录计算，URL 转义空格/括号），不分配 File ID，不级联删除 `files/`。路径解析必须阻止 `../` 与符号链接逃逸到 Vault 外部。
- **被引用来源**：按来源 Note / Task 稳定 ID 去重（同一 Task 的 `note_ids`、描述和多条 Activity 只计 1 次）。

### 1.4 草稿与只读逐字稿规则

- **草稿（阶段 16）**：仅显式 `draft: true` 判定为草稿（不得凭缺少 `title` 推断）；无标题/无标签 UI，不进入 `[[` 候选和标签聚合，参与全局全文搜索。点击「转为笔记」原地单向转为正式笔记，**不改 Note ID、文件路径、创建时间与正文**，无反向转草稿。
- **只读逐字稿（阶段 11）**：当且仅当 `audio_transcript: true` 且 `audio_file` 非空时，正文在 App 内只读（可选择、复制、搜索、点击 `[HH:MM:SS.mmm](#t=HH:MM:SS.mmm)` 跳播）；标题与标签可正常编辑。普通 Note 即便含 MP3 链接仍保持可编辑。

### 1.5 单文件冲突保护与 ASR 私有存储

- **写入安全**：单文件串行修改 + 同目录临时文件写入 + `fsync` + 原子替换 + `FileBaseline`（hash/mtime）冲突检测；发生外部竞争编辑时抛出 `VaultException.FileConflict`，保留用户草稿不覆盖。
- **删除 Task**：连同其内部 Activity 一起删除文件，并清理所有 DayPlan 的 `task_ids`（保留 DayPlan 内独立 Activity）；如部分 DayPlan 清理失败，返回 `DeleteTaskResult.failedPlanCleanups` 支持幂等修复。
- **ASR 私有配置（阶段 10）**：阿里云百炼 API Key 固定北京地域（`https://dashscope.aliyuncs.com`）、固定模型 `qwen-audio-3.1-asr-flash-filetrans`；明文 Key 仅存应用私有目录（`context.filesDir/asr.json`，权限 `0600`，原子替换），**绝不写入 Vault 目录、Markdown 或日志**，UI 仅展示已配置/未配置状态，不回显完整明文 Key。

---

## 2. 模块与目录所有权矩阵

所有代码位于 `android/app/src/main/java/com/pata/android/`，为确保后续 4 条战线并行开发**零文件冲突**，严格按以下边界划分所有权：

| 并行战线 | 独占包 / 目录 | 职责说明 | 禁止修改 |
|---|---|---|---|
| **architect**（已完成基线） | `core/model/`、`core/contract/`、`ui/theme/`、`app/PataRoutes.kt`、`ARCHITECTURE.md` | 稳定 Domain Model、契约接口、Fake/Stub 实现、Theme Tokens、路由基线 | 后续战线如确需扩展契约须经协调 |
| **core-engine** | `core/engine/` + `app/PataContainer.kt`（仅切换工厂）+ `test/.../core/engine/` | 文件系统 `VaultEngine`（YAML Frontmatter、Activity 块、安全原子写、索引/搜索/标签/链接/笔记本/文件导入）、`SettingsStore`、`AsrEngine`、`AudioPlayer` 真实实现与单测 | 不修改 `feature/*` |
| **feature-today-tasks** | `feature/today/`、`feature/tasks/` | Today 计划与时间线、独立 Activity 录入/编辑、Tasks 全量池、末尾 `#标签` 快建、全局唯一 `TaskInspectorSheet`、`[[` 补全组件 | 不修改 `feature/notes/`、`feature/search/`、`feature/settings/`、`core/engine/` |
| **feature-notes** | `feature/notes/` | Notes 草稿/正式笔记分组列表、单层笔记本目录、Markdown 编辑器与自动保存冲突保护、草稿原地单向转正式笔记、MP3 导入/只读逐字稿/毫秒时间戳双向跳播播放器 | 不修改 `feature/today/`、`feature/tasks/`、`feature/search/`、`feature/settings/`、`core/engine/` |
| **feature-search-settings** | `feature/search/`、`feature/settings/` | 全局混合搜索（保留上次关键词）、全局标签聚合视图（Task/Note/Activity）、单页设置（外观三态与强调色 / 存储 Vault 选择重扫健康详情 / 语音转写 API Key） | 不修改 `feature/today/`、`feature/tasks/`、`feature/notes/`、`core/engine/` |

> **产品不可破坏边界**：底部导航栏严格仅包含 `Today` / `Tasks` / `Notes` 三项（`MainTab`），禁止新增 `Activity` 或 `Files` 独立主导航。

---

## 3. 构建、单测与模拟器运行命令

前置环境：JDK 17、Android SDK（`compileSdk = 35`、`minSdk = 26`、`targetSdk = 35`）。所有命令均在 `android/` 目录下执行（无需提交 `local.properties`）：

### 编译 Debug APK 并运行全部单元测试

```bash
cd android
ANDROID_HOME="$HOME/Library/Android/sdk" ./gradlew :app:assembleDebug :app:testDebugUnitTest
```

### 启动 Pixel_7 模拟器并安装/启动应用

```bash
# 1. 后台启动 Pixel_7 模拟器
"$HOME/Library/Android/sdk/emulator/emulator" -avd Pixel_7 -no-snapshot-load &

# 2. 等待模拟器就绪
"$HOME/Library/Android/sdk/platform-tools/adb" wait-for-device

# 3. 安装 Debug APK
cd android
ANDROID_HOME="$HOME/Library/Android/sdk" ./gradlew :app:installDebug

# 4. 启动主 Activity
"$HOME/Library/Android/sdk/platform-tools/adb" shell am start -n com.pata.android/.app.MainActivity
```
