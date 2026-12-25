# 扫描件 OCR 转文本方案

## 目标

上传扫描件 PDF → 检测无文本层 → 逐页视觉模型 OCR → 生成文本文档 → 走现有入库流水线 → 可检索。

不做通用格式转换（PDF→Word 等），只做「扫描件 → 文本」。

## 技术选型（已实测）

| 模型 | 耗时/页 | 中文识别 | 结论 |
|---|---|---|---|
| `Qwen/Qwen3-VL-8B-Instruct` | **2.6s** | 逐字正确（含标点数字） | **采用** |
| `PaddlePaddle/PaddleOCR-VL-1.5` | 14.1s | 逐字正确 | 备选 |

走 SiliconFlow（key 已配置），复用现有 `WebClient`，零新依赖、无 Python 侧车。

## 配置（application.yml）

```yaml
spring:
  servlet:
    multipart:
      max-file-size: 100MB
      max-request-size: 100MB

ocr:
  model: Qwen/Qwen3-VL-8B-Instruct
  dpi: 200
  concurrency: 4
  max-pages: 200
  max-file-size: 104857600
  text-threshold: 20
  page-retry: 1
  fail-ratio: 0.1
```

普通上传的 20MB 语义保留：`DocumentService.upload` 内显式校验 `> 20MB` 抛 `FILE_TOO_LARGE`。

## 后端

### 新增 `module/rag/client/VisionClient.java`

```java
@Service
@RequiredArgsConstructor
public class VisionClient {
    private final WebClient llmWebClient;
    private final SecretResolver secretResolver;

    public boolean available() { return secretResolver.embeddingKey() != null; }

    public String ocr(byte[] image, String mime) { ... }   // 返回识别文本，失败返回 null
}
```

- 请求体：`{model, messages:[{role:user, content:[{type:image_url,image_url:{url:"data:<mime>;base64,..."}},{type:text,text:"逐行识别图中中文文字，原样输出，不要翻译、不要解释、不要总结"}]}], max_tokens:2000}`
- 端点：`POST {siliconflow.base-url}/v1/chat/completions`，`Authorization: Bearer <SiliconFlow key>`
- 超时 60s，2 次尝试（沿用 `EmbeddingClient.call` 的重试写法）

### 新增 `module/ingestion/ocr/OcrService.java`

```java
String convert(byte[] pdf, int maxPages, Consumer<Integer> onProgress)   // 返回合并文本；不可用/失败抛 BusinessException
```

1. `PDDocument.load(pdf)` → `pageCount`；`> maxPages` 抛错
2. `PDFTextStripper.getText` 试提取 → 字符数 `>= text-threshold` 抛 `BusinessException(BAD_REQUEST, "该 PDF 已含文本层，请直接上传")`
3. 逐页 `PDFRenderer.renderImageWithDPI(i, dpi)` → `ImageIO.write(png)` → base64
4. 并发 `concurrency` 页（固定线程池 / `CompletableFuture`），单页失败重试 `page-retry` 次，仍失败计 `failedPages` 并跳过
5. `failedPages / pageCount > fail-ratio` → 抛 `BusinessException(DOC_PARSE_FAILED, "N/M 页识别失败")`
6. 按页序拼接，页间 `\n\n`；**不加页码标记**（避免污染分块与检索内容，引用定位到文档级——论文里作为 limitation 说明）

### 改动 `DocumentController`

```
POST /api/kb/{kbId}/documents/ocr     multipart file
```

同步段（请求线程内完成，保证快速失败）：
1. `kbAccessService.requireManage(kbId)`
2. 校验扩展名 `.pdf`、`size <= ocr.max-file-size`
3. `file.transferTo(临时文件)` → 读字节 → `OcrService` 的检测段（页数、文本层）
4. 建 `kb_document`：`title = 原名去扩展名`、`file_name = 原名 + ".ocr.txt"`、`file_type = .txt`、`parse_status = PARSING`、`uploader_id`、`content_hash = null`
5. 提交 `ingestionExecutor` 执行 OCR + 入库，返回该文档 VO（前端沿用现有轮询）

异步段：
1. OCR 转文本 → 落 `parse_log`（`parse_ms` 记 OCR 总耗时、`error_message` 记失败页数）
2. 文本转 UTF-8 字节 → `fileStorageService.upload(原名+".ocr.txt", bytes, kbId)` → 回填 `object_name`/`file_size`/`content_hash`
3. 删除临时文件（原扫描 PDF 不入库、不建记录 —— 73MB 扫描件无保留价值）
4. 调用现有 `ingestAsync(documentId)`（分块 → 向量 → 索引，走既有链路与降级逻辑）
5. 任一步失败 → `markFailed` + `parse_log.error_message`

