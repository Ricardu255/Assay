# Assay 面试文档（当前版本 · 2026-11-22）

> 本文只描述当前仓库 HEAD 的设计、代码和数字；不写演进过程，不写"最近新增"。
> 其余面试材料（`assay-interview-prep.md` 深度稿、`面试文档.md` 口述稿）与本文冲突时，**以本文数字为准**。
>
> 快速数字：Java 17、16 个 Maven 模块、23 个 CLI 命令、525 项 Java 测试（1 skipped）、聚合覆盖 81.8% 行 / 66.8% 分支（CI 下限 70%）。
>
> 2026-11-22 变更提示：完成了一轮全库代码审查并修复 4 个 P0、12 个 P1 缺陷，同时做了依赖与文档精简；细节见 §8.8「审查与修复」。

---

## 0. 一分钟定位

Assay 是一个与领域解耦的 **Agent 自动评测与发布准出平台**。

它解决的不是"Agent 怎么跑"，而是：

1. 改完的 Agent 能不能发布；
2. 如果变差了，退化发生在哪一步；
3. 评测结论能不能被审计、复核和回归。

输入是 Agent 适配器 + 测试集 + 期望/门禁；输出是：

- 每个 case 的结构、行为、一致性、反馈证据；
- improvement / regression / holdout 三组数据上的对比；
- `accept` / `reject` / `rollback` 决策；
- 首个可见分歧步骤、用例状态迁移和失败聚类；
- 可复查的 `results.json` / `report.md` / `evolution.json`。

它不是 Agent 运行时，也不绑定 LangChain、AgentScope 或某一家模型厂商。

---

## 1. 当前架构

### 1.1 模块地图

| 模块 | 职责 |
|---|---|
| `assay-core` | `model`、`engine`、`rules`、`metrics`、`evolve`、`release`、`compare`、`report`、`json`、`support`、`Results`/`JobStore` 接口；只依赖 JDK |
| `assay-synth` | 从文档/轨迹合成用例、生成对抗用例；质量门、去重、来源标记 |
| `assay-store-file` | 文件 `ResultStore` / `FileJobStore`、JSONL 落盘、锁、恢复 |
| `assay-store-jdbc` | `JdbcResultStore` / `JdbcJobStore`、事务、`SELECT FOR UPDATE`、带心跳的 run 锁 |
| `assay-bootstrap` | 组合层：按路径或 `jdbc:` URL 打开具体 store，供 CLI/Server 使用 |
| `assay-dashboard` | 零依赖 SVG 图表、视图模型、只读 Dashboard、`--worker` 时的队列提交 |
| `assay-runtime` | `execution`、`process`、`trace`、`audit`、`selection`、`review`、`autoevolve`、`llm` 等运行服务；只依赖 core 接口 |
| `assay-agentscope` | AgentScope 2.0 typed event → `NormalizedTrace` 适配 |
| `assay-examples` | Echo / IntentRouter 等示例适配器 |
| `assay-cli` | `AssayCli` 命令表；队列、演化、对比、评审、审计、校准、合成命令族 |
| `assay-integration-tests` | 跨模块集成测试 + ArchUnit 分层规则 |
| `assay-server` | Spring Boot HTTP API、Security、Actuator |
| `app` | 纯分发模块，shade 成 `app/target/assay.jar` |
| `extensions/*` | Spring Boot Starter、Micrometer、OTel 三个可选集成 |

### 1.2 依赖方向

```text
core（只依赖 JDK，定义 Results / JobStore / ProjectAdapter 等接口）
  ↑
适配器：store-file / store-jdbc / synth / dashboard / agentscope / examples
  ↑
运行服务：runtime（只依赖 core 接口）
  ↑
组合与入口：bootstrap（打开具体 store）+ cli / server
  ↑
分发：app（shade）
可选：extensions（Spring Boot / Micrometer / OTel）
```

关键点：

- `runtime` 不依赖具体 store；文件/JDBC 的选择由 `bootstrap` 负责；
- `core` 不依赖 Spring、Micrometer、OTel、JDBC、AgentScope；
- `app` 的 Maven Enforcer 阻止 Spring/Micrometer/OTel 进入核心/发行包；shade 配置剔除签名文件和 module-info，防止未来引入签名依赖时 fat jar 运行期爆炸；
- ArchUnit 9 条规则把上述边界固定下来。

### 1.3 关键契约

