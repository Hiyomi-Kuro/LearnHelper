# 题库 JSON 格式与导入导出

## 兼容性

- **旧版数组格式**（`[{...}, {...}]`）继续直接支持，原有字段 `tag`、`number`、`question`、`options`、`answer`、`type`、`explanation`、`year`、`month` 无需修改。
- **新版 v2 格式**可通过数组或 `{ "schemaVersion": 2, "kind": "questionBank", "name": "...", "questions": [...] }` 表达。完整 JSON Schema 见 `docs/question-schema-v2.json`，示例见 `docs/question-example-v2.json`。
- 导入时自动识别丁香园导出对象格式（顶层 `题目` 数组）。
- 内置执医题库、外部共享目录同步、GitHub 订阅与备份均兼容旧 JSON 文件。

## 扩展字段

| 字段 | 说明 |
| --- | --- |
| `uuid` | 不可变稳定题目 ID（UUID）。编辑题干、标签、题号、解析或移动题库都不改变。旧数据升级时在迁移中生成，并可用 legacy stringId / contentHash 辅助匹配。 |
| `type` | `single`、`multi`、`judge`、`fill`、`short`、`matching`、`sorting`、`cloze`、`case`、`shared_options`、`image`。缺省为 `single`。 |
| `difficulty` | 1–5，默认 3。 |
| `tags` / `knowledgePoints` | 多标签/知识点数组（也支持 CSV 用 `|` 分隔）。 |
| `score` | 题目分值，默认 1。 |
| `groupId` | 共用题干/共用备选答案题组 ID。 |
| `extraJson` | 题型专属数据，如 `sharedStem`、`sharedOptions`、`pairs`、`order`。 |
| `media` / `mediaJson` | 图片或媒体资源 URI 列表。 |
| `source` / `reference` | 来源与参考资料。 |
| `isArchived` / `sortOrder` | 归档和手动排序。 |

## 答案格式

- 单选：`A`；多选：`ABC`；判断：`A`（正确）/`B`（错误）。
- 填空/完形：多空使用 `;;` 分隔，同一空多个可接受答案使用 `|` 分隔，例如 `70|60-80;;左心室`。按空计分并支持部分得分。
- 配对：如 `A-1,B-2`；排序：如 `B>A>C`。
- 简答题：`answer` 为参考答案，需人工自评；可选 AI 辅助评分仅作参考。

## 导入导出能力

- 支持导入：JSON、CSV、TSV、XLSX、DOCX、PDF（本地文本提取）、TXT、Markdown、Anki APKG、图片 OCR、剪贴板文本、Android 分享菜单。
- 导入流程：文件识别 → 解析 → 格式转换 → 校验 → 预览（可编辑/移除）→ 冲突策略（合并/覆盖/追加/跳过重复）→ 事务写入；支持多文件批量与取消。
- 支持导出：JSON（保留 UUID/扩展字段）、CSV、TSV、XLSX、DOCX、PDF、TXT、Markdown、Anki APKG（闪卡）。
- 非结构化资料（PDF/Word/图片）解析失败会明确提示，不会伪造成功；AI 生成题目需人工预览确认后保存。