## 前端

`api/index.ts`

```ts
ocr: (kbId: number, file: File) => {
  const fd = new FormData(); fd.append('file', file)
  return http.post(`/api/kb/${kbId}/documents/ocr`, fd, { headers: {'Content-Type':'multipart/form-data'}, timeout: 300000 })
}
```

`document/DocumentList.vue`

1. 上传按钮旁加「扫描件转文本」按钮（`el-upload` 的 `http-request` 走 `documentApi.ocr`）
2. 上传前预校验：`file.size > 100MB` → 提示"文件超过 100MB"；`!file.name.endsWith('.pdf')` → 提示"仅支持 PDF"
3. 普通上传补 20MB 预校验 → 提示"文件超过 20MB，请压缩或按章拆分"（避免 axios 报 Network Error）
4. 状态沿用现有 `PARSING/PARSED/FAILED` 映射，无需新增

## 文件清单

**新增 2**
```
backend/src/main/java/com/kb/module/rag/client/VisionClient.java
backend/src/main/java/com/kb/module/ingestion/ocr/OcrService.java
```

**改动 6**
```
backend/src/main/resources/application.yml          multipart 100MB + ocr 段
backend/src/main/java/.../document/controller/DocumentController.java   + /documents/ocr
backend/src/main/java/.../document/service/DocumentService.java         20MB 显式校验 + ocr 编排
frontend/src/api/index.ts                            + documentApi.ocr
frontend/src/views/document/DocumentList.vue         + 按钮 + 两处预校验
docs/功能迭代方案-v2.md                               追加本方案引用（可选）
```

**不动**：MinIO 配置、Lucene、数据库表结构（零 DDL，`parse_log` 复用现有列）

## 验收

1. `mvn test` 15/15、`vue-tsc --noEmit`、`eslint` 全过
2. **质量抽样**：手册前 3 页单独导出 PDF → 走 OCR → 人工逐行核对错字率（目标 >97%）
3. **端到端**：整本手册（73MB / 约 N 页）→ 状态 `PARSING → PARSED`、分块数、`parse_log.parse_ms`、`error_message` 空
4. **检索**：用条款关键词（如「旷课」「奖学金」）检索，命中分块内容与原文一致
5. **异常**：含文本层 PDF 走 OCR 接口 → 400 明确文案；超过 max-pages → 400；非 PDF → 400
6. **不回归**：普通上传（<20MB 文本 PDF）仍正常，20MB 以上普通上传仍被拒

## 风险与对策

| 风险 | 对策 |
|---|---|
| 表格/多栏排版串行、错字 | 抽样验证后再全量；论文中作为 limitation 与"原生文本 vs OCR 文本"检索质量对比实验 |
| 单页识别失败 | 重试 1 次，仍失败跳过并累计；失败比例 >10% 整体判失败 |
| SiliconFlow 限流 | 并发 4 + 2 次重试；遇 429 退避 |
| 内存 | 逐页渲染（200dpi A4 位图 ≈ 15MB）× 并发 4 ≈ 60MB 峰值，PDF 走临时文件不整份进内存 |
| 大文件上传失败无提示 | 前端预校验 + 后端 100MB 上限明确文案 |
| OCR 后仍不含文本（纯图片页/手写） | `pieces.isEmpty()` 走现有 `markFailed`，文案区分"OCR 未识别出文本" |

## 工时

| 阶段 | 工时 |
|---|---|
| VisionClient + OcrService（渲染/并发/重试/合并） | 0.5~0.75 天 |
| 端点 + 编排 + parse_log 接线 + 失败处理 | 0.5 天 |
| 前端按钮 + 两处预校验 + 联调 | 0.25 天 |
| 抽样验证 + 整本跑通 | 0.25~0.5 天 |
| **合计** | **1.5~2 天** |

## 实施顺序

```
1. application.yml（100MB + ocr 段）
2. VisionClient（先用样图单测调用链路）
3. OcrService（渲染→并发→合并）
4. DocumentController /documents/ocr + DocumentService 编排
5. 前端按钮 + 预校验
6. 手册前 3 页抽样验收 → 整本跑通
```