| 契约 | 位置 | 用途 |
|---|---|---|
| `ProjectAdapter` | `core/model` | 调用 Agent、读取 Trace、声明硬门禁/软质量 |
| `Results` | `core/store` | 结果存储端口；文件/JDBC 双实现；含共享的 resume 元数据比较语义 |
| `JobStore` | `core/runner` | durable 队列端口；租约、取消、重放、清理 |
| `EvaluationListener` | `core/engine` | 运行/阶段/批次事件；Micrometer/OTel 通过它接入 |
| `LlmReviewer` / `LlmJudge` | `core/engine`、`core/metrics` | 可选 LLM 复核/语义指标；默认不参与硬门禁 |
| `Stores` | `bootstrap` | 唯一把 core 接口和具体 store 接起来的地方 |

### 1.4 大类拆分

| 职责 | 当前类 | 行数级别 |
|---|---|---:|
| 评测公共 API | `EvaluationEngine`（facade） | ~250 |
| run 编排/批处理/resume/release | `RunOrchestrator` | ~400 |
| 单 case 执行/重试/规则/指标/脱敏 | `CaseEvaluator` | ~440 |
| case manifest/dataset hash/SHA-256 | `RunIdentity` | ~70 |
| 报告公共 API | `Reporting`（facade） | ~33 |
| 单次 run 报告 | `RunReportWriter` | ~390 |
| 演化报告 | `EvolutionReportWriter` | ~410 |
| 自动演化报告 | `AutoEvolutionReportWriter` | ~70 |
| 共用格式化 | `ReportSupport` | ~100 |
| 队列公共 API | `QueueCommands`（facade） | ~64 |
| Dashboard/worker 启动 | `QueueServeCommand` | ~110 |
| 提交 job | `QueueSubmitCommand` | ~90 |
| claim/heartbeat/execute | `QueueWorkerCommand` | ~230 |
| jobs/cancel/replay/reindex/prune | `QueueAdminCommands` | ~190 |
| 队列共用 helper | `QueueSupport` | ~80 |

拆分原则：**按变更原因拆，不按行数拆**；facade 保持公共构造器/方法不变，调用方和测试不需要跟着改。

### 1.5 一次评测的生命周期

1. CLI / Server / Dashboard 构造 `RunSpec`；
2. 提交到 `JobStore`，返回 `job_id` / `run_id`；
3. worker 通过租约 `claim`，心跳续租，支持协作取消；
4. `EvaluationEngine` 通过 `ProjectAdapter` 调用 Agent；
5. `CaseEvaluator` 归一化 Trace、执行重试、规则、指标、脱敏；
6. `RunOrchestrator` 控制并发窗口、批式落盘、resume、run 元数据；
7. `Results` 写 `results.json`、`cases.jsonl`、`run-summary.json`；
8. `Reporting` 生成 `report.md`、场景统计、review queue、few-shot 候选；
9. Dashboard/CLI 展示；`compare` / `evolve` 做版本对比与首错诊断。

---

## 2. 评测与准出

### 2.1 四层评测

1. **结构层**：Trace、最终输出、项目声明的硬门禁/软质量字段；
2. **行为层**：步骤数、重试、延迟、重复 module/action、模块错误；
3. **一致性层**：高价值节点多次运行，差异进入人工复核候选；
4. **反馈层**：隐式反馈只生成候选，不自动判 badcase。

### 2.2 规则

- 规则是纯数据：`actual` 从 Trace 读路径，`expected` 从 case 读路径；
- 10 种操作符：`eq`、`ne`、`contains`、`not_contains`、`min`、`max`、`in`、`exists`、`sequence_contains`、`sequence_eq`；
- 序列规则按 `module/action` 匹配，支持 `args` 参数子集、嵌套连续块；
- `hard` 阻断发布，`soft` 只告警，`candidate` 进入人工复核。

### 2.3 指标

- 指标 = 带 `score / threshold / reason / breakdown / evidence / status` 的检查；
- 状态：`PASS / FAIL / SKIP / ERROR / NOT_EVALUATED`；
- **ERROR 沿用指标声明的级别**：配置为 soft 的指标，judge 网络故障也是 soft 失败——基础设施故障不会被升级成质量事故（配置为 hard 的指标仍阻断）；
- 确定性指标：`tool_permission`（越权是 hard）、`loop_detection`（重复工具/推理停滞/循环序列，soft）；
- 语义指标：G-Eval-lite，可选；`strict` 只接受 0/1；模型失败/非法分数是 `ERROR`，没证据是 `SKIP`，两者都不进通过率分母；
- 指标缓存键包含 trace、case、指标配置、模型；judge token 计入运行预算；
- 默认 LLM 复核是非权威建议；G-Eval 是 opt-in 的可门禁指标。

