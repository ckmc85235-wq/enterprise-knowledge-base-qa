# Docker Compose 一键部署

> 注意：本机未安装 Docker，本套编排为静态交付，装机后首次 `up` 前建议先 `docker compose config` 校验。

## 前置
- Docker Desktop（含 compose v2）
- `cp .env.example .env`，填 `KB_MASTER_KEY`（必填，`openssl rand -base64 48`），两个 API Key 按需

## 启动
```bash
docker compose up -d --build      # 首次构建约 5-10 分钟（Maven/Node 依赖层有缓存）
docker compose logs -f backend    # 看到 "Started KbApplication" 即就绪
```
访问 http://localhost:8081 ，默认账号 admin / admin123。Flyway 自动执行 V1-V4 建表，无需手工导 SQL。

## 常用运维
```bash
docker compose ps                 # 健康状态
docker compose logs backend       # 后端日志
docker compose down               # 停止（数据卷保留）
docker compose down -v            # 连数据一起清（慎用）
docker compose up -d --build      # 改代码后重建
```

## 已知口径
- 前端 nginx 已关缓冲，SSE 流式问答可正常输出
- MinIO/MySQL 数据落在 named volume（mysql-data / minio-data），升级镜像不丢数据
- `KB_ALLOW_USER_CREATE=false` 时仅 ADMIN 可建库（对应 KbService.create 开关）
