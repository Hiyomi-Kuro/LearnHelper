# LearnHelper - 刷题助手

<p align="center">
  <img src="app_icon.png" width="128" height="128" alt="LearnHelper Icon">
</p>

一款本地优先、离线可用的 Android 刷题与学习助手，使用 Kotlin、Jetpack Compose、Material 3、Room、KSP、OkHttp 和 Gson 开发。支持多题库管理、AI 答疑/批量任务、FSRS 智能复习、模拟考试、学习统计、闪卡、备份恢复及可选 WebDAV / Syncthing 同步。

> 产品定位：普通刷题、统计、搜索、智能复习、错题/收藏/笔记/闪卡完全本地离线运行；AI 功能只使用用户自行配置的模型与 API，不绑定供应商、不强制登录、无广告与遥测。

## 主要功能

### 刷题与考试
- 模式：顺序、随机、背诵、错题复习、混合题库、未做题、智能复习、薄弱题强化、高频错题、收藏题、自定义刷题、模拟考试、每日挑战、快速刷题。
- 自定义筛选：多题库、标签、知识点、题型、难度、年份、作答状态、收藏、历史正确率、错误次数、最近答题时间与题量；支持策略（顺序/随机/薄弱优先/错题优先/到期优先）。
- 刷题预设：保存、编辑、复制、删除、快速启动。
- 现场交互：答题卡与题号跳转、标记疑难/不确定/猜对、选项乱序并保持答案映射、单选自动提交、多选确认、答对自动跳转与延迟、显示/隐藏答案/解析/题号/标签、实时进度/正确率/耗时、重新开始、手势翻题、音量键/键盘翻题、沉浸模式。
- 模拟考试：自定义题量、时长、分值、及格线；考试中隐藏答案/解析/AI；支持修改答案、标记、答题卡、倒计时、超时自动交卷、中断恢复；交卷统一评分、展示解析、错题重练、整卷重跑和 AI 分析。
- 统一会话持久化：每题库/模式独立会话，保存题目序列、随机种子、当前题位、作答/提交/标记/耗时/倒计时/开始与完成状态，支持多未完成会话、继续/暂停/重启/结束/删除；进程被杀或重启可恢复。

### 智能复习（FSRS）
- 本地确定性 FSRS-5 调度实现（`domain/Fsrs.kt`，默认参数与参考遗忘曲线，无随机 fuzz）。
- 记录难度、稳定性、间隔、遗忘次数、到期时间；支持忘记/困难/良好/简单四档反馈。
- 状态：未学习、学习中、待巩固（复习）、已掌握、重新学习；支持每日新题/复习上限、目标保留率、到期/提前/积压复习、7 天预测、复习热力图与日历预测。
- 与题目答题记录协同更新；保留传统错题本，不强制使用 FSRS。

### 题库管理
- 内置执医题库：来自 `Hiyomi-Kuro/LearnHelper.json/执医`，381 个题库、14575 道题；每个源 JSON 对应独立题库，并支持增量更新（按 UUID/legacy ID/内容哈希匹配，未变化题目保留 ID 与关联数据；移除题目归档而非硬删；用户编辑与上游冲突可对比并选择保留/采用；题库版本历史与一键回滚）。
- 多级文件夹、重命名、移动、复制、合并、拆分；题目跨题库移动/复制；批量标签/题型/难度/知识点/收藏/错题/删除；按名称/最近使用/题量/最近更新排序。
- 回收站：题库与题目软删除、恢复、彻底删除与清空；关联学习数据在软删除期间保留。
- 搜索：跨题库搜索题干/选项/答案/解析/标签/知识点/笔记，支持组合关键词与可选正则表达式；中文子串匹配与防抖。
- 质量检查：空题干、空/非法答案、重复选项、题型错误、缺失解析；规范化内容哈希检测完全重复，bigram 相似度检测疑似重复；支持定位编辑、移入回收站及在保留关联学习数据前提下合并重复题。
- 题库版本：增量更新/导入前保存快照、版本列表、回滚。
- GitHub 订阅：支持仓库/目录/文件/Raw URL，支持分支、路径、ETag/SHA 版本哈希、检查更新、增量合并、保护本地数据、取消订阅与版本回滚；无需 GitHub 登录。
- 外部 JSON 共享目录同步：保留 `Download/LearnHelperCodex` 兼容目录；临时文件+原子替换、哈希/写入哈希跳过未变化内容、增量扫描、FileObserver 防抖去重、循环写保护、路径遍历与大小校验、冲突副本与处理界面、同步日志/状态。
- 导入导出格式：JSON、CSV、TSV、XLSX、DOCX、PDF、TXT、Markdown、Anki APKG、图片 OCR、剪贴板与 Android 分享菜单；支持多文件批量、预览编辑移除、冲突策略、进度、取消与错误报告。
- 扩展题型：单选、多选、判断、填空、简答、配对、排序、完形填空、病例共用题干（A3/A4）、共用备选答案（B1）、图片题；对应编辑器、渲染、判分（主观题人工自评/AI 可选辅助分）。
- JSON v2 格式：稳定 UUID、难度、多标签、知识点、图片媒体、共用题干/选项、题组 ID、来源/参考、分值、题型专属数据与 Schema 版本；旧版 JSON 完全兼容。见 `docs/QUESTION_FORMAT.md`、`docs/question-schema-v2.json`、`docs/question-example-v2.json`。