### 2.4 对比与演化

- `compare`：同一测试集比较两次已存 run，输出 `PASS / WARNING / BLOCK`；
- `evolve`：baseline vs candidate 在 improvement / regression / holdout 三组数据上比较；
- 10 个可配数值阈值；每类可设 block/warning，另有 `missing_metric` 严重度；
- **所有比率/上界比较带 `1e-12` 容差**：0.9 − 0.87 在二进制浮点是 0.030000000000000027，十进制阈值必须按书写语义生效，否则本应 PASS 的候选被误判 BLOCK；
- `release`：按 regression → smoke → full 顺序执行，硬失败即停；
- 决策可审计：门禁违规、指标变化、用例状态迁移、首错证据都落盘。

### 2.5 首错诊断

- `TraceDiff` 用 LCS 对齐两次 Trace 的 `module/action`；
- 输出首个步骤增删、替换、字段变化、报错、最终输出差异；
- 复用已落盘 Trace，不重跑 Agent；
- 有 300 步上限，超限降级；结论是"首个可见分歧"，不是因果根因；
- 支持按角色/差异类别/模块/动作归并失败簇。

### 2.6 人工复核与校准

- `review` 保存人工结论；
- `export` 导出 regression / few-shot 候选；
- `promote-review` 晋级到 improvement / regression / holdout；
- `calibrate` 输出混淆矩阵、precision、recall、F1、agreement；
- `skip/error` 记为 not applicable，不进入矩阵；
- 不能宣称 judge 准确率，只能报可复现的校准口径。

### 2.7 合成/对抗数据边界

- `synth`：文档/轨迹 → 切块 → 生成 → 质量评分 → 低分重写 → 仍低分丢弃 → 3-gram 去重 → case JSONL；
- 单次 LLM 失败只跳过该候选；**连续 3 次失败才中止**，中止时已生成的 case 随部分报告落盘（`SynthesisAbortedException` 携带 partial report），已花的调用预算不清零；
- LLM 客户端复用 JVM 级 `HttpClient`，对 429/5xx/IO 做线性退避重试（最多 2 次）；
- `attack`：从已有用例生成 9 类对抗变体，带 `safe_behavior`、`severity`、`origin_case_id`；
- `source=synthetic|adversarial` 只允许进 improvement；进 regression/holdout 直接 rollback；
- 可配 `synthetic_ratio_cap`、`require_provenance`。

---

## 3. 接入与入口

### 3.1 `ProjectAdapter` 四能力

1. `callAgent(case, context)`：怎么调用 Agent；
2. `readTrace(handle, case)`：怎么把原生 Trace 转成 `NormalizedTrace`；
3. `hardGates`：哪些规则阻断发布；
4. `softQuality`：哪些规则只告警。

HTTP 模式由框架内置 1/2，用户只配 `endpoint`、`output_path`、`events_path` 和规则。

### 3.2 HTTP 接入

```json
{
  "type": "http",
  "endpoint": "http://127.0.0.1:9000/agent",
  "output_path": "data.answer",
  "hard_gates": [
    {"name": "answer", "actual": "final_output", "operator": "contains", "expected": "keyword"}
  ]
}
```

- `input` 原样 POST；
- `output_path` 读取答案；
- `events_path` 可选，读取内部步骤；
- 只支持同步 JSON，不支持 SSE/流式；
- 鉴权用环境变量名，不把密钥写进配置。

### 3.3 离线 Trace / AgentScope

- normalized、OpenInference/OTLP、Phoenix `traces` / `resourceSpans`；
- 按 `case_id` 关联用例，缺失轨迹是硬失败；
- AgentScope typed event → `NormalizedTrace`，独立在 `assay-agentscope`。

### 3.4 CLI

当前 23 个 `CommandLine.Spec`，主要命令：

- 评测：`run`、`release`、`compare`、`evolve`、`evolve-auto`；
- 队列：`submit`、`worker`、`jobs`、`cancel`、`replay`、`prune`、`reindex-jobs`；
- 数据：`synth`、`attack`、`select-tests`；
- 评审：`review`、`export`、`promote-review`、`calibrate`；
- 诊断/入口：`audit-scope`、`demo`、`serve`、`quickstart`。

队列命令已拆成 `QueueServeCommand` / `QueueSubmitCommand` / `QueueWorkerCommand` / `QueueAdminCommands`，`QueueCommands` 只保留门面。

退出码是对外契约：`0` 成功；`1` 硬门禁失败或决策为负；`2` 用法错误或需要人工复核。缺 `ASSAY_MODEL` 这类环境配置问题统一按用法错误返回 2，不与"门禁失败"混用。

