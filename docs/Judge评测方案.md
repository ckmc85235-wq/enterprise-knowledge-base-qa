# LLM-as-judge 忠实度评测方案

## 一、实现目标（交付物）

| # | 交付物 | 用途 |
|---|---|---|
| 1 | **判官跑批**：对冻结题集逐题重新生成答案并打分，输出 CSV | 论文第 5 章数据源 |
| 2 | **对照表 A**：BM25 / 混合检索 / 混合+重排 三组的忠实度、相关性均值 + 命中率 | 论证混合检索与重排的价值 |
| 3 | **对照表 B**：重排 off / on 的同一批答案对比 | 论证重排代价与收益 |
| 4 | **20 条人工抽检报告**：judge 分 vs 人工分的一致率 | 证明判官可信，回应"自己给自己打分"的质疑 |
| 5 | 成本与耗时统计（token、金额、每题耗时） | 论文"成本"一节 |

**为什么要做**：关键词命中率已到 96~100% 天花板，只能衡量"检索到没检索到"，衡量不了"答案对不对"。重排的零命中率增益必须靠判官指标才能判断是真无收益还是指标不敏感。

## 二、核心设计决策

| 决策 | 选择 | 理由 |
|---|---|---|
| **判官模型** | SiliconFlow 上的 Qwen（yml 可配，建议 `Qwen/Qwen3.6-27B`） | 与生成端 DeepSeek **异源**，避免自评偏差；这是评审必问点 |
| **答案来源** | 跑批时**重新生成**，不用历史消息 | 历史消息的配置/题集/语料不一致，无法做分组对照 |
| **是否给判官看标准答案** | **不给** | 给了就变成测 correctness；忠实度只看"答案是否被引用片段支持" |
| **检索配置组** | 3 组：`BM25`(vector=F) / `混合`(vector=T, rerank=F) / `混合+重排`(vector=T, rerank=T) | 3×50=150 次生成，覆盖两篇对照表 |
| **缓存** | 跑批时**禁用问答缓存** | 否则命中缓存会回放旧答案，污染分组对照 |
| **拒答样本** | 单列「正确拒答率」，**不混入**忠实度均值 | 拒答样本没有忠实度可言，混进去会虚高 |
| **执行方式** | 异步任务 + 轮询（复用 `llmExecutor`；任务状态放内存 Map，**零 DDL**） | 150 次生成 + 150 次打分 ≈ 15~25 分钟，同步必超时 |

## 三、实际过程（7 步）

### 步骤 1：提交评测任务
```
POST /api/admin/judge/run?kbId=6
body: { "dataset": "qa_set.json", "groups": ["bm25","hybrid","hybrid_rerank"], "limit": 0 }
→ 200 { "taskId": "j-20261004-1", "total": 150 }
```
`limit=0` 表示全量；试点时传 `limit=20`（每组前 20 题）先验证链路。

### 步骤 2：逐题生成（每题 3 组配置各一次）
对每条 `(question, keyword)`：
1. `retrievalService.retrieve(kbId, question, vector, rerank)` 按组配置取 top-5 片段
2. `llmClient.complete(...)` **非流式**生成答案（复用现有 PromptBuilder，含引用角标）
3. 记录：命中（答案或片段是否含 keyword）、引用列表、token 数、耗时

> 说明：与线上一致，走同一套 Prompt/PromptBuilder，保证评测结果能代表真实系统。

### 步骤 3：判官打分
对每条 `(问题, 引用片段, 答案)` 调 judge 模型，一次调用返回 JSON：
```json
{
  "faithfulness": 1-5,
  "relevancy": 1-5,
  "unsupported_claims": ["答案中无法在片段里找到依据的断言"],
  "verdict": "supported | partially_supported | unsupported | no_answer",
  "reason": "一句话依据"
}
```

**judge prompt 要点**
- 输入只给：问题 + 编号片段 + 答案（**不含标准答案**）
- 给分档写清楚（必须防"和稀泥"都给 4~5 分）：
  - 5 = 每条断言都能在片段中找到依据，且直接回答问题
  - 4 = 断言有依据，但漏掉片段中的关键细节
  - 3 = 大部分有依据，个别小断言无依据
  - 2 = 有明显无依据的断言（部分编造）
  - 1 = 主要结论无依据 / 与片段矛盾
- 强制要求：`unsupported_claims` 为空时必须解释为什么（抑制偷懒）
- 温度 0，输出必须是 JSON（解析失败重试 1 次，仍失败记 `judge_error` 单列）

### 步骤 4：落库与进度
- 每组每题生成一行结果，写入 `eval/judge-{taskId}.csv`（UTF-8，含题号/组别/问题/答案/命中/引用片段数/faithfulness/relevancy/verdict/token/耗时）
- 任务状态内存 Map：`{taskId, total, done, status, startedAt}`

### 步骤 5：轮询
```
GET /api/admin/judge/{taskId}
→ { "status":"RUNNING|DONE|FAILED", "done": 87, "total": 150, "csv": "eval/judge-j-xxx.csv" }
```