### 错题、收藏、笔记、闪卡
- 错题本：累计错误次数、历史错误选项、连续正确次数、首次/最近答错时间、手动加入/移出、按题库/标签/搜索/错误次数/掌握度/时间筛选与排序、错因标记（知识不足/概念混淆/审题失误/猜测/其他）、备注、归档/恢复、批量操作、连续答对自动归档、单题/选中/全部导出 JSON/Markdown/PDF。
- 收藏：独立收藏系统、分组、移动分组、筛选/搜索、批量取消、从收藏题开始刷题、导出。
- 个人笔记：Markdown、编辑/搜索/删除、关联题目、导出；原始解析、AI 解析（custom_explanations）、个人笔记相互独立。
- 闪卡：手动创建、从题目/AI 答疑/AI 批量任务生成、正反面 Markdown、分组/搜索、翻面/自评、复用 FSRS、关联原题/知识点、Anki APKG 导入导出（基础正反面字段兼容，复杂模板/媒体给出明确支持范围）。

### 学习统计与计划
- 维度：全局、题库、标签、知识点、学习档案；时间：全部/今日/近 7 日/近 30 日/自定义。
- 指标：累计答题、不同题目数、正确率、首次正确率、平均耗时、学习时长、覆盖率、未做/已掌握/薄弱/待复习数量、连续学习天数、高频错题、知识点掌握度、考试趋势、复习完成、热力图、30 日趋势。
- 学习计划：每日刷题/复习/分钟目标、考试日期倒计时、按剩余题量推荐每日任务；支持多学习档案独立统计与目标。
- 所有普通统计由本地 Room 数据计算，不依赖 AI；AI 周期报告只发送聚合统计摘要。

### AI 能力
- 模型配置：保留 OpenCode Go（默认 `https://opencode.ai/inference/go/openai/v1`、动态 `/models`、`x-opencode-session`、Token/费用/额度解析）及主流 OpenAI 兼容供应商；按任务绑定模型（答疑/结果分析/周期报告/批量任务/题库生成）；视觉/推理/结构化输出能力标记；连接测试；按任务参数；自定义请求头/请求体；错误详情；按日期/提供商/模型/任务 Token 统计与费用（提供商返回有效字段时）；配置导入导出默认排除 API Key；API Key 与 WebDAV 密码使用 Android Keystore AES-GCM 加密存储并平滑迁移旧明文。
- AI 答疑：流式输出/Markdown/表格/代码块/轻量 LaTeX 显示/基础 Mermaid 流程图渲染；重新生成、编辑历史提问创建分支、对话分支切换、切换模型、多模型并行对照、停止生成/失败重试、复制/分享、保存为独立解析/笔记/闪卡；快捷提示覆盖选项逐项分析、苏格拉底式引导、记忆口诀、闪卡生成、错因分析、相似题与举一反三。
- AI 批量任务中心：解析生成/补全、答案检查、格式修复、选项分析、标签与知识点提取、相似题、闪卡、记忆口诀、错因分析、翻译；按题库/题型/错题筛选创建；独立模型/提示词/并发/间隔/超时/费用上限；JSON 结构化输出（模型支持时）及严格提取校验；指数退避重试；WorkManager 后台执行与任务持久化；暂停/继续/取消/仅重试失败项；进度/失败详情/Token/费用；结果草稿预览与逐项确认应用/忽略；不擅自覆盖标准答案。
- AI 题库生成：从文本、Markdown/TXT/PDF/Word/Excel/图片 OCR 提取资料，配置题型/题量/难度/知识点生成结构化题目，JSON 校验、去重、预览后人工确认入库。
- 知识点管理：自动提取/批量关联、CRUD、层级父子、搜索、关联题目列表、知识点关系图、专项刷题入口（由知识点详情进入题目/AI 分析）。
- AI 学习分析：刷题结果分析、日/周/月/自定义周期报告、薄弱知识点、高频错误、考试趋势与复习建议（基于真实统计摘要）。