### 3.5 Server API

5 个端点：

- `POST /api/runs`：提交；
- `GET /api/runs`：列表；
- `GET /api/runs/{runId}`：状态/摘要；
- `GET /api/runs/{runId}/cases`：逐用例结果；
- `GET /api/ping`：健康检查。

提交返回 `202 + run_id / job_id / status / status_url`，评测由 worker 异步执行。

安全默认（secure by default）：

- 默认只监听 `127.0.0.1`（`server.address` 可覆盖）；
- 绑定非 loopback 地址且未配 token 时**拒绝启动**（`assay.server.fail-on-insecure-binding` 默认 true，显式设 false 才降级为警告）；
- token 常量时间比较；未授权请求返回 401 ProblemDetail；
- 队列幂等键冲突返回 409。

### 3.6 Dashboard 与 HTTP 直提队列

- 默认只读；`--worker` 才开放提交/取消；
- 「开始评测」HTTP 模式可 `POST /api/setup/jobs` 直接提交：
  - 提交 adapter 配置对象 + JSONL 用例文本；
  - 服务端校验 `type=http`、`endpoint`、`output_path`、非空 `hard_gates` 和用例 `id/case_id`；
  - 写入报告目录下的 `.dashboard-setup-*`；
  - 复用 durable job queue；
- 安全边界：仅 loopback、`X-Assay-Request: 1`、只写报告目录内部、多层路径逃逸防护（`SafePath` + 符号链接复核 + toRealPath 校验，有专门测试）、错误响应不回显本地路径；
- worker 队列语义与 CLI worker 一致：取消请求与成功完成竞争终态时，取消优先（不存在"已取消却报 SUCCEEDED"的竞态）。

---

## 4. 存储、恢复与队列

### 4.1 存储

- `Results` 接口；`ResultStore`（文件） / `JdbcResultStore`；
- 文件：JSONL + manifest + 批式落盘；JDBC：事务 + `run_id` 索引 + `DatabaseMetaData` 迁移；
- resume 时"哪些元数据允许变化"的判定逻辑（剔除 `case_count`/`dataset_hash` 派生字段）收敛在 `Results.metadataWithoutDerivedFields` 单点，文件/JDBC 不会语义漂移；
- `listRuns`/`pruneRuns` 对单个损坏的 `run.json` 零容忍改为跳过该 run 并继续——一条手改坏的数据不能再瘫痪整个 store 的列举/清理；
- 运行结束压缩结果；`results.json` 是机器契约，`report.md` 由 JSON 派生。

### 4.2 恢复

- 只允许最后一行未完成时截断；
- 完整但缺少换行补分隔符；UTF-8 半字符可恢复；
- 中间行损坏明确报错，不猜；
- case 内容哈希 + 身份清单，resume 时拒绝数据集/身份/执行配置变化；
- 原子写：同目录唯一临时文件 + `ATOMIC_MOVE`，失败清理残留；并发写同一目标不会互相搬走对方的临时文件；
- 跨进程文件锁：进程崩溃时 OS 释放句柄，自动恢复；
- JDBC run 锁：`assay_lock` 表带 `holder_id`，持锁进程每 15s 心跳刷新 `acquired_at`；进程死亡后心跳停止，60s 后其他进程可接管陈旧锁行（这是文件锁"OS 自动释放"语义的 JDBC 对应物）；心跳和释放都按 `holder_id` 作用域，被接管的旧进程复活也无法误删新持有者的锁行。

### 4.3 队列

- `JobStore` 文件/JDBC 双实现；
- 状态：`QUEUED → RUNNING → SUCCEEDED / FAILED / CANCELLED`；
- worker 租约、心跳续租、过期回收；
- 取消是协作式的，在当前 case 边界停止；取消请求与运行完成竞争时终态取 CANCELLED，两个 worker（server 内嵌与 CLI）语义一致；
- 失败按 `max-attempts` 重试，指数退避 + 抖动；
- 幂等键 + payload 冲突检测；`replay` 有最大次数；
- 投递是 at-least-once，不是 exactly-once。

---

## 5. Dashboard 前端设计

### 5.1 为什么不用 ECharts / Chart.js

- Dashboard 是本地只读工具，要零构建、离线可用、单 jar 分发；
- 图表全部手写 SVG/HTML：`charts.js` 提供 `barChart` / `groupedBar` / `donut` / `lineChart` / `stackedBar`；
- CSP 只允许 `self` 脚本和内联样式，不引第三方 CDN；
- 代价是交互能力有限，但报告只需要"结论一眼可见"。

