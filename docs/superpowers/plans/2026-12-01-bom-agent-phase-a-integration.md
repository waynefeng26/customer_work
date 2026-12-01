# BOM Agent Phase A — 接入层实施计划

日期：2026-12-01
前置：P1~P6 后端完成（329 测试通过，提交 `6025d20c`）
目标：BOM Agent 接入 admin 管理平台，用户登录后可使用 BOM 转换功能

---

## 架构现状

```
                admin-web (5174)
                     │  baseURL = /api
                     ▼
         Vite dev proxy → localhost:8082
                     │
         ┌───────────┴───────────┐
         ▼                       ▼
   admin-server (8082)    bom-server (8083)
   ┌──────────────┐       ┌──────────────┐
   │ 用户/权限/菜单│       │ BOM 转换 API │
   │ Sa-Token 签发 │       │ Sa-Token 验证 │
   │ Redis 写会话  │       │ Redis 读会话  │
   └───────┬──────┘       └──────────────┘
           │   共享 Redis（sa-token 会话）
           └────────────────────┘
```

**已有共享**：Sa-Token 登录态（同 Redis、同 token-name）、租户隔离（`SaTokenTenantResolver`）、MinIO 文件存储

**缺失**：
1. admin-web 没有 BOM 页面路由和组件
2. admin-server 权限表没有 `bom:*` 权限码
3. admin-web 请求只代理到 `:8082`，BOM API 在 `:8083`
4. 网关没有 BOM 路由规则
5. BOM server 没有注册到 Nacos

---

## 接入方案选择

### 开发环境（admin-web dev server）

admin-web 的 Vite `server.proxy` 当前只代理 `/api → localhost:8082`。
BOM API 路径是 `/api/bom/**`，有两种方案：

| 方案 | 实现 | 优点 | 缺点 |
|---|---|---|---|
| **A. 双 proxy** | vite proxy 加一条 `/api/bom → localhost:8083/api/bom` | 零侵入 BOM server | 仅 dev 有效，生产需另配 |
| **B. admin 反代** | admin-server 加一个 Spring 路由转发 `/api/bom → bom-server:8083` | dev/prod 统一 | admin 耦合 BOM |

**选择方案 A**：Vite proxy 加一条 BOM 路由（优先匹配），生产环境走网关。

### 生产环境（Spring Cloud Gateway）

网关加一条路由：`/bom/** → lb://customer-bom-server`（`StripPrefix=1`），
或固定地址 `http://bom-server:8083`（BOM 不注册 Nacos 时用固定 URI）。

**选择**：先用固定 URI（不加 Nacos 依赖），后续按需切换 `lb://`。

---

## 任务分解

### Task 1: admin-server 权限种子数据（Flyway V110）

在 `customer-admin-server` 添加 Flyway 迁移脚本，插入 BOM 菜单和权限码。

**新增权限树**：

```
系统管理(1)
AI 配置(2)
智能体工作区(3)
BOM 转换(新增, id=自动)              ← 一级菜单, type=1, path=/bom
  ├── BOM 任务管理(新增)              ← 二级菜单, type=1, path=/bom/jobs
  ├── BOM 审核管理(新增)              ← 二级菜单, type=1, path=/bom/review
  │     ├── 创建任务 bom:create       ← 按钮权限, type=2
  │     ├── 审核 bom:review           ← 按钮权限, type=2
  │     └── 管理 bom:admin            ← 按钮权限, type=2
```

**文件**：`customer-admin-server/src/main/resources/db/migration/V110__bom_agent_menu_permission.sql`

```sql
-- BOM 转换 Agent 菜单与权限码
-- 一级菜单
INSERT INTO sys_permission (parent_id, perm_name, perm_code, type, path, icon, sort)
VALUES (0, 'BOM 转换', 'bom', 1, '/bom', 'Document', 4);

SET @bom_root_id = LAST_INSERT_ID();

-- 二级菜单
INSERT INTO sys_permission (parent_id, perm_name, perm_code, type, path, sort) VALUES
    (@bom_root_id, '任务管理', 'bom-jobs', 1, '/bom/jobs', 1),
    (@bom_root_id, '审核管理', 'bom-review', 1, '/bom/review', 2);

-- 按钮权限（挂在任务管理下）
SET @bom_jobs_id = (SELECT id FROM sys_permission WHERE perm_code = 'bom-jobs');
INSERT INTO sys_permission (parent_id, perm_name, perm_code, type, sort) VALUES
    (@bom_jobs_id, '创建BOM任务', 'bom:create', 2, 1),
    (@bom_jobs_id, '审核BOM',     'bom:review', 2, 2),
    (@bom_jobs_id, 'BOM管理',     'bom:admin',  2, 3);
```