### 备份、同步与原生体验
- 完整备份：版本化格式、SHA-256 完整性校验、加密口令（PBKDF2-HMAC-SHA256 + AES-GCM）、默认排除 API Key/WebDAV 密码，仅在明确选择包含敏感配置时要求密码；自动备份间隔/保留数量；备份预览；选择类别（题库/学习记录/AI 任务/档案目标/设置）合并或覆盖恢复；数据库事务失败回滚。
- WebDAV 同步：手动/自动、分类同步、增量/哈希/ETag、合并策略、双端修改冲突检测、上传覆盖/下载覆盖/合并选项、连接测试、失败日志；不同步正在运行的 SQLite 文件，默认不含 API Key。
- Syncthing 兼容：可配置共享目录原子写入 `learnhelper-sync.json` 并双向合并；外部 JSON 题库共享目录兼容。
- Android 原生：Material 3 动态取色、浅色/深色/跟随系统、题干/选项/解析/聊天字体缩放、行距/阅读密度、沉浸刷题、自适应导航（大屏导航栏）、桌面小组件（今日学习/待复习/快捷继续）、App Shortcuts（继续刷题/错题本/智能复习/模拟考试）、每日学习/到期复习通知、TTS 朗读（题目/选项/答案/解析、语速/语言/自动朗读）、音量键/物理键盘翻题、手势翻题、图片加载、Markdown/LaTeX/Mermaid 统一渲染、Android 分享接收与分享导出、ChatGPT/自定义外部 AI 应用或链接跳转。

### 已删除功能
- 已彻底移除 Codex Bridge：删除 `bridge/CodexBridgeReceiver.kt`、Manifest Receiver/Intent Filter、相关协议/命令处理和仅服务 Bridge 的辅助字段；仓库中不再存在 `CODEX_BRIDGE` / `CodexBridgeReceiver` 引用。保留正常 Android 分享、ChatGPT 跳转与外部 JSON 题库同步。

## 技术栈与架构

- Kotlin 2.0.21 / Jetpack Compose / Material 3 / NavigationSuite（自适应导航）
- Room 2.6.1（KSP、Schema 导出、版本 4、无损 Migration 3→4、事务、索引/外键、协程 DAO；已移除 `allowMainThreadQueries` 与 `fallbackToDestructiveMigration`）
- OkHttp + Gson + 协程 Flow；WorkManager 后台任务；Android Keystore 加密
- Markdown: Markwon；OCR: ML Kit 中文文本识别；PDF 文本：PDFBox Android
- 架构：`MainActivity` Compose 根 + `LearnViewModel(StateFlow)` + `AppRepository`（业务/事务/持久化）+ `AppDatabase/DAOs` + `domain`（FSRS/题目判分纯逻辑）+ 专用管理器（导入导出、备份、WebDAV/Syncthing、GitHub 订阅、AI 批量任务、外部同步）
- 目录：
  - `app/src/main/java/com/kaori/learnhelper/data/`：Repository、数据模型、安全存储、导入导出、备份、同步、AI 任务、订阅
  - `data/db/`：Room Entities/DAOs/AppDatabase/Migration
  - `domain/`：FSRS 调度纯 Kotlin 实现
  - `network/`：OpenAI 兼容 API/SSE/结构化输出/用量解析
  - `ui/`：ViewModel、页面、组件、主题
  - `widget/`、`notify/`、`util/`：桌面小组件、通知/Worker、TTS
  - `app/src/main/assets/banks/`：内置执医题库与 manifest
  - `app/schemas/`：Room 导出 Schema（纳入版本控制）
  - `docs/`：JSON 格式 Schema/示例/说明
  - `app/src/test/`：JVM 单元测试（FSRS、判分、题型、选项乱序映射、哈希/稳定 ID、旧 JSON、AI 响应解析、Bridge 移除）
  - `app/src/androidTest/`：Room 迁移与数据库 CRUD/级联 Instrumentation 测试