### 5.2 视图模型

`dashboard-model.js` 把不同报告统一成：

- `runView`：结论、用例状态、规则/场景通过率、失败原因、Top 失败；
- `overviewView`：运行状态、趋势、测试集健康；
- `compareView`：门禁、状态迁移、场景对比；
- `autoView`：每轮决策、每轮最佳候选通过率；
- `releaseView`：阶段通过率、通过/失败数。

页面只负责渲染；Node 测试直接覆盖这些纯函数。

### 5.3 当前页面

- 总览：运行状态环形图、测试集健康柱状图、7 天通过率折线图；
- 运行详情：默认「概览」页签，结论卡 + 四张图 + Top 失败；
- 版本对比：门禁结论卡 + 状态迁移堆叠图 + 场景分组柱状图；
- 版本演化：decision 结论卡 + 三组通过率 + 回归用例数；
- 自动演化：决策环形图 + 每轮决策 + 最佳候选通过率 + 轮次趋势；
- 范围审计：发现状态分布 + 风险分布；
- 发布验证：阶段通过率 + 阶段通过/硬失败。

---

## 6. 工程质量

### 6.1 当前质量事实

- 16 个模块；525 项 Java 测试（1 skipped）；101 项跨模块集成测试；
- 测试分布：core 172、store-file 25、store-jdbc 26、dashboard 12、runtime 90（1 skipped）、agentscope 5、cli 46、server 19、integration-tests 101、synth 21；Starter 4、Micrometer 2、OTel 2；
- 聚合覆盖 81.8% 行 / 66.8% 分支；agentscope 模块级 81.4% 行；CI 下限 70% 行；
- Checkstyle、SpotBugs（Max effort / Medium threshold）、JaCoCo、Maven Enforcer 全部接入 `mvn verify`；
- ArchUnit 9 条规则：core 独立；runtime 不依赖具体 store/入口；store 只依赖 core；bootstrap 只组合；dashboard/synth/examples 不反向依赖；extensions 可选；
- `assay-bootstrap` 没有单独测试，它只有 store 打开工厂；由 CLI/Server/存储测试间接覆盖；
- `maven-jar-plugin forceCreation=true`：避免旧 shaded jar 被再次喂给 shade，导致 Dashboard 静态资源残留；
- CI 每次 build Docker 镜像后**真实运行一次容器**（默认路径跑参考适配器），验证非 root 用户 + home 工作目录的可写性，镜像不是"只 build 不 run"。

### 6.2 60 秒现场验证

```bash
grep -c '<module>' pom.xml
grep -c 'new CommandLine.Spec(' assay-cli/src/main/java/io/assay/cli/AssayCli.java
find . -path '*/target/surefire-reports/*.txt' -not -path './.assay/*' -print0 | xargs -0 grep -h 'Tests run:'
grep -c 'Map.entry(' assay-core/src/main/java/io/assay/compare/CompareGate.java
mvn -B -ntp clean verify
```

---

## 7. 边界与诚实标注

| 维度 | 当前状态 |
|---|---|
| 部署 | 单机、本地文件/JDBC 存储；没有分布式锁/leader election |
| JDBC | CI 只用 H2 跑契约；MySQL/PostgreSQL 需目标库冒烟 |
| 文件锁 | OS 在进程退出时释放句柄，无孤儿锁；残留 `.lock` 文件由 prune 清理 |
| 真实 LLM | 没有稳定外部 Agent/LLM 的吞吐基线；只承诺本地可复现 |
| 评测结论 | 首错是"首个可见分歧"，不是因果根因 |
| LLM | 默认非权威；G-Eval 是 opt-in，不能宣称 judge 准确率；LLM 输出按不可信输入处理（解析深度限制、失败降级） |
| Dashboard | 直提队列需要 `--worker`；默认只读 |
| 架构规则 | ArchUnit 覆盖 core/runtime/stores/bootstrap/dashboard/synth/examples/CLI；server/extensions 未纳入同一测试模块 |
| 合成数据 | 只能进 improvement；不能进 regression/holdout |

---

## 8. 高频问答

### 8.1 定位与架构

**Q1. 一句话介绍 Assay。**  
Agent 评测与发布准出平台：把不同 Agent 的 Trace 归一化，跑四层评测，比较基线和候选，输出 accept/reject/rollback 和首错证据。

**Q2. 它和观测平台/指标库有什么区别？**  
观测平台擅长存储和展示，指标库擅长单次打分；Assay 做的是版本对比、发布门禁和退化定位的闭环。

