---
name: bitledger-frontend
description: 适用于 BitLedger 项目前端的 uni-app Vue3 + Vite 页面与组件的设计、实现与审查。H5 为主要验证端，A iOS 17 为默认设计基准，主题 token 唯一来源为 web/src/static/styles/theme.css，图标复用现有彩色 SVG Symbol 与 CategoryIcon.vue，禁止引入新依赖与测试框架。
---

# BitLedger 前端 Skill

## 职责范围

适用于 BitLedger 仓库 `web/` 下 uni-app Vue3 + Vite 前端的设计、实现与审查。H5 为主要验证端。

### 技术基线

- uni-app Vue3 + Vite，H5 为主要验证端；页面由 `view`/`text` 等 uni-app 内置组件构成。
- **默认设计基准 A iOS 17**，主色 `#2563EB`，字体 PingFang SC / SF Pro Text（详见 `../../../docs/设计风格选型.md`）。
- `npm.cmd run build:h5` 是项目既有构建脚本（见 `web/package.json`）。
- 模板优先沿用 `view`/`text` 与现有相邻页面的模式（如 `web/src/pages/bill/index.vue`、`web/src/pages/bill/add.vue`）。

### 样式与图标

- **主题 token 唯一来源为 `../../../web/src/static/styles/theme.css`**（5 套主题 CSS 变量）。禁止新建 token，禁止硬编码颜色替代语义变量；颜色一律使用 `var(--color-primary-500)` 等现有 token。
- 图标只复用现有彩色 SVG Symbol（`../../../web/src/static/iconfont/symbol-iconfont.js`，按 `#icon-<name>` 引用）和 `../../../web/src/components/CategoryIcon.vue`（内部 `<use :href="'#icon-'+icon">`，无图标时回退首字），不另引图标库、不新增图标集。

### 设计前置清单

设计/实现/审查开始前，先明确并记录以下内容；无错误时明确写"无"：

- 原始输入（需求/交互来源）
- 原始输出（期望界面与行为）
- 错误位置（无则明确"无"）
- 受影响文件
- 可运行基线（改动前能跑通的命令或方式）

### 状态与可访问性

- 保留加载/空态/错误/禁用/反馈状态，不能只靠颜色表达信息（状态变化须有文字或图标等非颜色信号）。

### 外部参考吸收原则

- 只吸收视觉层级、一致性、响应式、可访问性和验证意识；不照搬 React/Tailwind/Next 组件结构。

## 验证分层

1. **静态检查**：代码结构与样式 token 是否符合上述约束。
2. **`npm.cmd run build:h5`**：只代表编译打包通过，不代表运行时正确。
3. **真实 H5/后端运行时验收**：须在真实 H5 与后端联调环境下验证界面、交互与数据；未执行不得宣称联调通过。

## 禁止事项

- 不引入测试框架、Playwright/Vitest 或任何外部依赖。
- 不引入 DIFY/低代码规则。
- 不新增额外工作流阶段、状态机、聚合器或公共抽象。
- 不做前端重构，不修改 docs。
- 不引入、不生成新的主题 token。

## 参考文档

- 开发规范：`../../../docs/开发规范.md`
- 设计风格选型：`../../../docs/设计风格选型.md`
- 开发功能记录：`../../../docs/开发功能记录.md`
