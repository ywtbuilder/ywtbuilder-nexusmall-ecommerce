---
owner: frontend
updated: 2026-11-29
scope: mall-v3
audience: dev,ops
doc_type: analysis
---
# 开发模式 vs 生产模式性能差距分析

> 文档导航：返回 [docs/README.md](README.md) | 关联 [13_localhost_8091_slow_diagnosis](13_localhost_8091_slow_diagnosis_2026-02-26.md)

## 1. 问题摘要

2026-02-28 的开发模式记录里，访问 `http://localhost:8091/` 后，浏览器等了 **32–36 秒**才发起首页商品请求 `/home/content`。

当时首页在 Vue 组件挂载后才发起请求。开发模式测的是冷缓存，生产模式浏览器测的是热缓存。两组数据能定位请求发起前的等待，但无法单独量出开发模式或缓存各自造成的耗时。

下文耗时均来自当时的版本。当前买家端在进入首页时开始请求商品，与页面组件加载并行。当前生产前端的入口见第 3 节，本次调整未做浏览器复测。

---

## 2. 五维度对比表

### 2.1 维度一：启动方式与运行形态

| 指标 | Dev 模式 | Prod 模式 |
|------|---------|-----------|
| 启动脚本 | `restart-fe.ps1` → `pnpm dev:app` → Vite CLI | `start-fe-prod.ps1` → `vite build` → `serve-static-proxy.mjs` |
| 运行时 | Vite 7.3.1 dev server (ES Module Transform) | Node.js 静态文件服务器 (预构建产物) |
| HMR | ✅ 启用 (`/@vite/client` + WebSocket) | ❌ 无 |
| 模块格式 | 原始 ES Modules (按需编译，无打包) | 预打包 chunks (tree-shaken + minified) |
| 当前菜单入口 | 36 启动开发前端，37 重启开发全栈 | 4 启动两个生产前端，1 或 5 重启生产全栈 |

**证据**：Dev HTML 包含 `<script type="module" src="/@vite/client">` 和 `<script type="module" src="/src/main.ts">`；Prod HTML 只包含 `<script src="/assets/index-BmTGcA76.js">`。

### 2.2 维度二：构建与资源形态

| 指标 | Dev 模式 | Prod 模式 |
|------|---------|-----------|
| 构建时间 | 0（按需编译） | 3.35s（全量 `vue-tsc + vite build`） |
| JS 文件数 | 18+ 个 ES Module（逐请求编译） | 10 个 chunk（预打包） |
| 主 JS 体积 | 228,516 bytes（HomeView.vue 单文件） | 172,880 bytes（全部 vendor + app 压缩后） |
| CSS 体积 | 33,311 bytes（HomeView scoped CSS） | 211,756 bytes（全量合并） |
| 总传输量（首次） | ~233 KB（未压缩） | ~122 KB（gzip 后：JS 67KB + CSS 55KB） |
| gzip 压缩 | ❌ 无 | ✅ 启用（level 6，61% 压缩率） |
| 缓存策略 | 无缓存头 | `immutable, max-age=31536000`（哈希文件名） |

**证据**：
- Dev 资源列表：`/src/main.ts`(300B) + `/src/App.vue`(300B) + ... + `/src/views/HomeView.vue`(**228,516B**) = 18 个模块请求
- Prod curl 测量：`index-BmTGcA76.js` 23ms / 172,880B；`index-C17ars-w.css` 23ms / 211,756B

### 2.3 维度三：首页 API 时序（关键差距）

| 指标 | Dev 模式 | Prod 模式 | 差距 |
|------|---------|-----------|------|
| FCP | 4,424–4,912 ms | 3,040–4,852 ms | ~1.1x |
| **homeApi 发起时间** | **32,269–35,631 ms** | **3,059–4,872 ms** | **⚠️ 7–8x** |
| homeApi 网络耗时 | 45–69 ms | 46–84 ms | 相同 |
| homeApi 响应体积 | 35,912 bytes | 35,912 bytes | 相同 |
| 首页内容渲染完成 | **>50 秒** | **~5 秒** | **⚠️ 10x+** |

**证据**（3 轮 Dev 测量）：

| 轮次 | FCP (ms) | homeApi Start (ms) | homeApi End (ms) | 等待时长 |
|------|----------|---------------------|-------------------|---------|
| Dev-1 | 4,868 | 32,944 | 33,006 | **32.9s** |
| Dev-2 | 4,912 | 35,631 | 35,700 | **35.6s** |
| Dev-3 | 4,424 | 32,269 | 32,314 | **32.3s** |

**证据**（4 轮 Prod Warm 测量）：

| 轮次 | FCP (ms) | homeApi Start (ms) | homeApi End (ms) | 等待时长 |
|------|----------|---------------------|-------------------|---------|
| Warm-1 | 3,968 | 3,982 | 4,035 | **4.0s** |
| Warm-2 | 4,456 | 4,462 | 4,513 | **4.5s** |
| Warm-3 | 4,852 | 4,872 | 4,918 | **4.9s** |
| Warm-4 | 4,740 | 4,751 | 4,816 | **4.8s** |

两组记录里，首页接口发出后都在百毫秒内返回。主要差距发生在浏览器发请求之前。

### 2.4 维度四：浏览器与缓存行为

| 指标 | Dev 模式 | Prod 模式 |
|------|---------|-----------|
| HTML cache-control | 无（Vite 默认） | `no-cache`（每次验证） |
| JS/CSS cache-control | 无（动态编译产物） | `immutable, max-age=31536000` |
| 二次访问 JS 传输 | 需重新编译 | 0 bytes（磁盘缓存命中） |
| E-Tag | 无 | 有（基于文件哈希） |
| Content-Encoding | 无 | gzip |