**验证**：admin 启动后超管能在角色权限里看到 BOM 菜单分组和 3 个权限码。

---

### Task 2: admin-web Vite proxy 增加 BOM 路由

**修改文件**：`customer-admin-web/vite.config.ts`

在 `server.proxy` 中新增一条 BOM 专用代理（必须排在通用 `/api` 之前）：

```typescript
proxy: {
  // BOM Agent API（优先匹配，转发到 bom-server:8083）
  '/api/bom': {
    target: 'http://localhost:8083',
    changeOrigin: true,
  },
  // 其余 admin API
  '/api': {
    target: 'http://localhost:8082',
    changeOrigin: true,
  },
},
```

**验证**：`curl http://localhost:5174/api/bom/health` 能到达 bom-server。

---

### Task 3: admin-web 前端页面 — BOM 任务列表

**新建文件**：`customer-admin-web/src/views/bom/BomJobManage.vue`

功能：
- 任务列表（分页表格），调用 `GET /api/bom/jobs`
- 新建任务：上传 Excel → 创建任务（`POST /api/bom/files` → `POST /api/bom/jobs`）
- 任务详情：查看状态、匹配结果（`GET /api/bom/jobs/{uuid}/results`）
- 下载审核 Excel（`GET /api/bom/jobs/{uuid}/review-file`）
- 下载最终 BOM（`GET /api/bom/jobs/{uuid}/final-file`）

UI 组件（Element Plus）：
- `el-table` 任务列表（jobUuid、客户编码、状态标签、创建时间、操作按钮）
- `el-upload` 文件上传（拖拽区域）
- `el-dialog` 创建任务表单（customerCode、projectNo、bomType、dept）
- `el-tag` 状态标签（颜色映射：COMPLETED=绿、REVIEW_READY=橙、FAILED=红）
- 操作列按钮：查看结果 / 下载审核 / 上传审核 / 下载最终 BOM

**新建文件**：`customer-admin-web/src/api/bom.ts`

```typescript
import { request } from './request'

export const bomApi = {
  uploadFile: (file: File) => {
    const fd = new FormData()
    fd.append('file', file)
    return request({ url: '/bom/files', method: 'post', data: fd })
  },
  createJob: (data: { fileUuid: string; customerCode: string; projectNo: string; bomType: string; options: any }) =>
    request({ url: '/bom/jobs', method: 'post', data }),
  listJobs: (page = 1, pageSize = 20) =>
    request({ url: '/bom/jobs', method: 'get', params: { page, pageSize } }),
  getJob: (uuid: string) =>
    request({ url: `/bom/jobs/${uuid}`, method: 'get' }),
  getResults: (uuid: string, page = 1, pageSize = 50) =>
    request({ url: `/bom/jobs/${uuid}/results`, method: 'get', params: { page, pageSize } }),
  downloadReviewFile: (uuid: string) =>
    request({ url: `/bom/jobs/${uuid}/review-file`, method: 'get', responseType: 'blob' }),
  uploadReview: (uuid: string, file: File) => {
    const fd = new FormData()
    fd.append('file', file)
    return request({ url: `/bom/jobs/${uuid}/review`, method: 'post', data: fd })
  },
  downloadFinalFile: (uuid: string) =>
    request({ url: `/bom/jobs/${uuid}/final-file`, method: 'get', responseType: 'blob' }),
  cancelJob: (uuid: string) =>
    request({ url: `/bom/jobs/${uuid}/cancel`, method: 'post' }),
  retryJob: (uuid: string) =>
    request({ url: `/bom/jobs/${uuid}/retry`, method: 'post' }),
}
```

---

### Task 4: admin-web 前端页面 — BOM 审核管理

**新建文件**：`customer-admin-web/src/views/bom/BomReviewManage.vue`

功能：
- 待审核任务列表（筛选 status=REVIEW_READY）
- 一键下载审核 Excel
- 上传审核结果 Excel
- 审核结果预览（上传后展示 validRows/invalidRows/warnings）
- 审核历史查看

UI 组件：
- `el-table` 待审核列表
- `el-upload` 拖拽上传审核 Excel
- `el-result` 审核结果展示（成功/部分失败/全部无效）
- `el-descriptions` 审核详情（审核人、时间、统计）

---

### Task 5: admin-web 路由注册

**修改文件**：`customer-admin-web/src/router/component-map.ts`