## 数据库升级与兼容性

- 当前版本：Room `version = 4`，导出 schema `app/schemas/com.kaori.learnhelper.data.db.AppDatabase/4.json`。
- 提供显式 `MIGRATION_3_4`：
  - 保留旧表全部数据；为题目新增稳定 UUID（旧数据生成唯一 UUID，新数据使用确定性/持久化 UUID）、contentHash（迁移先写 legacy 标记，启动后后台补算真实内容哈希）、难度、多标签、知识点、来源/参考、分值、题组、扩展 JSON、归档/回收站字段。
  - 扩展错题本、聊天消息（分支/模型/软删）、刷题总结（会话/档案/模式/考试）；补齐缺省错题首次/最近时间。
  - 新建 20 张业务表（答题记录、题目进度、FSRS 调度/日志、会话/会话题目、预设、收藏、笔记、闪卡、学习档案/目标、AI 任务/子项、知识点/关联、题库版本、同步状态/日志）与全部索引/级联外键。
  - 保留旧题目/错题/聊天/总结数据；默认创建“默认学习档案”；无法恢复的字段如实使用缺省值，不伪造历史。
- 内置题库版本记录在 `builtin_banks` 偏好；首次升级将旧 `builtin_sysarch` 软删除到回收站而非静默丢失数据，新执医题库按增量 reconcile 导入。

## 权限说明

- `INTERNET`：用户配置的 AI API / GitHub 订阅 / WebDAV 同步。
- `READ/WRITE_EXTERNAL_STORAGE`（≤ API 29）与 `MANAGE_EXTERNAL_STORAGE`（API 30+，仅用于兼容共享题库目录 `Download/LearnHelperCodex` 的双向 JSON 同步；可选，不授权也可正常使用本地题库与 SAF 导入导出）。
- `POST_NOTIFICATIONS`（API 33+，仅用于用户启用的每日学习/到期复习提醒；应用内按需申请）。
- 未申请定位、相机、通讯录等无关权限；图片/文件通过系统选择器 SAF 访问。

## 构建与测试

环境要求：JDK 17+、Android SDK（compileSdk 36 / build-tools 36.0.0）、网络可用以拉取 Gradle 依赖。

```bash
./gradlew assembleDebug
./gradlew testDebugUnitTest
./gradlew compileDebugAndroidTestKotlin   # 或连接设备/模拟器后执行 connectedDebugAndroidTest
./gradlew lintDebug
```

- JVM 单元测试覆盖：FSRS 调度/边界/时区预测、题目判分（全题型）、选项乱序答案映射、稳定 ID 与内容哈希/相似度、旧版 JSON 兼容、AI JSON 响应解析、Codex Bridge 移除断言。
- Instrumentation 测试：Room 3→4 迁移保留旧数据与补全新表/索引/字段、数据库 CRUD 与级联删除（当前环境无 KVM/模拟器，未在设备上实际运行，仅确认编译通过）。
- 已知限制：Mermaid 仅内置基础流程图（graph/flowchart 节点/箭头）渲染，其他复杂图型以安全代码块显示；LaTeX 为本地轻量符号/上下标/分式转换，不执行脚本；APKG/PDF/DOCX/XLSX 为常用结构解析，复杂模板/版式需人工预览校对；OCR 依赖设备 ML Kit 模型可用性。
