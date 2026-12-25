# 方案：弱引用检测 + 反馈按原因筛选 + 批量转库

## 一、弱引用检测（核心增量）

### 背景
现有"引用准确率"只校验角标是否存在（`CITE_HALLUCINATION`），不校验内容相关性。模型可能所有角标都有效，但答案跑偏——这是论文能写的深层增量。

### 实现
1. **后端**：在 `filterCited` 中检测"被使用但低分"的引用 → 标记为 weak
   - 阈值可配置（默认 0.5），低于则视为弱引用
   - 审计 `CITE_WEAK_REFERENCE`
   - 后台 `citationStats` 增加 `weakCitations` 统计
2. **前端**：管理后台仪表盘展示弱引用计数

### 改动文件
- `backend/src/main/java/com/kb/module/chat/service/ChatService.java`
- `backend/src/main/java/com/kb/module/chat/dto/ChatDtos.java`
- `backend/src/main/java/com/kb/module/admin/service/AdminService.java`
- `frontend/src/views/admin/AdminDashboard.vue`

---

## 二、反馈按原因筛选 + 批量转库

### 背景
上轮刚做完点踩理由（6 类 + 说明），但后台只能看分布、不能筛选、转库只能单条。让数据真正被用起来。

### 实现
1. **后端**：
   - `GET /api/admin/feedback?reason=WRONG_CONTENT` → 按原因筛选
   - `POST /api/admin/feedback/batch-to-kb` → 选中多条一次写入
2. **前端**：
   - 反馈列表加"原因筛选"下拉（同 LIKE/DISLIKE 并列）
   - 表格加多选框（`type="selection"`）
   - 顶部加"批量写入知识库"按钮

### 改动文件
- `backend/src/main/java/com/kb/module/admin/controller/AdminController.java`
- `backend/src/main/java/com/kb/module/admin/service/AdminService.java`
- `backend/src/main/java/com/kb/module/chat/dto/ChatDtos.java`
- `frontend/src/api/index.ts`
- `frontend/src/views/admin/AdminDashboard.vue`

---

## 三、执行顺序

1. 先做弱引用检测（后端为主，半天）
2. 再做反馈筛选+批量（前后端各改几处，半天）
3. 最后 E2E 验证 + 回归测试

总工作量约 1 天。