**Q3. 为什么核心零依赖？**  
可移植、离线、单 jar、可审计；JDBC/Spring/Micrometer/OTel/AgentScope 都放外围模块，Enforcer 守住边界。

**Q4. 16 个模块怎么分？**  
core → 适配器（stores/synth/dashboard/agentscope/examples）→ runtime（只依赖 core 接口）→ bootstrap/cli/server → app；extensions 可选。

**Q5. 为什么 runtime 不依赖 store？**  
服务层只依赖 `Results`/`JobStore` 接口；具体 store 由 `assay-bootstrap` 打开，CLI/Server 注入。这样加新存储不用改 runtime。

**Q6. 为什么拆 EvaluationEngine/Reporting/QueueCommands？**  
按变更原因拆：run 编排、单 case 执行、报告产物、队列命令族生命周期不同；facade 保持公共 API 不变。

### 8.2 评测与准出

**Q7. 四层评测是什么？**  
结构层、行为层、一致性层、反馈层；前三层可阻断/告警，反馈层只生成候选。

**Q8. 硬门禁和软质量怎么分？**  
hard 阻断发布；soft 只告警；candidate 进入人工复核。LLM 默认只做建议，G-Eval 是 opt-in。

**Q9. 10 种规则操作符怎么用？**  
路径 + 操作符；序列规则按 `module/action` 匹配，支持 args 子集和嵌套连续块。

**Q10. 指标和规则的区别？**  
规则回答"有没有"，指标回答"多少分、为什么"；指标结果映射成 hard/soft 检查，复用同一套门禁。

**Q11. `SKIP`/`ERROR` 为什么不算通过？**  
没测到和测失败都不能伪装成好结果；两者不进通过率分母，报告单列。

**Q12. 为什么合成数据只能进 improvement？**  
regression/holdout 是可信证据；合成数据进去会让候选在自己调过的数据上被评判。系统直接 rollback。

**Q13. 如何评估评测器本身？**  
`review` 保存人工结论，`calibrate` 输出混淆矩阵、precision/recall/F1/agreement；`skip/error` 不计入矩阵。

### 8.3 Trace 与首错

**Q14. 首错怎么定位？**  
LCS 对齐两次 Trace 的 `module/action`，找第一个步骤增删/替换/字段变化/报错/最终输出差异；不重跑 Agent。

**Q15. 为什么不是因果根因？**  
只提供首个可见分歧，信息量低时给对齐统计交人工；避免把相关性说成因果。

**Q16. Trace 很大怎么办？**  
TraceDiff 有 300 步上限、差异条目截断；结果分页；报告摘要缓存。

**Q17. 树状/图状 Trace 怎么处理？**  
归一化时展开成线性 `events`；嵌套调用用连续块匹配；循环由 `max_repeated_step`/行为规则管。

### 8.4 存储与队列

**Q18. 文件/JDBC 怎么切换？**  
`Results`/`JobStore` 接口；`Stores.open` 按 `jdbc:` 前缀分流；文件是默认零依赖实现。

**Q19. 断点恢复怎么保证不混数据？**  
case 内容哈希 + 身份清单；数据集/身份/执行配置变化拒绝 resume；只允许最后一行未完成时截断。"允许变化的元数据"在 `Results` 接口单点定义，两个 store 不会漂移。

**Q20. 队列怎么防重复执行？**  
租约 + 心跳 + 过期回收；幂等键 + payload 冲突；run lock；投递是 at-least-once。

**Q21. 取消是怎么做的？**  
协作式取消：worker 在当前 case 边界停止，不强杀 Agent；租约丢失由新 owner 写终态；取消与成功竞争时终态取 CANCELLED。

**Q22. 为什么重试不分类错误？**  
当前捕获到异常一律按重试策略处理；已有结论的不重试。更细的错误分类是后续方向。

**Q23. 队列积压怎么查？**  
`jobs` 列表、`run_id` 索引、`reindex-jobs` 回填；列表有上限，避免无界扫描。

### 8.5 Dashboard 与前端

**Q24. 为什么图表手写 SVG？**  
零构建、离线、单 jar、CSP 简单；不需要 BI 级交互，只要结论可见。

**Q25. 为什么有 `dashboard-model.js`？**  
不同报告格式统一成 view model，页面只渲染，图表数据可单测。

**Q26. HTTP 直提队列安全边界？**  
仅 loopback、`--worker`、`X-Assay-Request`、只写报告目录、校验配置和用例、密钥只保存环境变量名。

**Q27. 默认只读的意义？**  
报告不可被界面改写；写能力收口到 `JobStore`，需要显式 `--worker`。