```typescript
// BOM 转换
'/bom/jobs': () => import('@/views/bom/BomJobManage.vue'),
'/bom/review': () => import('@/views/bom/BomReviewManage.vue'),
```

菜单系统通过 `fetchMenuRoutes()` 从后端拉取权限树，`registerRoutes()` 自动匹配
`staticRouteComponents` 中的 path → component 映射，动态注册到 Vue Router。

**所以只要**：
1. Task 1 的 Flyway 插入了 `path=/bom/jobs` 和 `path=/bom/review` 的菜单记录
2. Task 5 在 `component-map.ts` 注册了对应组件

**菜单就会自动出现在左侧导航栏**（admin 的菜单轮询 2 秒刷新一次）。

---

### Task 6: 网关 BOM 路由（生产环境）

**修改文件**：`customer-work-gateway/src/main/resources/application.yml`

```yaml
routes:
  # BOM Agent API（固定地址，不走 Nacos lb://）
  - id: customer-bom-server
    uri: ${BOM_SERVER_URI:http://localhost:8083}
    predicates:
      - Path=/bom/**
    filters:
      - StripPrefix=1
  # ... 现有 admin/app 路由
```

请求路径示例：
- 浏览器 → `网关:8888/bom/api/bom/jobs` → `bom-server:8083/api/bom/jobs`

**注意**：前端生产环境的 `VITE_API_BASE_URL` 需要指向网关，或通过 nginx 分流。

---

### Task 7: BOM 健康检查端点

BOM server 已有 `/actuator/health`，但需要一个不需要登录的简单健康检查端点
（`BomSecurityConfig` 排除了 `/actuator/**`，所以 actuator 已经可用）。

**验证**：确认 `GET /actuator/health` 返回 `{"status":"UP"}`。

如果需要额外的业务健康检查：

**已有文件**：`customer-bom-server/src/main/java/com/richard/fyoung/bom/api/HealthController.java`

确认此端点在 `BomSecurityConfig` 的排除路径中。

---

### Task 8: 端到端联调验证

**验证清单**：

1. **登录态共享**
   - 在 admin-web 登录 → 拿到 token
   - 用同一 token 调 `GET /api/bom/jobs` → 返回 200（不是 401）

2. **权限控制**
   - 超管角色 → BOM 菜单可见、所有 BOM API 可访问
   - 运营角色未勾选 `bom:create` → `POST /api/bom/files` 返回 403
   - 运营角色勾选 `bom:create` → 上传成功

3. **租户隔离**
   - 租户 A 创建的任务，租户 B 看不到

4. **完整业务流程**
   - 上传 Excel → 创建任务 → 状态自动推进（需现有匹配服务可用）
   - 或：手动推到 REVIEW_READY → 下载审核 Excel → 填写审核 → 上传 → 下载最终 BOM

---

## 任务依赖关系

```
Task 1 (Flyway 权限)  ──┐
                        ├──→ Task 5 (路由注册) ──→ Task 8 (联调)
Task 2 (Vite proxy)   ──┤
                        │
Task 3 (任务页面)     ──┤
Task 4 (审核页面)     ──┘
                       
Task 6 (网关路由)     ── 独立，生产部署时才需要
Task 7 (健康检查)     ── 独立，验证确认即可
```

**关键路径**：Task 1 → Task 5 → Task 3/4（并行） → Task 8

---

## 工作量估算

| 任务 | 预估 | 说明 |
|---|---|---|
| Task 1: Flyway V110 | 0.5h | SQL 种子脚本 |
| Task 2: Vite proxy | 0.2h | 加一行配置 |
| Task 3: BomJobManage.vue + bom.ts | 3h | 核心页面，含上传/列表/详情 |
| Task 4: BomReviewManage.vue | 2h | 审核流程页面 |
| Task 5: component-map.ts | 0.1h | 两行映射 |
| Task 6: Gateway 路由 | 0.3h | YAML 配置 |
| Task 7: 健康检查 | 0.2h | 确认验证 |
| Task 8: 端到端联调 | 1.5h | 多场景验证 |
| **合计** | **~8h** | |

---

## Phase B 待办（生产就绪，本计划不执行）

- **B1**: BOM 配置管理页面（L4 策略、MPN 规则、MFR 别名等在 admin-web 中 CRUD 管理）
- **B2**: Docker Compose 多服务编排（admin + bom + gateway + mysql + redis + minio）
- **B3**: 初始数据脚本（`bom_l4_match_profile` / `bom_attr_unit_pair` / `bom_value_alias` 等配置表种子数据）