### 步骤 6：汇总对照表
任务结束时同时输出汇总 JSON（便于前端出图，也便于直接抄进论文）：
```
组别           题数  命中率  忠实度均值  相关性均值  拒答率  平均耗时  总token
BM25            50   96.0%    ?           ?          ?       ?         ?
混合            50   98.0%    ?           ?          ?       ?         ?
混合+重排        50   98.0%    ?           ?          ?       ?         ?
```

### 步骤 7：人工抽检
- 从 150 条里**固定随机种子**抽 20 条 → 导出 `eval/judge-sample-20.csv`（只保留问题/片段/答案/判官分，隐藏理由）
- 人工独立打分 → 计算：
  - 完全一致率、±1 分内一致率（目标 ≥80%）
  - 若 ±1 一致率 <80% → 调整 judge prompt 或换更大模型（yml 一行）
- 抽检表作为论文附录

## 四、指标定义（写进论文的表述）

| 指标 | 定义 | 计算 |
|---|---|---|
| **忠实度 Faithfulness** | 答案中的事实断言是否都能在检索片段中找到依据 | judge 1~5 分的组内均值（**排除拒答样本**） |
| **相关性 Relevancy** | 答案是否切题、覆盖问题要点 | 同上 |
| **正确拒答率** | 库中无答案时是否明确说"没有足够信息" | 拒答样本中 verdict=no_answer 的比例 |
| **引用准确率** | 角标是否指向真实存在的片段 | 现有 `/api/admin/citation-stats` 的 accuracy |
| **命中率** | 检索是否召回含标注关键词的片段 | 现有 experiment 指标（保留做交叉验证） |
| **成本** | 每题生成/打分的 token 与耗时 | CSV 聚合 |

> 论文表述建议："关键词命中率反映检索召回能力，忠实度反映生成可靠性，两者互补"——正好解释为什么需要两套指标。

## 五、成本与耗时预估

| 项 | 量 | 预估 |
|---|---|---|
| 生成 | 150 次（3 组 × 50 题） | DeepSeek ≈ 18 万 token，**余额 2.14 元需先确认** |
| 打分 | 150 次 | Qwen ≈ 25 万 token，费用几毛钱 |
| 耗时 | 串行 | 150 × (生成 2~5s + 打分 2~4s) ≈ 15~22 分钟 |
| 建议 | 先 `limit=20` 试点（60 次调用，约 6 分钟）验证链路与分数分布，再全量 | |

## 六、文件清单

**新增 3**
```
backend/.../module/admin/service/JudgeService.java        跑批编排 + judge prompt + CSV 输出
backend/.../module/admin/dto/JudgeDtos.java               任务状态、单题结果、汇总 VO
eval/judge-*.csv                                          （运行时产出）
```

**改动 4**
```
backend/.../module/admin/controller/AdminController.java  + POST /api/admin/judge/run、GET /api/admin/judge/{taskId}
backend/.../module/rag/client/LlmClient.java              + judgeComplete(prompt)（指定模型、温度0、JSON 输出）
backend/src/main/resources/application.yml                + judge.model / judge.limit / judge.temperature
frontend/src/views/admin/AdminEval.vue                    （可选）加"运行判官评测"按钮 + 均值表格
```

**复用不动**：RetrievalService、PromptBuilder、CitationParser、eval/qa_set.json、parse_log 表结构（**零 DDL**）

## 七、验收标准

1. `limit=20` 试点跑通：CSV 有 60 行、无 `judge_error`、分数分布不是清一色 5 分
2. 全量 150 行完成，三组汇总表数值自洽（题数一致、拒答样本单列）
3. **人工抽检 ±1 分一致率 ≥ 80%**
4. 判官分数能区分组别：若"混合+重排"的忠实度显著高于"混合"，则重排价值成立；若三组几乎相同，如实报告"重排在本题集上无显著收益"（负结果也是论文内容）
5. 成本与耗时记录完整

## 八、风险与应对

| 风险 | 应对 |
|---|---|
| 判官给分普遍偏高（和稀泥） | prompt 写死分档 + 强制解释 + 人工抽检卡 80%；不行就换更大的 Qwen |
| 天花板效应：忠实度也都在 4.5+ | 单列「难题子集」（10 条难题）的分数做对比；必要时把易题/难题比例倒过来 |
| DeepSeek 余额不足 | 先跑 `limit=20`；或生成端临时改用 SiliconFlow 的 DeepSeek 托管版本（yml 可配） |
| 150 次调用撞网络抖动 | 复用 VisionClient 的退避重试写法；单题失败记 `judge_error` 不中断整批 |
| 判官与生成端同为中文模型仍有共谋倾向 | 已用异源；另外可加第二个判官（GLM）做交叉验证（可选） |

## 九、实施顺序

```
1. yml 加 judge 段（model/limit/temperature）
2. LlmClient.judgeComplete（温度0 + JSON 输出 + 重试）
3. JudgeService：单题 3 组生成 → 打分 → 写 CSV（先只跑 1 题打通）
4. AdminController 两个端点 + 内存任务表
5. limit=20 试点 → 抽检 5 条人工核对 → 调整 prompt
6. 全量 150 题 → 汇总三组表 → 论文取数
7. （可选）前端按钮 + 均值表格
```