### 8.6 工程与质量

**Q28. 525 项测试怎么组织？**  
按失败模式：评测闭环、规则/指标、恢复、并发、演化、队列、进程树、路径安全、JDBC 契约、Dashboard。集成测试 101 项，单独模块。

**Q29. 覆盖率怎么算？**  
`app` 的 JaCoCo aggregate；`assay-integration-tests` 以 test scope 被 app 依赖，所以跨模块测试计入聚合，但不进发行 jar。

**Q30. ArchUnit 管什么？**  
core 独立、runtime 不依赖具体 store/入口、store 只依赖 core、bootstrap 只组合、dashboard/synth/examples 不反向依赖、extensions 可选。

**Q31. 为什么 bootstrap 没测试？**  
只有 store 打开工厂；两个分支由 CLI/Server/存储测试间接覆盖。新增 store 类型时应补契约测试。

### 8.7 边界与反思

**Q32. 项目最大的不足？**  
单机存储、无分布式锁/多租户、无真实生产流量验证、首错不是因果根因。

**Q33. 数据量大了怎么办？**  
换 JDBC/对象存储、Trace 接入流式化、worker 独立部署、锁换数据库/分布式锁、结果分页。

**Q34. Agent 非确定性，评测还有意义吗？**  
有，但不能用一次运行下结论；一致性检查、置信区间、样本覆盖、场景门禁、人工复核。

**Q35. 如果重做会怎么改？**  
更早定义 Trace schema/versioning；把决策引擎从 CLI 抽成纯函数；给 Path/ValueOps 加属性测试；更早引入数据库存储。

### 8.8 审查与修复（2026-11-22）

这一轮对全库做了系统性审查并修复。面试里它是"你怎么保证自己的判定代码是对的"和"你怎么做代码瘦身"两个问题的实证素材。

**Q36. 门禁的判定本身怎么保证正确？举个例子。**  
发现过一个真实的浮点问题：balanced 预设下 0.9 − 0.87 在二进制浮点是 0.030000000000000027，直接 `> 0.03` 比较会把本应 PASS 的候选判 BLOCK。修法是给门禁层所有比率/上界比较加 `1e-12` 容差（与项目里 BudgetLedger 既有惯例对齐），并写了"十进制阈值按书写语义生效"的回归测试。教训：发布准出系统里，误判 BLOCK 的方向比漏判更致命。

**Q37. 文件锁和 JDBC 锁的崩溃行为不对称，怎么解决？**  
文件锁靠 OS：进程死了句柄自动释放。JDBC 锁原来是插一行 `assay_lock`，正常 close 才删——进程被 kill 后锁行永久残留，同名 run 永远"already running"，队列重试连锁失败。修复用了与项目 job 租约同款的设计：持锁进程每 15s 心跳刷新 `acquired_at`，60s 无心跳即视为孤儿，其他进程可接管；锁行带 `holder_id`，心跳和释放都按 holder 作用域，避免被接管的旧进程复活后误删新锁行。关键是把"文件锁的语义"作为 JDBC 实现的对齐目标，而不是各做各的。

**Q38. 熔断打开时，正在排队的 case 应该记什么？**  
原来记 execution_error 硬失败——熔断是基础设施条件，不是质量判定，这会污染通过率。现在记 skipped、不进通过率分母（与预算耗尽同语义），但 run 继续执行：熔断器有半开恢复窗口，跳过期间到达的 case 等窗口过了就能正常跑。用 `skipped_case_count` 让门禁把这种 run 视为不完整，拒绝用于对比。

**Q39. 指标抛异常算失败吗？**  
分两层：ERROR 是测不出（基础设施故障），FAIL 是测出了不合格（质量事故）。原实现把 ERROR 一律映射成 hard 检查，soft 配置的 G-Eval 在 judge 网络抖动时会把基础设施故障升级成质量事故、直接拉低 hard_pass_rate。修复为沿用指标声明的级别。原则：**故障的语义应该跟随调用方配置，而不是异常发生点**。

**Q40. LLM 的输出在系统里算什么输入？**  
不可信输入。三层防护：`parseObjectLoose` 容错提取（剥 prose/代码围栏）、解析失败降级为 `parse_error` 占位不炸流程、递归深度上限 200（一段千层嵌套的模型输出原来是 StackOverflowError，Error 不被 RuntimeException 捕获，直接炸穿调用线程）。

