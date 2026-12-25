# 企业智能知识库问答系统

面向企业内部文档的智能问答系统：文档入库后自动解析、分块、向量化，提问时双路召回相关片段，由大模型生成带引用溯源的回答；知识库里没有依据的问题明确拒答，不编造。

在线演示：https://mckol.duckdns.org

## 功能

- **文档入库**：上传后自动解析、分块、建索引（实测一份制度文档约 1 分钟完成）
- **混合检索**：Lucene BM25 关键词检索 + bge-m3 向量检索双路召回，融合重排
- **引用溯源**：回答标注引用片段，可点开核对原文
- **库外拒答**：超出知识库范围的问题直接说明无依据
- **权限与审计**：成员权限、待审批、操作日志、提问历史
- **反馈沉淀**：用户反馈可沉淀回知识库

## 技术栈

- 后端：Spring Boot 3.2.5、MyBatis-Plus
- 检索：Apache Lucene 9.11（BM25 + HNSW 向量）
- 模型：bge-m3 向量化、DeepSeek Chat 流式问答
- 存储：MySQL、Redis、MinIO
- 前端：Vue 3、TypeScript、Element Plus

## 架构流程

文档上传 → 解析 → 分块 → bge-m3 向量化 → Lucene 建索引
提问 → BM25 + 向量双路召回 → 融合重排 → DeepSeek 基于片段生成回答 → 引用溯源 / 库外拒答

## 目录

- `backend/`：Spring Boot 后端
- `frontend/`：Vue 3 前端
- `eval/`：检索与问答评测记录
- `docs/`：设计与测试文档
- `compose.yaml`：Docker Compose 一键部署

## 本地运行

1. 复制 `.env.example` 为 `.env`，填入 `KB_MASTER_KEY`、`KB_JWT_SECRET`（32 位以上随机串），可选填 DeepSeek / SiliconFlow API Key。
2. 执行 `docker compose up -d --build`，访问 http://localhost:8081
3. 初始管理员账号 `admin` / `ChangeMe_2026!`，首次登录后立即修改。
4. compose 中的 MySQL / MinIO 口令仅为本地开发默认值，部署到公网前务必修改。

## 测试验证

- 自建测试集完成 13 组参数对照实验与 82 条越权断言
- 六轮攻击测试共 110 项检查，发现并修复 10 个真实问题

## 说明

本仓库为毕业设计展示仓库。上传代码前已排除 .env、密钥、数据库备份与真实用户数据。