**证据**：Prod Warm 测量 `jsTotalTransfer: 0`，`decodedBodySize: 172,880` — 全部从磁盘缓存读取。

### 2.5 维度五：主线程负载

| 指标 | Dev 模式 | Prod 模式 |
|------|---------|-----------|
| TypeScript 编译 | Vite 开发服务器按需转换模块 | 构建时预编译 |
| Vue SFC 编译 | 服务端 + 浏览器评估 | ❌ 构建时预编译 |
| HMR WebSocket | 持续占用 | ❌ 无 |
| 模块依赖解析 | 运行时按需发现 + 网络瀑布 | 构建时事先打包 |
| Dev Warnings | Vue/Vite 开发警告开销 | ❌ 生产模式剥离 |
| 旧版挂载后发起首页请求的时间 | 约 32–36 秒 | 约 3–5 秒 |

---

## 3. 迁移方案

### 3.1 已完成的变更

| # | 变更项 | 文件 | 状态 |
|---|--------|------|------|
| 1 | 生产静态资源 gzip 压缩 | `scripts/serve-static-proxy.mjs` | 已包含在启动脚本目录 |
| 2 | `-Prod` 开关 | `scripts/restart.ps1` | ✅ 已上线 |
| 3 | 生产模式菜单入口 | `scripts/menu.ps1` | 1、4、5 支持生产模式 |
| 4 | `$pid` 变量冲突修复 | `scripts/stop-fe-prod.ps1` | ✅ 已上线 |
| 5 | HomeView 单阶段加载 | `frontend/.../HomeView.vue` | ✅ 已上线（上轮） |
| 6 | API 产品数降至 12 | `HomeController.java` | ✅ 已上线（上轮） |

### 3.2 当前菜单入口

```
1 或 5  全栈重启（生产前端）       → restart.ps1 -Prod
4       启动买家端和管理端生产前端 → start-fe-prod.ps1
36      启动开发前端（HMR）        → restart-fe.ps1
37      全栈重启（开发前端）       → restart.ps1
38      停止生产前端               → stop-fe-prod.ps1
```

### 3.3 从仓库根目录执行

```powershell
# 推荐：全栈重启（生产前端）
.\scripts\restart.ps1 -Prod

# 买家 API 已就绪，只构建并启动买家前端
.\scripts\start-fe-prod.ps1 -App app

# 仅需 HMR 开发时才用
.\scripts\restart-fe.ps1 -App app
```

---

## 4. 验证证据

### 4.1 生产模式冷加载（curl 无缓存）

```
资源              耗时      体积        压缩后
HTML              410ms     523 B       -
index.js          23ms      172,880 B   ~67,300 B (gzip)
index.css         23ms      211,756 B   ~55,000 B (gzip)
API /home/content 94ms      35,612 B    -
────────────────────────────────────────────
总网络耗时        ~550ms
```

### 4.2 生产模式浏览器测量（4 轮 Warm Cache）

| 轮次 | FCP | homeApi Start | homeApi End | homeApi 耗时 | TTI |
|------|-----|---------------|-------------|-------------|-----|
| R1 | 3,968ms | 3,982ms | 4,035ms | 53ms | **≤4.0s** ✅ |
| R2 | 4,456ms | 4,462ms | 4,513ms | 51ms | **≤4.5s** ✅ |
| R3 | 4,852ms | 4,872ms | 4,918ms | 46ms | **≤4.9s** ✅ |
| R4 | 4,740ms | 4,751ms | 4,816ms | 65ms | **≤4.8s** ✅ |

**全部 ≤ 5s ✅**

### 4.3 生产模式页面截图

页面完整渲染，包含：
- ✅ 轮播图（3 张京东笔记本/手表广告图）
- ✅ 商品分类导航（左侧 10 个分类）
- ✅ 秒杀区（6 个商品卡片含图片价格）
- ✅ 热卖榜区（6 个商品卡片）
- ✅ 用户信息（test 用户，PLUS 会员）
- ✅ 购物车角标（19 件）
- ✅ 频道广场（6 个图标链接）

### 4.4 Dev 模式对照（3 轮无缓存）

| 轮次 | FCP | homeApi Start | homeApi End | 内容渲染 |
|------|-----|---------------|-------------|---------|
| D1 | 4,868ms | **32,944ms** | 33,006ms | **>50s** ❌ |
| D2 | 4,912ms | **35,631ms** | 35,700ms | **>50s** ❌ |
| D3 | 4,424ms | **32,269ms** | 32,314ms | **>50s** ❌ |

---

## 5. 结论

| 场景 | homeApi 等待 | TTI | 体验 |
|------|-------------|-----|------|
| Dev 模式 (Vite) | 30–36 秒 | >50 秒 | ❌ 严重卡顿 |
| **Prod 模式 (推荐)** | **3–5 秒** | **≤5 秒** | **✅ 流畅** |

日常访问可以用菜单 1 或 5 重启全栈。买家 API 已就绪时，使用第 3.3 节的 `-App app` 命令即可单独启动买家前端。

---

## 6. 关联文件

| 文件 | 作用 |
|------|------|
| `scripts/serve-static-proxy.mjs` | 生产静态服务器（含 gzip） |
| `scripts/start-fe-prod.ps1` | 生产前端启动脚本 |
| `scripts/stop-fe-prod.ps1` | 生产前端停止脚本 |
| `scripts/restart.ps1` | 全栈重启（新增 `-Prod` 开关） |
| `scripts/menu.ps1` | 生产和开发模式的交互菜单 |
| `frontend/.../views/HomeView.vue` | 首页组件（已优化为单阶段加载） |
| `backend/.../controller/HomeController.java` | 首页 API（产品限制 12 个） |