**Q41. HTTP server 的安全默认怎么设计？**  
secure by default + 显式 opt-out：默认绑 127.0.0.1；绑定非 loopback 且无 token 时启动直接失败（消息给出三个修复选项）；确有此需要才显式 `fail-on-insecure-binding=false` 降级为警告。理由是服务的默认配置决定了"忘记配置"的后果，警告会在日志里被淹没，失败不会。

**Q42. 付费的长任务遇到瞬时失败怎么办？**  
原来 synthesize 里一次 LLM 429/超时就中止整个任务，最多 200 次调用的预算和已生成的 case 全部作废，且底层每次调用新建 HttpClient。修复：JVM 级共享 HttpClient（连接复用）、429/5xx/IO 线性退避重试、单候选失败跳过、连续 3 次失败才判定为持久故障中止——中止异常携带部分报告，已生成的 case 落盘。原则：**烧钱的长任务要有部分产出，瞬时故障不能清零已花的预算**。

**Q43. 两个进程同时写一个结果文件，怎么保证原子？**  
同目录临时文件 + `ATOMIC_MOVE`。原实现的临时名是固定的 `<name>.tmp`，两个并发写会互相搬走对方的半截文件；改为每次写用 `UUID` 唯一临时名，失败时 finally 清理残留。另外发现原子移动失败会回退到非原子 move（Windows 跨卷场景），这是崩溃恢复边界的已知取舍。

**Q44. 怎么给一个 4 万行的项目做瘦身？**  
按证据分级：**直接删**（grep 证明零引用——131KB 的重复架构 HTML、7 个无引用 example、未使用的 starter 依赖、6 份自称过时的时点文档）、**可合并**（两份逐字相同的 resume 元数据逻辑提到接口单点）、**保留**（看起来冗余但实际必要——45 行的 bootstrap 模块是分层契约的代价，core/runtime 被禁止依赖具体 store，必须有组合层）。瘦身不看行数看引用和变更原因；文档合并以"哪份描述当前 HEAD"为准，其余归档或删。

**Q45. 这轮审查发现的问题集中在哪？说明什么？**  
不在框架内部逻辑，在**接缝处**：外部数据进入框架的地方（LLM 输出、adapter 配置、HTTP 请求、第三方 metric 的字段类型）和故障路径（崩溃恢复、瞬时失败、锁的孤儿态）。内部纯函数几乎没问题——record + 构造器校验贯彻得好。结论是写代码时防对了 99%，剩下 1% 都在"信错了别人"。对应的测试也补在这些接缝上，而不是给已正确的部分加覆盖。

---

## 9. 简历 bullets

```text
Assay — Agent 评测与发布准出平台                  2026.10 - 至今
技术栈：Java 17、Maven、Spring Boot、JDBC、Micrometer、OpenTelemetry、AgentScope、Docker

1. 设计 Trace 归一化与四层评测体系，支持 improvement/regression/holdout 三集对比，
   输出可审计的 accept/reject/rollback；用 LCS 对齐两次落盘 Trace，不重跑 Agent 定位首个可见分歧。
2. 设计多源接入契约（Java/HTTP/离线 Trace/AgentScope），把框架差异收敛在适配层；
   核心零运行时依赖，Spring/Micrometer/OTel 通过扩展模块接入。
3. 实现带租约、心跳、幂等和重试的异步评测队列，支持文件/JDBC 双存储和 Dashboard 直提；
   建立 525 项测试、ArchUnit 分层规则和 CI 质量门禁；通过系统性代码审查修复门禁浮点误判、
   JDBC 孤儿锁、熔断语义等 16 项缺陷并同步收敛安全默认与依赖面。
```

---

## 10. 口径与禁语

- 不说"生产级高可用""分布式集群"；当前是单机 + 可选 JDBC。
- 不说"真实 LLM Agent 吞吐"；只报合成/参考 Agent 的可复现基准。
- 不说"judge 准确率"；只报校准口径和人工复核。
- 不说"首错是根因"；说"首个可见分歧"。
- 不说"LLM 完全不参与判定"；默认非权威，G-Eval 是 opt-in。
- 不说"绝对安全"；server 是 secure by default（loopback + fail-fast），但任意 jar 加载/类实例化的能力仍在，暴露到网络必须有 token。
- 数字使用当前口径：16 模块、23 命令、525 测试（1 skipped）、101 集成测试、81.8% 行 / 66.8% 分支、agentscope 81.4% 行。
- 覆盖率口径注：2026-11-22 的审查修复以少量覆盖率换取接缝处的正确性与新测试，聚合从 83.7% 降到 81.8%，仍高于 CI 下限 70%；被问"为什么降了"时按此回答，不要报旧数字。
