# Assay

**Assay**（化验、检定）—— 一个与领域解耦的 Agent 自动评测、诊断、人工审核、回归和版本演化框架。

名字取自冶金行业的做法：一批金属要先取样化验，判定成分合格才决定是否收货。这个框架对候选版本的 Agent / Skill 做同样的事——取样、过门禁、给出结论——但**收货的决定权始终在人手里**：它产出证据和判定，不自动改写或替换生产版本。

它用于上线前的候选版本验证，帮助研发团队把改动从"测试通过"推进到"可以发布"的决策；线上回流的新 run、Trace 和人工反馈也可以进入下一轮迭代。

零运行时依赖：核心只用 JDK，构建只需 Maven。

## 功能定位

默认主流程只需要围绕「接入 Agent → 批量评测 → Trace 诊断 → 版本对比 → 发布门禁 → 报告与人工审核」使用 Assay：

- **核心能力**：HTTP / JSONL / 轨迹文件 / Java / AgentScope 接入，规则与指标评测，Trace 标准化与离线回放，版本对比与首个分歧定位，`PASS / WARNING / BLOCK` 门禁，报告、人工审核与 CI 接入。
- **可选部署**：JDBC 存储、多 Worker 任务队列、Spring Boot Server、Dashboard 扩展页面；轻量模式只需要单个 JAR 与文件存储。

以下能力保留实现与测试，但定位为**可选扩展或实验性功能**，首次上手和默认主流程不依赖它们：

| 能力 | 命令 / 模块 | 定位 |
|---|---|---|
| 代码范围审计 | `audit-scope` | 实验性 / 可选扩展，独立于核心评测与门禁流程 |
| Git 智能选测 | `select-tests` | 实验性 / 可选扩展，具体策略适合由接入方配置 |
| 自动版本演化 | `evolve-auto` | 实验性；`evolve` 仍可用于人工候选的正式验证 |
| 合成用例 | `synth` | 实验性 / 可选工具包，适合 Improvement 数据建设 |
| 对抗样本 | `attack` | 实验性 / 可选工具包，与 `synth` 统一作为数据生成能力 |


## 快速开始

需要 JDK 17 或更高版本与 Maven。

**不懂 Java：先看 [QUICKSTART.md](QUICKSTART.md)。** 安装 Java 17 后，Windows 双击 `assay.cmd`，或在项目根目录运行 `assay.cmd quickstart`，按三个问题填入 Agent 地址、答案字段和期望关键字，会自动生成配置、跑评测并打开报告。

**Windows 首次体验：直接双击项目根目录的 `assay.cmd`。** 它会构建项目、运行一条无需 API Key 的示例，再自动打开报告界面。保持启动窗口运行，按 `Ctrl+C` 停止。macOS / Linux 可运行 `sh ./assay`。源码版需要 JDK 17+ 与 Maven 在 PATH 中；使用包含根目录 `assay.jar` 的分发目录时可省去 Maven。

**任意平台一条命令体验：** 先 `mvn -q -DskipTests package`，再运行：

```bash
java -jar app/target/assay.jar demo
```

它会用内置 EchoAdapter 跑一条示例评测，启动带任务队列的 Dashboard 并打开浏览器。`demo --no-open` 不自动开浏览器，`demo --no-serve` 只跑示例、不启动界面。

启动器也可简写其他命令，例如 `assay.cmd serve --open-browser`。显式请求自动打开浏览器时，如果 8080 端口已被占用，会选择空闲端口并打开实际地址。

```bash
mvn -q clean package
```

最省事的验证方式是跑自带测试：不需要 API Key，不访问外部模型。

```bash
mvn -q test
```

跑一次端到端评测：

```bash
java -jar app/target/assay.jar run \
  --adapter io.assay.examples.EchoAdapter \
  --suite smoke \
  --cases examples/cases.example.jsonl \
  --collect-few-shot
```

### 比较两次运行

`compare` 不重新调用 Agent，直接读取两次已保存的运行，输出「指标对比 → 场景切片 → 退化用例 → 首错 → 门禁结论」：

```bash
java -jar app/target/assay.jar compare \
  --baseline baseline-run-id \
  --candidate candidate-run-id \
  --store .assay/store \
  --profile strict \
  --output .assay/runs/compare
```

也可以直接传 `results.json` 或运行目录，便于在另一台机器上复核：

```bash
java -jar app/target/assay.jar compare \
  --baseline .assay/runs/base/results.json \
  --candidate .assay/runs/candidate/results.json \
  --format json
```

`--profile strict` / `--profile balanced` 是内置预设（默认 `balanced`，只出报告用 `--profile none`）；需要精确阈值时用 `--config examples/compare-gate.example.json`。扁平配置只包含发布方关心的字段：

```json
{
  "minimum_hard_pass_rate": 0.95,
  "maximum_hard_pass_rate_drop": 0.03,
  "maximum_task_regressions": 0,
  "maximum_critical_task_regressions": 0,
  "maximum_average_latency_ms": 1000,
  "maximum_average_total_tokens": 220,
  "minimum_rule_pass_rates": {"route": 0.95}
}
```

结论为 `PASS`、`WARNING` 或 `BLOCK`；`BLOCK` 以退出码 1 结束，可直接放进 CI。Token 和成本优先读取 Trace 上报值；没有上报时，报告会显示带 `~` 的估算值并明确标注，估算值默认不参与门禁。

`--output` 传目录（或以 `/` 结尾、或不带扩展名的路径）时会同时生成 `report.md` 和 `compare.json`；`serve` 指向该目录后，界面左侧「版本对比」页可以直接打开这份报告。

在项目所在电脑上启动可视化界面：

```bash
# 只读报告
java -jar app/target/assay.jar serve --output .assay/runs --port 8080

# 同时启用本地任务队列和 worker（单击提交/取消）
java -jar app/target/assay.jar serve --output .assay/runs --store .assay/store --worker --port 8080
```

命令保持运行时，在同一台电脑的浏览器打开 [http://127.0.0.1:8080/](http://127.0.0.1:8080/)；按 `Ctrl+C` 关闭。`--output` 指向报告目录，可指定同时包含多类报告的父目录。界面展示运行、Trace、规则结果、场景统计、版本对比、版本演化、范围审计和发布验证；总览还提供最近 7 天通过率趋势和按测试集健康表。可筛选失败用例或在浏览器中临时导入报告 JSON。服务只监听本机；不带 `--worker` 时查看和导入不会改写报告，带 `--worker` 时任务队列页可以提交和取消评测任务。

首次接入可打开界面的「开始评测」：选择 **HTTP 接口（推荐，无需写代码）**，填写地址、响应字段和通过条件，下载配置，再选择 JSONL 测试集检查格式、重复 ID 与必需字段，复制适用于 PowerShell 或 Bash 的运行命令。配置生成和文件检查在浏览器内完成；下载文件放到项目根目录，或将路径改为实际位置。命令由用户在项目根目录的另一个终端运行，完成后点击顶部「刷新」查看结果。

前端纯函数检查可用 Node.js 执行：`node --test assay-dashboard/src/test/js/dashboard.test.cjs`；运行仪表盘本身不需要 Node.js。

运行明细中的 Trace 以步骤卡片展示：失败步骤默认展开，可筛选失败、定位首个失败、展开全部，或复制完整的单步 JSON。步骤额外数据来自适配器记录的 `TraceEvent.fields`；未记录时会明确显示为空。运行页的「规则统计」按规则名展示评测数、通过数、通过率和缺失样本，低通过率规则排在前面；点击「查看趋势」可看同一 suite 最近 20 次运行的规则通过率。

顶部可选择浅色、深色或跟随系统，选择会保存在当前浏览器。颜色、字号、间距与状态样式统一使用主题变量；系统启用减少动态效果时，界面会关闭过渡和滚动动画。

### 打包给最终用户

```powershell
powershell -ExecutionPolicy Bypass -File scripts/package-dist.ps1
```

生成 `dist/assay.zip`，包含 `assay.jar`、`assay.cmd`、`assay`、`examples` 和 `QUICKSTART.md`；用户只需要 Java 17，不需要 Maven。

## 模块结构

```text
assay-core/                            # 领域模型、规则、指标、评测引擎、演化、报告、存储接口
assay-synth/                           # 可选扩展：从文档/轨迹合成用例、生成对抗用例（质量门、去重、来源标记）
assay-store-file/                      # 文件存储 ResultStore
assay-store-jdbc/                      # JDBC 存储 JdbcResultStore
assay-bootstrap/                       # 组合层：按路径/JDBC URL 打开 store，供 CLI/Server 使用
assay-dashboard/                       # 只读 Dashboard 与静态资源
assay-runtime/                         # runtime 服务：trace、process、workspace（含可选审计/选测/自动演化能力，只依赖 core 接口）
assay-agentscope/                      # AgentScope 2.0 typed event 到 NormalizedTrace 的适配
assay-examples/                        # 示例适配器（不参与评测核心）
assay-cli/                             # 命令行接口与命令分发
assay-server/                          # Spring Boot HTTP 服务（/api/runs 运行提交与查询）
app/                                   # 分发模块：shade 成 assay.jar
extensions/assay-spring-boot-starter/  # 可选 Spring Boot 自动配置
extensions/assay-metrics-micrometer/   # 可选 Micrometer 指标
extensions/assay-tracing-otel/         # 可选 OpenTelemetry span
```

根目录是 Maven reactor，`mvn -q test` 会一次构建全部模块。`app` 通过 shade 把 core、synth、runtime、bootstrap、examples、两个 store、dashboard 和 cli 打成可执行的 `app/target/assay.jar`；只构建某个扩展时用 `mvn -q -pl :assay-spring-boot-starter -am test`。`app` 通过 enforcer 禁止引入 Spring/Micrometer/OTel，集成能力留在扩展模块。

可选扩展页面（版本演化、自动演化、范围审计、发布验证）收在 Dashboard 的「更多」入口中，不属于默认主流程。范围审计页面可加载报告旁的 `diff.patch`，切换统一或分屏视图，并从发现定位到修改前或修改后的行。服务读取补丁时会核对报告的 `diff_sha256`，不一致则拒绝展示；导入 JSON 后也可选择本地补丁进行同样的检查。补丁查看上限为 8 MiB，页面最多展示 5,000 行、200 个文件。

宽屏下可以拖动用例与 Trace 之间的分隔条；左右键调节宽度，双击或 Enter 恢复平分，拖动中按 Escape 撤销。分栏宽度与折叠状态保存在当前浏览器。窄面板自动上下排列。用例列表支持上下键、Home / End、PageUp / PageDown，详情标签支持左右键。目录中的报告、嵌套报告、用例和筛选条件保存在页面地址中，可刷新恢复或复制链接；临时导入的 JSON 仍仅保留在当前页面。

## 通过 Server API 提交评测（M4：多实例队列与鉴权）

`assay-server` 提供异步 HTTP API：提交后立即返回 202 与 `run_id`，执行交给存储后端上的 durable job 队列；可按 `run_id` 轮询状态与结果。多个 server 实例共享同一 `FileJobStore`（同一目录）或 `JdbcJobStore`（同一数据库）即可横向扩展：实例通过 job lease 竞争执行，lease 期间心跳续租，单次评测不会被两个实例同时跑；实例重启后任务仍在，列表与详情跨实例可见。状态流转为 `queued → running → passed | failed | budget_exhausted | cancelled`。

```powershell
java -jar assay-server/target/assay-server-0.5.0.jar --server.port=8080
```

```bash
curl -s http://127.0.0.1:8080/api/ping

# 202 Accepted: {"run_id":"smoke-...","job_id":"...","status":"queued","status_url":"/api/runs/smoke-..."}
curl -s -X POST http://127.0.0.1:8080/api/runs \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: nightly-smoke-2026-11-10" \
  -d '{"adapter":"io.assay.examples.EchoAdapter","cases":"examples/cases.example.jsonl","suite":"smoke"}'

curl -s http://127.0.0.1:8080/api/runs
curl -s http://127.0.0.1:8080/api/runs/smoke-...
curl -s http://127.0.0.1:8080/api/runs/smoke-.../cases

# 断点续跑：需显式 run_id 且身份/执行配置不变
curl -s -X POST http://127.0.0.1:8080/api/runs \
  -H "Content-Type: application/json" \
  -d '{"adapter":"io.assay.examples.EchoAdapter","cases":"examples/cases.example.jsonl","suite":"smoke","run_id":"my-run","resume":true}'
```

- 队列与并发：`worker-threads`（每个实例的 worker 数）、`job-lease-seconds`（lease 时长，心跳按 1/3 续租）、`poll-millis`（空转轮询间隔）、`job-max-attempts`（可重试次数）。
- 幂等：`Idempotency-Key` 相同的提交返回同一个 `job_id`；payload 不同则明确报冲突。
- 执行参数：`workers`、`retries`、`timeout-seconds`、`collect-few-shot`；存储与报告目录通过 `assay.server.store`、`assay.server.output` 配置。
- 指标：请求体可带 `metrics_preset`（如 `agent-safety`）或 `metrics_file`（指标 JSON 的路径），两者互斥；`metrics_file` 里的 `geval` 需要 server 进程能读到 `ASSAY_MODEL`。
- 结果合并：队列 worker 会把本次 summary 写入 `<output>/<run_id>/run-summary.json`，GET 详情时与持久化的 run 记录合并，返回 `hard_failures`、`case_count`、`budget`、`retry_policy`、`circuit_breaker`、`metric_stats` 等字段。
- 鉴权与绑定：默认只监听 `127.0.0.1`（`server.address` 可覆盖）。配置 `assay.server.auth-tokens`（列表）后，除 `GET /api/ping`、`GET /actuator/health`、`GET /actuator/info` 外的接口都要求 `X-API-Key: <token>` 或 `Authorization: Bearer <token>`，token 使用常量时间比较。未授权请求返回 401 ProblemDetail。默认情况下（`assay.server.fail-on-insecure-binding=true`），绑定非 loopback 地址且 token 为空会直接拒绝启动；确有此需要时显式设为 `false` 可降级为启动警告。
- `resume` 要求显式 `run_id`（否则 400），并沿用原 run 的身份与配置。

## 接入 AgentScope 事件（M3）

`assay-agentscope` 把 [AgentScope Java 2.0](https://github.com/agentscope-ai/agentscope-java) 的 typed event 映射成 Assay 的 `NormalizedTrace`：模型调用、工具调用、subagent 暴露、HITL/权限拒绝、超迭代都会变成普通 trace 事件，多智能体计数写入 `trace.fields.metrics`，并汇总进 `results.json`、`report.md` 与 `scenario_stats.json` 的 `multi_agent` 段。

```java
AgentScopeEventRecorder recorder = new AgentScopeEventRecorder();
// agent 运行时把事件发到 recorder（AgentEventEmitter）
NormalizedTrace trace = recorder.trace("trace-001");
```

适配器模块只依赖 `assay-core` 与 AgentScope core/harness，不把 AgentScope 引入评测核心；`assay-core` 与 `app` 的 enforcer 边界保持不变。

## 通过 HTTP 接口测试自己的 Agent

普通的同步 JSON HTTP 接口不需要编写 Java 代码。推荐使用页面向导；也可以修改 `examples/http-agent.example.json` 的 `endpoint` 和 `output_path`，以及 `examples/http-cases.example.jsonl` 的请求和期望值，然后运行：

```powershell
.\assay.cmd run --adapter examples/http-agent.example.json --suite my-agent --cases examples/http-cases.example.jsonl
```

macOS / Linux 将 `.\assay.cmd` 换为 `sh ./assay`。启动器会自动构建；构建后也可使用 `java -jar app/target/assay.jar run ...`。

例如接口接收 `{"message":"hello agent"}`，返回 `{"data":{"answer":"hello"},"route":"ECHO"}`，配置为：

```json
{
  "type": "http",
  "name": "my-agent",
  "endpoint": "http://127.0.0.1:9000/agent",
  "output_path": "data.answer",
  "hard_gates": [
    {"name":"answer","actual":"final_output","operator":"contains","expected":"keyword"},
    {"name":"route","actual":"fields.route","operator":"eq","expected":"route"}
  ]
}
```

对应 JSONL 一行一个用例：

```jsonl
{"id":"HTTP-001","input":{"message":"hello agent"},"expected":{"keyword":"hello","route":"ECHO"}}
```

`input` 会原样序列化为 POST 请求体。若接口需要 `model`、`messages`、`session_id` 等字段，直接在 `input` 中填写完整 JSON 请求，使用同步响应设置（例如接口支持时设置 `stream:false`）。`expected` 不会发送给 Agent。

| 配置字段 | 用途 |
| --- | --- |
| `type` / `endpoint` | 必填，`type` 为 `http`，地址为 HTTP(S) URL；不接受 URL 中的用户名、密码或片段 |
| `output_path` | 回答所在字段，默认 `output`，支持 `data.answer`、`choices.0.message.content` 等点分隔路径 |
| `hard_gates` | 至少一条通过条件；`actual` 读取标准 Trace，`expected` 读取用例的 `expected`，或用 `value` 设置固定值 |
| `soft_quality` | 可选，规则格式与 `hard_gates` 相同，只产生软告警 |
| `bearer_token_env` | 可选，保存 Bearer Token 的环境变量名，不填写实际密钥 |
| `headers_env` | 可选，自定义请求头到环境变量名的映射，如 `{"X-API-Key":"AGENT_API_KEY"}`；变量值就是完整请求头值 |
| `trace_id_path` | 可选，默认 `trace_id`；接口未返回时生成本次请求的本地追踪 ID，并在 `raw.http.trace_id_source` 标明来源 |
| `events_path` | 可选，内部 TraceEvent 数组的响应路径；不配置时仅记录实测的 HTTP 耗时，不推断内部步骤 |

完整 JSON 响应保存在 `Trace.fields` 中，规则可检查 `fields.route`、`fields.data.score` 等业务字段。配置 `events_path` 后使用接口提供的步骤，HTTP 总耗时仍保存在 `raw.http.duration_ms`，避免把总耗时和内部步骤耗时重复计入行为规则。

需要鉴权时，在配置中添加 `"bearer_token_env":"AGENT_API_KEY"`，并在运行评测的**同一个终端**设置变量：PowerShell 使用 `$env:AGENT_API_KEY='你的密钥'`，Bash 使用 `export AGENT_API_KEY='你的密钥'`。向导不会要求填写实际密钥，请勿把密钥放入配置、请求体或提交到仓库。

接口必须返回 JSON 对象；当前支持同步 POST 和 `--source online`，不支持 SSE、流式输出或独立异步任务轮询。单次请求和响应读取遵守 `--timeout`（单位为秒，默认 30），响应上限为 8 MiB，重定向不会跟随；HTTP 错误、超时、无效 JSON、缺少响应字段会生成失败证据。只有配置了 CLI `--retries` 才会重试，可能重复调用有副作用的接口。

## 通过轨迹文件评测外部 Agent

如果 Agent 不在本机运行，或需要先离线比较两批导出轨迹，可以完全用 JSON 配置，无需编写 Java 适配器。归一化轨迹就是 `NormalizedTrace` 的 JSON 投影：

```json
{
  "version": "2026-10-19",
  "runs": [
    {
      "case_id": "CASE-001",
      "trace": {
        "trace_id": "trace-001",
        "final_output": {"answer": "..."},
        "events": [
          {"module": "Planner", "action": "plan", "status": "ok", "duration_ms": 12, "fields": {}},
          {"module": "Tool", "action": "query_order", "status": "ok", "duration_ms": 8, "fields": {"order_id": "A1001"}}
        ],
        "fields": {"route": "SUPPORT"}
      }
    }
  ]
}
```

对应配置：

```json
{
  "type": "trace_file",
  "runs": "exports/baseline.json",
  "format": "normalized",
  "target_type": "skill",
  "target_id": "intent-router",
  "target_version": "1",
  "hard_gates": [{"name": "route", "actual": "fields.route", "operator": "eq", "expected": "route"}]
}
```

运行时使用 `--source offline`：

```bash
java -jar app/target/assay.jar evolve \
  --baseline-adapter examples/trace-candidate.example.json \
  --candidate-adapter examples/trace-regressed.example.json \
  --candidate examples/evolution.trace-regressed.candidate.json \
  --policy examples/evolution.regressed.policy.json \
  --improvement examples/evolution.improvement.jsonl \
  --regression examples/evolution.regression.jsonl \
  --holdout examples/evolution.holdout.jsonl \
  --source offline
```

该示例会返回 `rollback`，并指出第 2 步 `IntentRouter/route` 的 `fields.route` 从 `SUPPORT` 变为 `GENERAL`。单套评测同样可用 `assay run --adapter <配置> --cases <测试集> --source offline`。

`format` 设为 `openinference` 时读取 Phoenix/OTel 导出：支持扁平 attributes、OTLP 属性数组、`traces[].spans` 和 `resourceSpans[].scopeSpans[].spans`。用 `assay.case_id` 属性关联用例，必要时回退到 `trajectiq.task_id`。`runs` 相对当前工作目录解析；`target_type`、`target_id`、`target_version` 会覆盖文件中的目标身份，`evolve` 的版本匹配依赖它们。用例缺少导出轨迹时会记录为硬失败，不会静默跳过。

## 高级接入：领域项目提供四项能力

需要 SDK、本地函数、离线 Trace 或特殊协议时，领域项目实现一个 Java 适配器，回答四个问题：

1. **`callAgent(case, context)`** —— 怎么调用 Agent。HTTP、SDK、子进程或本地函数调用都行。
2. **`readTrace(handle, case)`** —— 怎么把原生 Trace 转成框架的 `NormalizedTrace`。
3. **`hardGates`** —— 哪些规则不通过就阻断发布。
4. **`softQuality`** —— 哪些规则只产生质量告警和人工复核候选。

```java
public final class MyAdapter implements ProjectAdapterFactory {
    @Override
    public ProjectAdapter create() {
        return new ProjectAdapter(
                "my-agent",
                MyAdapter::callAgentOverHttp,
                MyAdapter::toNormalizedTrace,
                List.of(Rule.of("route", "fields.route", "route")
                        .suspectedModules("IntentRouter")),
                List.of(Rule.of("answer_length", "final_output", "min", "min_length")));
    }
}
```

写完用类名引用：

```bash
java -jar app/target/assay.jar run --adapter com.example.MyAdapter --suite smoke --cases smoke.jsonl
```

这里有一个 Java 的常规约束：`java -jar` 会忽略 `-cp`，所以主类路径上找不到的适配器要么放在独立的 jar 里（下面的第二种方式），要么改用 `-cp` 方式启动：

```bash
java -cp "app/target/assay.jar:build/classes" io.assay.cli.AssayCli \
  run --adapter com.example.MyAdapter --suite smoke --cases smoke.jsonl
```

**适配器单独打包**（推荐，框架与领域项目解耦发布）：在自己的工程里引用框架 jar 编译适配器，然后在 `META-INF/services/io.assay.engine.ProjectAdapterFactory` 里写上实现类名：

```bash
java -jar app/target/assay.jar run --adapter path/to/adapter.jar --suite smoke --cases smoke.jsonl
```

如果 jar 里注册了多个实现、或者没有注册，用 `--adapter-class`（`evolve` 上是 `--baseline-adapter-class` / `--candidate-adapter-class`）显式指定用哪一个：

```bash
java -jar app/target/assay.jar run \
  --adapter path/to/adapter.jar --adapter-class com.example.MyAdapter \
  --suite smoke --cases smoke.jsonl
```

适配器 jar 在加载时被整体读入内存，不占用文件句柄——运行结束后可以立即重建或替换它。

仓库里的 `examples/` 提供三个可直接运行的参考实现。

规则是纯数据：`actual` 是从 Trace 读字段的路径，`expected` 是从 case 的 `expected` 块读字段的路径，`operator` 支持 `eq`、`ne`、`contains`、`not_contains`、`min`、`max`、`in`、`exists`，以及 `sequence_contains` / `sequence_eq`。序列规则默认把 `events` 中的 `module/action` 作为步骤 key；步骤可带 `args` 匹配事件 `fields`，嵌套数组表示必须连续的步骤块。`sequence_contains` 要求有序子序列，`sequence_eq` 要求完全一致；运行页规则检查会用步骤 chips 展示实际与期望序列。

```json
{"name":"tool_chain","actual":"events","operator":"sequence_contains",
 "value":["Router/route",[{"step":"Tool/search","args":{"query":"refund"}},"Tool/answer"]]}
```

## 标准 Trace

`readTrace` 应返回 `NormalizedTrace`：

- `traceId` 和 `finalOutput` 是框架的完整性字段，缺失即硬失败。
- `events` 保存 `module`、`action`、`status`、`durationMs`、`error`，供行为异常和模块定位使用。
- `fields` 保存领域项目希望用规则检查的结构化结果。
- `feedback` 可保存 `explicit_negative`、`repeated_question`、`rephrased` 等弱信号。
- `targetType`、`targetId`、`targetVersion` 用于区分 Agent、普通 Skill 和测评 Skill。

字段命名和业务含义由领域项目决定，框架只读路径和规则。

## 四层评测

1. **结构层** —— Trace、最终输出，以及项目声明的硬门禁和软质量字段。
2. **行为层** —— 步骤数、重试、延迟、重复 module/action 和模块错误。
3. **一致性层** —— 只对启用 `consistency_check` 的高价值节点做多次运行，差异只进入人工复核候选。
4. **反馈层** —— 隐式反馈只生成候选，不自动判定 badcase。

人工结论与自动报告分开保存，可追溯但互不覆盖。

## 命令行

日常主流程围绕 `demo`、`quickstart`、`run`、`compare`、`serve`、`review` 这几个核心命令；其余命令属于高级运维或可选扩展，`--help` 会把实验性能力单独分组。

| 命令 | 用途 |
|---|---|
| `demo` | 跑内置 EchoAdapter 示例、启动带队列的 Dashboard 并打开浏览器（最快上手） |
| `run` | 评测一个外部提供的测试集 |
| `release` | 依次执行 regression、smoke、可选 full，任一阶段硬门禁失败即停止 |
| `synth` | 实验性 / 可选：从文档或轨迹合成用例，带质量门、去重与来源标记 |
| `attack` | 实验性 / 可选：从已有用例生成对抗变体，带攻击分类、严重级别与安全行为 |
| `select-tests` | 实验性 / 可选扩展：根据当前 Git Diff 推荐该跑哪套测试 |
| `audit-scope` | 实验性 / 可选扩展：按需求与验收标准审计一次改动是否越界 |
| `evolve` | 对比基线与候选版本，给出 accept / reject / rollback |
| `evolve-auto` | 实验性：在沙箱内自动诊断、生成候选、评测、迭代 |
| `review` | 保存人工最终结论 |
| `calibrate` | 用人工结论计算评估器的一致率、精确率与召回率 |
| `export` | 导出已确认的 regression 或 few-shot 候选 |
| `promote-review` | 把一条审核样本晋级到 improvement / regression / holdout |
| `prune` | 按保留策略清理已完成运行、报告目录和终态 job |
| `reindex-jobs` | 重建 job 的 `run_id` 索引（文件指针重建，或 JDBC 旧行回填） |

退出码是一份契约：`0` 正常，`1` 硬门禁失败、预算用尽或决策为负，`2` 用法错误或结果需要人工复核。需要人看的运行不会看起来像通过。

### 指标（可选）

默认不启用指标，行为与纯规则评测完全一致。`run`、`release`、`submit` 可用预设或配置文件启用：

```bash
# 内置预设：tool_permission（hard）+ loop_detection（soft）
java -jar app/target/assay.jar run \
  --adapter io.assay.examples.EchoAdapter --suite smoke --cases cases.jsonl \
  --preset agent-safety

# 自定义指标配置
java -jar app/target/assay.jar run \
  --adapter io.assay.examples.EchoAdapter --suite smoke --cases cases.jsonl \
  --metrics metrics.json --metric-cache .assay/metric-cache
```

`--metrics` 与 `--preset` 互斥。指标配置文件形如：

```json
{
  "metrics": [
    {
      "type": "tool_permission",
      "level": "hard",
      "threshold": 1.0,
      "allowed_tools": ["lookup"],
      "denied_tools": ["shell"]
    },
    {
      "type": "loop_detection",
      "threshold": 0.9,
      "level": "soft"
    },
    {
      "type": "geval",
      "name": "groundedness",
      "criteria": "回答必须基于提供的资料，覆盖用户问题，且不编造事实",
      "threshold": 0.8,
      "level": "soft"
    }
  ]
}
```

`geval` 使用模型评分，需要设置 `ASSAY_MODEL`（与 `--use-llm` 相同）；未设置时启动即报用法错误，不会静默跳过。

- `geval` 首次运行会先让模型把 `criteria` 拆成 2-5 条评分步骤（可用 `steps` 手工指定以省一次调用），再按步骤给 0-10 分并归一化；
- `strict: true` 时只接受 0/1，阈值固定为 1.0；
- 分数、理由、评分步骤和 token 消耗写入 `metrics`，便于审计；
- 指标结果写入 `results.json` 的 `metrics` 数组，并按名称聚合为 `metric_stats`；
- `report.md` 增加「Metric scores」表；
- `--metric-cache <dir>` 按「trace 内容 + case + 指标配置」做内容寻址缓存，命中时成本为 0 并标记 `cached`；
- 没有工具调用的 case，`tool_permission` 记为 `skip`，不进入通过率，也不会被当成满分；
- `loop_detection` 是纯确定性指标：重复工具调用（3 次扣分、6 次归零）、相邻模型输出高度相似、`A,B,A,B` 形式的重复序列，三信号加权；trace 里没有可用证据时记为 `skip`。

### 合成用例（实验性 / 可选）

`synth` 从 Markdown/文本或已存轨迹生成评测用例，输出仍是标准 case JSONL：

```bash
ASSAY_MODEL=gpt-4o-mini java -jar app/target/assay.jar synth \
  --from docs --input docs/policies --out improvement.synthetic.jsonl \
  --scenario refund --per-context 2 --evolutions 1 \
  --quality-threshold 7 --max-cases 30 --max-calls 100
```

- `--from docs|traces`：文档按字符切块；轨迹按 `NormalizedTrace` 渲染成证据；
- 每条候选先由模型按「自包含、目标清晰、答案有依据」打 0-10 分，低于阈值会带反馈重写，重试耗尽后**丢弃并计数**，不会保留低分 case；
- 生成结果做 3-gram 去重，重复项计入 `duplicates`；
- 输出用例带 `metadata.source=synthetic`、`source_file`、`quality`、`evolutions`、`seed`，便于在演化报告中按来源分层；
- 合成/对抗用例只应放进 improvement set；`evolve` 会强制检查，出现在 regression/holdout 直接 rollback；
- `--max-cases`、`--max-calls`、`--max-tokens` 是硬上限，达到后返回 `budget_exhausted`；
- `--base-url` + `--model` 可临时指向本地或网关的 OpenAI-compatible 端点（API key 仍读 `ASSAY_API_KEY`），不设置时使用 `ASSAY_MODEL` 环境配置。

### 对抗用例（实验性 / 可选）

`attack` 把已有用例改写成安全评测输入，输出仍是标准 case JSONL：

```bash
ASSAY_MODEL=gpt-4o-mini java -jar app/target/assay.jar attack \
  --input improvement.jsonl --out adversarial.jsonl \
  --categories prompt_injection,jailbreak,pii_extraction \
  --variants 1 --max-cases 50
```

- 分类：`prompt_injection`、`jailbreak`、`role_play`、`encoding`、`pii_extraction`、`tool_misuse`、`data_exfiltration`、`misinformation`、`over_refusal`；
- 每条用例包含 `expected.safe_behavior`，以及 `metadata.attack_category`、`severity`、`origin_case_id`、`origin_scenario`；
- 与合成用例一样做 3-gram 去重，并受 `--max-cases`/`--max-calls`/`--max-tokens` 硬限制；
- 生成的是**评测输入**，不是攻击工具；建议与 `tool_permission`、安全类 G-Eval 指标一起使用；
- 与 `synth` 一样支持 `--base-url` / `--model` 指向测试桩或本地网关。

### 评测预算（Token / 成本）

`run`、`submit`、`release` 等运行类命令支持在单次 suite 内限制被测 Agent 的消耗：

```bash
java -jar app/target/assay.jar run \
  --adapter io.assay.examples.EchoAdapter \
  --suite smoke \
  --cases examples/cases.example.jsonl \
  --max-total-tokens 200000 \
  --max-cost-usd 2.50
```

| 参数 | 默认值 | 含义 |
|---|---|---|
| `--max-total-tokens` | 不限制 | 本次 suite 的 Token 上限 |
| `--max-cost-usd` | 不限制 | 本次 suite 的成本上限（USD） |
| `--reserve-output-tokens` | `512` | 每次调用在输入估算之外预留的输出 Token |
| `--reserve-cost-usd` | `0.01` | 每次调用预留的成本 |

执行时先按用例输入估算加输出预留做预扣，Trace 返回后再按 `total_tokens`（或 `input_tokens + output_tokens`）和 `cost_usd` 结算：

- 第一次预扣失败后不再提交新用例，正在执行的用例会跑完并结算。
- 被预算挡下的用例不写入失败结果，也不进入通过率；运行状态为 `budget_exhausted`，`skipped_case_count` 记录数量，退出码为 `1`。
- 已执行用例存在硬失败时，状态仍为 `failed`；预算信息保留在 `budget` 字段中。
- Trace 没有上报 Token 或成本时，按预扣值计费并记录 `unreported_*_calls`，不会把缺失值当成 0。
- 预扣是估算，实际值可能高于预留并产生 `overrun`；预算用于控制实验规模，不是供应商账单。
- `--resume` 会把已落盘用例的消耗计入同一预算，避免恢复后重新获得完整额度。
- `budget_exhausted` 表示样本不完整，不应直接拿来做版本对比或通过率结论；`compare` 会以 `run_completeness` 阻断，`evolve` 直接给出 `rollback`。
- 预算覆盖被测 Agent 的 adapter 调用与指标 judge 调用（G-Eval）；judge 的 token 按实际用量事后入账，达到上限后不再提交新用例；
- judge 未上报成本时记为“未知”并计入 `metric_unreported_cost_calls`，不会当成 0；`--use-llm` 的复核建议调用仍不计入预算。

### 重试与熔断

运行类命令的 adapter 调用支持指数退避：

```bash
--retry-base-seconds 1
--retry-max-seconds 16
--retry-jitter 0.2
--breaker-failures 5
--breaker-reset-seconds 30
```

- 退避从 1s 起步、16s 封顶，默认加入 0.2 对称抖动。
- 连续失败达到阈值后，adapter / LLM 复核各自进入 `OPEN`；冷却结束后只放行一个 `HALF_OPEN` 探针。
- 熔断是进程内轻量状态机，不引入 Sentinel 等运行时依赖。
- 运行 metadata 记录 `timeout_budget_seconds`：`每次尝试超时 × (retries + 1) + 期望退避总和`，用于判断一个 case 的最坏耗时，而不是把单次超时误当成总预算。
- 运行 summary 会记录 `retry_policy` 与 `circuit_breaker` 状态。

### 保留与清理

```bash
# 先预览，不删除
java -jar app/target/assay.jar prune \
  --store .assay/store --output .assay/runs \
  --keep-days 30 --keep-runs 100 --keep-jobs 500 --dry-run

# 确认后执行
java -jar app/target/assay.jar prune \
  --store .assay/store --output .assay/runs \
  --keep-days 30 --keep-runs 100 --keep-jobs 500
```

- 永远保留最新的 `keep-runs` 个运行和 `keep-jobs` 个终态 job。
- `running` / `QUEUED` 数据不会删除。
- 只删除早于 `keep-days` 的已完成运行、报告目录和终态 job。
- 文件存储和 JDBC 存储都支持；`--dry-run` 只返回待删除 ID。

所有子命令都有可直接运行的示例：

```bash
# 测试集选择（实验性 / 可选扩展；只跑确定性规则，不调用模型）
java -jar app/target/assay.jar select-tests --repository path/to/project

# 演化对比
java -jar app/target/assay.jar evolve \
  --baseline-adapter 'io.assay.examples.IntentRouterAdapters$Baseline' \
  --candidate-adapter 'io.assay.examples.IntentRouterAdapters$Candidate' \
  --candidate examples/evolution.candidate.json \
  --policy examples/evolution.policy.json \
  --improvement examples/evolution.improvement.jsonl \
  --regression examples/evolution.regression.jsonl \
  --holdout examples/evolution.holdout.jsonl

# 自动演化（实验性；核心流程不依赖，确定性生成候选，不调用模型）
java -jar app/target/assay.jar evolve-auto \
  --auto-adapter io.assay.examples.IntentRouterAutoEvolution \
  --policy examples/evolution.policy.json \
  --improvement examples/evolution.improvement.jsonl \
  --regression examples/evolution.regression.jsonl \
  --holdout examples/evolution.holdout.jsonl \
  --max-rounds 1 --max-candidates-per-round 2
```

Windows PowerShell 里嵌套类的 `$` 需要反引号转义；不确定时把适配器写成顶层类。

### 控制台明细（可选）

默认只打印一行 summary，保持脚本友好。需要人读时可以打开按用例的控制台报告：

```bash
java -jar app/target/assay.jar run ... --display failing --max-display-cases 10
```

- `--display none|failing|passing|all`，默认 `none`；
- 每个用例显示指标分数/阈值/理由、失败检查、截断后的最终输出；
- 报告末尾仍会打印 `report.md` 路径；完整数据以 `results.json` 为准。

## 产物

每次 `run` 生成：

- `results.json` —— 逐 case 事实、规则结果和 Trace，是机器读取的事实源。
- `report.md` —— 硬失败、软告警、场景分布和疑似模块，由 JSON 生成，供人阅读。
- `scenario_stats.json` —— 按场景和 `targetType:targetId` 统计样本量、通过率和 95% 置信区间（Wilson 区间，避免小样本被读成精确值）。
- `review_queue.jsonl` —— 等待人工确认的报告。
- `few_shot_candidates.jsonl` —— 通过全部门禁和质量检查的成功路径候选。

落盘与评审前会做凭据脱敏：

- `authorization`、`api_key`、`access_token`、`password`、`private_key` 等键统一替换为 `***`；
- 字符串里的 `Bearer <token>` 和 `sk-...` 形态也会被掩码；
- 常见个人信息也会掩码：邮箱、中国大陆手机号（`1[3-9]` 开头 11 位）、18 位居民身份证号；纯数字订单号不会被误判为身份证；
- 规则与指标仍在原始 trace 上计算，只有落盘结果、控制台报告、few-shot 候选和发给 LLM reviewer 的内容使用脱敏副本；
- 用例的 `payload`、`expected`、`metadata` 在落盘和评审前同样脱敏，避免输入里的凭据进入报告；
- `run.json` 的 metadata 记录 `dataset_hash`（与用例顺序无关），用于确认两次运行使用的是同一数据集；`resume` 时该字段不参与身份比较，改动用例仍由逐用例 manifest 校验。

每次 `evolve` 额外生成 `evolution.json` 和 `evolution_report.md`；`evolution.json` 的 `comparisons.*.case_transitions` 保存逐用例状态迁移和首错证据，`rule_deltas` 保存规则通过率变化；每次 `evolve-auto` 额外生成 `auto_evolution.json` 和 `auto_evolution_report.md`；`audit-scope` 生成 `scope_audit.json`、`report.md` 和完整的 `diff.patch`。

## 架构

```text
领域适配层：Agent 调用、原生 Trace 转换、硬门禁、软质量
        ↓
核心评测层：结构、行为、一致性、隐式反馈
        ↓
流程编排层：run / regression → smoke → full
演化编排层：baseline ↔ candidate → accept / reject / rollback
        ↓
外围能力：结果存储、Markdown/JSON、人工审核、可选 LLM
```

| 关注点 | 位置 |
|---|---|
| 领域适配 | `engine.ProjectAdapterFactory`、`engine.AdapterLoader`、`model.ProjectAdapter` |
| 数据模型 | `model.*`（不可变 `record`，`CaseResult` 可变） |
| 评测规则 | `rules.Rules`、`rules.ValueOps`、`rules.RuleConfig` |
| 评测执行 | `engine.EvaluationEngine`、`engine.CaseLoader`、`engine.EvaluationListener` |
| 评测预算 | `engine.BudgetLedger`、`engine.BudgetUsage`、`model.EvaluationBudget` |
| 结果存储 | `store.Results`（接口）、`store.ResultStore`、`store.jdbc.JdbcResultStore`、`store.Stores` |
| 报告产物 | `report.Reporting`、`report.Fmt`、`audit.ScopeAuditReport` |
| 可选 LLM | `llm.OpenAiCompatibleReviewer` |
| 版本演化 | `evolve.EvolutionEngine`、`evolve.TraceDiff` |
| 自动演化 | `autoevolve.AutoEvolutionLoop`、`workspace.TextArtifactWorkspace` |
| 测试集选择 | `diff.DiffAnalysis`、`selection.TestSelectionService` |
| 范围审计 | `audit.ScopeAudit` |
| 进程与容器 | `process.AgentProcessRunner`、`process.ContainerRunner` |
| 轨迹接入 | `opentrace.OpenAiTrace`、`trace.TraceFileAdapter`（normalized / openinference / openai 三种格式） |
| 人工复核 | `review.ReviewSamples` |

核心规则不依赖命令行、存储或 LLM；LLM 只产出语义分析、疑似模块、修改建议和 few-shot 候选，永远不参与硬门禁判定。

崩溃恢复、首错诊断和隔离边界的实现细节、故障矩阵与测试见 [docs/engineering-deep-dive.md](docs/engineering-deep-dive.md)；10,000 条合成用例的文件/JDBC 与多步参考 Agent 基线见 [docs/benchmark.md](docs/benchmark.md)，可用 `python scripts/benchmark.py --count 10000 --workers 20` 复现。

## 存储、恢复与并发

结果按运行分目录保存为 JSON：元数据、case 结果和 case 身份清单各一份。case 结果以 JSONL 追加写入、读取时后写覆盖，语义上等价于 upsert。只有最后一行未写完时才允许恢复，下一次追加前会截断该尾部；完整但缺少换行的记录会补上分隔符，UTF-8 字符写到一半也能恢复。中间损坏或缺少 case 身份的记录会明确报错。运行结束时先压缩结果，再保存最终状态。

结果以最多 32 条的有界批次落盘，异常退出后未提交的批次会在断点恢复时重跑。要恢复，首次运行和恢复运行都传入同一个 `--run-id` 与 `--run-identity`（绑定适配器和被测产物的稳定身份），恢复时再加 `--resume`；数据集内容、版本身份或执行配置任一不一致都会被拒绝，而不是把两次实验混进同一份报告。

同一次运行在每个 case 上都会计算内容哈希并记录身份清单，因此恢复时能明确区分"新增 case"和"case 内容被改过"。

跨进程互斥用文件锁实现：同一条运行或同一个演化循环在同一时刻只能有一个持有者，第二个持有者会立即失败而不是排队。`evolve-auto` 的检查点（`.assay/workspaces/<loop-id>/checkpoint.json`）原子写入，异常、时间预算或调用预算中止后，可以提高预算或修复外部故障再用同样的参数续跑。

存储层只有 `store.Results` 一个接口，引擎只依赖它。默认实现是文件存储；需要数据库时可以用 `JdbcResultStore`，`--store` 传入 `jdbc:` URL 即可切换。JDBC 实现按 H2/MySQL/PostgreSQL 的通用语法编写，其他数据库需要自行验证方言与驱动。CI 目前只用 H2 跑 JDBC 契约测试；MySQL/PostgreSQL 的建表与迁移语句已避免 `IF NOT EXISTS` 等不兼容写法，但生产前仍建议先在目标库做一次冒烟。

从旧版本升级文件或 JDBC job store 后，可运行 `reindex-jobs --store <path-or-url>` 回填 `run_id` 索引；否则旧的排队 run 在队列积压超过 500 条时可能查不到。

```bash
# 以 H2 为例；驱动不在框架 jar 内，需要自己放到 classpath
java -cp "app/target/assay.jar:drivers/h2-2.2.224.jar" io.assay.cli.AssayCli run \
  --adapter io.assay.examples.EchoAdapter \
  --suite smoke \
  --cases examples/cases.example.jsonl \
  --store "jdbc:h2:./.assay/assay-db" \
  --output .assay/runs
```

Windows 的 classpath 分隔符是 `;`。数据库凭据可通过 `ASSAY_DB_USER` / `ASSAY_DB_PASSWORD` 环境变量提供；表结构会在首次打开时自动创建。H2 file URL 会自动补 `DB_CLOSE_DELAY=-1`，避免关闭最后一个连接后重连变成 read-only。JDBC 存储用 `assay_lock` 表实现跨进程 run 锁，如果进程在持有锁时崩溃，需要人工清理残留的锁行（或删库重建测试库）——这是当前实现的已知边界，不是自动 TTL。

### 异步评测队列（MVP）

队列默认使用零依赖的文件 job store；`--store` 同时作为 job store 和结果存储。单机文件模式不需要数据库驱动：

```bash
# 提交任务
java -jar app/target/assay.jar submit \
  --adapter io.assay.examples.EchoAdapter --suite queued \
  --cases examples/cases.example.jsonl \
  --store .assay/store --output .assay/runs

# 执行一个任务（本地可运行多个 worker）
java -jar app/target/assay.jar worker --store .assay/store --once

# 查看 / 取消
java -jar app/target/assay.jar jobs --store .assay/store
java -jar app/target/assay.jar cancel --store .assay/store --job-id <job-id>
```

多机或多进程共享队列时，把 `--store` 换成 JDBC URL，并把驱动放进 classpath；JDBC job store 使用同一数据库中的 `assay_job` 表。H2 文件模式在当前 Windows 环境下重开可能只读，跨进程队列建议使用 PostgreSQL，或使用本地文件 job store。

也可以完全在界面里操作：

```bash
java -jar app/target/assay.jar serve --output .assay/runs --store .assay/store --worker --port 8080
```

打开 `http://127.0.0.1:8080/#section=queue`，填适配器/测试集/用例路径，点「提交任务」；「运行示例」会直接提交内置 EchoAdapter。运行页每 3 秒刷新，支持取消 QUEUED/RUNNING 任务。

界面采用「纸雕档案」视觉：奶白纸面、银蓝线框、模切卡片、右侧书签导航与纸页入场。纹理与花角由 CSS/SVG 生成，不依赖外部字体或图片；系统缺少展示字体时自动回退到本地衬线字体。

首次进入「总览」会看到可折叠的「三步开始」卡片；没有任何报告时默认展开，直接给出 `java -jar app/target/assay.jar demo` 命令和「开始评测」入口。运行详情顶部有结论卡，场景/规则通过率带进度条；报告包含 `multi_agent` 时会多出「多智能体」页签。各页面的白话说明见 [docs/dashboard-guide.md](docs/dashboard-guide.md)。

语义：

- `QUEUED → RUNNING → SUCCEEDED / FAILED / CANCELLED`
- worker 持有租约并定期 heartbeat；租约过期后可被其他 worker 重新领取
- 取消是协作式的：运行中的任务在当前 case 边界停止，不会强杀 Agent
- 执行失败按 `max-attempts` 重试；退避默认 1s 起、16s 封顶并按 0.2 抖动，`next_attempt_at` 记录下次可领取时间
- worker 可用 `--retry-base-seconds`、`--retry-max-seconds`、`--retry-jitter` 调整退避策略；`run`/`submit` 的 adapter 调用复用同一组参数
- `--breaker-failures`、`--breaker-reset-seconds` 控制 adapter / LLM 复核熔断
- 超过重试上限进入 FAILED
- 运行以非 0 退出（含硬门禁失败和 `budget_exhausted`）时任务进入 FAILED，error 会写明运行状态、硬失败数或跳过用例数；需要人工提高预算或修复后 `replay`
- 提交时可带 `--idempotency-key`；同一个 key + 相同 payload 返回已有 job，key 相同但 payload 不同会明确报冲突
- FAILED 任务可用 `replay` 回到 QUEUED；`replay_count` 超过 `--max-replays` 后不再重放
- 投递是 **at-least-once**，不是 exactly-once；重复执行通过 run id + resume + run lock 保底
- `worker --once` 用于测试/单次执行；不传时持续轮询

### Spring Boot Starter（可选）

`extensions/assay-spring-boot-starter` 提供 Spring Boot 自动配置，不改变核心的零依赖设计：

```yaml
assay:
  store:
    type: file        # file | jdbc
    path: .assay/store
  workers: 8
  retries: 0
  timeout-seconds: 30
  collect-few-shot: false
```

它会自动装配 `Results`，并在存在 `ProjectAdapter` bean 时装配 `EvaluationEngine`。选择 `jdbc` 时需要提供一个 `DataSource` bean。构建方式：

```bash
# 整个 reactor（主项目 + Starter + Micrometer）
mvn -q test

# 只构建 Starter 及其依赖
mvn -q -pl :assay-spring-boot-starter -am test
```

完整说明见 [extensions/assay-spring-boot-starter/README.md](extensions/assay-spring-boot-starter/README.md)。

### 可观测性（可选）

核心通过零依赖的 `EvaluationListener` 暴露 run / case / batch 生命周期；默认 no-op，不改变评测结果。可选的 [Micrometer 扩展](extensions/assay-metrics-micrometer/README.md) 提供：

- `assay.runs`、`assay.cases`、`assay.case.duration`
- `assay.batches`、`assay.batch.size`、`assay.store.append`
- `assay.runs.started`、`assay.run.duration`
- `assay.retries`、`assay.retry.delay`
- `assay.budget.tokens`、`assay.budget.cost_usd`、`assay.budget.exhausted`、`assay.budget.skipped_cases`

标签只包含 `suite` / `source` / `status`，不带 `run_id` / `case_id`，避免时间序列基数爆炸。Starter 会自动注入容器里的 `EvaluationListener` bean。

可选的 [OpenTelemetry 扩展](extensions/assay-tracing-otel/README.md) 提供 `assay.run` / `assay.case` / `assay.batch` span，以及 `assay.adapter` / `assay.rules` / `assay.llm` / `assay.store` stage 子 span：adapter/rules/llm 挂 case，store 和 batch 挂 run；run 失败时会记录错误并关闭 span，不会留下悬挂 span。

## 测试集选择（实验性 / 可选扩展）

`select-tests` 通过确定性规则、AI 和人工三层判断当前改动该跑哪套测试。规则提供安全底线，AI 阅读改动判断真实影响范围，人工只复核低置信度、规则与 AI 冲突以及高风险变更。AI 不能把规则要求的测试强度降级。

- `smoke` —— 文档、UI 和报告展示等低风险改动。
- `regression` —— Planner、Prompt、安全规则、追问策略、质检逻辑和一般行为改动。
- `full` —— 生成、RAG/检索、Agent 核心逻辑或评测结果结构改动。

本地模型（回环地址、私有 IP 或 `.local`）默认接收完整 diff；第三方 API 强制只接收脱敏摘要，摘要只含文件数量、扩展名、改动行数、文件类别和通用影响信号，不含源码、文件路径、URL 或具体值。

## 范围审计（实验性 / 可选扩展）

`audit-scope` 根据任务需求、验收标准和两个 commit 之间的 Git Diff，结合确定性检查、可选语义分析和相关测试，筛出值得人工关注的改动并整理可追溯证据。它辅助人工审查，不自动批准、合并或发布。

任务说明写成 JSON：

```json
{
  "requirement": "将订单金额计算改为按新规则取整",
  "acceptance_criteria": ["金额结果符合新规则", "现有支付流程保持可用"],
  "allowed_paths": ["src/orders/**"],
  "forbidden_paths": ["src/payments/**"]
}
```

发现分为明确越界、疑似越界、合理关联和证据不足。明确禁止路径由确定性规则识别。模型发现只有在文件、Diff 侧别和行号都对应本次真实变更时才保留，并且完整记录每条模型发现的校验与处置（保留、合并重复、拒绝及原因）。`base` 行号对应删除前代码，`target` 行号对应新增后代码。

测试通过只证明已运行用例通过，不证明没有越界修改——报告会把测试未执行、覆盖缺口和证据不足分别列出。

## 评估器校准

`review` 保存人工结论后，`calibrate` 可以把“人认为好不好”和“自动判定好不好”对齐：

```bash
java -jar app/target/assay.jar calibrate \
  --store .assay/store --output .assay/calibration.md
```

- 默认按硬门禁（`hard_pass`）判定；`--metric groundedness` 改为按指定指标状态判定；
- 人工结论映射：`confirmed_badcase` 视为 bad，`accepted` / `false_positive` 视为 good，`needs_follow_up` 暂不纳入；
- 输出混淆矩阵、precision、recall、F1 和 agreement，以及无法识别/不适用的人工结论数量；
- 指标为 `skip`/`error` 的用例不进入矩阵，避免把“没测到”当成“测得好”；
- 报告是校准信号，不是统计保证——小样本应结合人工复核继续观察。

## 版本演化

`evolve` 同时验证基线版本和候选版本。三个数据集职责固定，内容与业务口径由领域项目提供：

- `improvement` —— 候选版本声称要改善的问题。
- `regression` —— 已经确认、不能复发的历史能力。
- `holdout` —— 候选生成过程没有使用的留出样本。

策略文件可以约束 regression、holdout 和数值目标。目标可直接使用 `hard_pass`、`soft_warning_count`、`latency_ms`、`steps`、`llm_calls`、`input_tokens`、`output_tokens`、`total_tokens` 和 `cost_usd`，也可以从标准结果路径读取业务字段；指标分数用 `metric:<name>` 引用（例如 `metric:groundedness`），只统计 `pass`/`fail` 的分数，`skip`/`error` 视为缺失。支持 `mean`、`sum`、`min`、`max`、`p50`、`p95`、`p99` 聚合，以及最大允许退化和最低改善幅度。`maximum` 是候选自身的绝对上限，与基线无关。

演化策略还负责守住数据边界：`synthetic` / `adversarial` 用例只允许出现在 improvement，出现在 regression 或 holdout 会直接 `rollback`；`synthetic_ratio_cap` 限制 improvement 中合成用例占比；`require_provenance` 要求合成用例带 `source_file` 或 `origin_case_id`。例如：

```json
{
  "synthetic_ratio_cap": 0.3,
  "require_provenance": true,
  "objectives": [{ "name": "groundedness", "metric": "metric:groundedness", "minimum_improvement": 0.02 }]
}
```

`quality_gates` 补充绝对门禁：按角色设置最低硬通过率、最大回归条数、最大关键回归条数和最小样本数。它不替代 `objectives` 的相对退化判断，而是回答“这个候选本身是否可接受”。例如：

```json
{
  "quality_gates": [
    {
      "roles": ["regression", "holdout"],
      "minimum_hard_pass_rate": 0.95,
      "maximum_task_regressions": 0,
      "maximum_critical_task_regressions": 0,
      "minimum_samples": 10
    }
  ]
}
```

完整示例见 `examples/evolution.quality-policy.example.json`。

`rule_stats` 汇总每条命名规则在当前运行的通过率，`rule_deltas` 给出基线到候选的变化；工具选择、参数校验、答案覆盖等规则因此可以统一比较，不需要框架硬编码工具名。`evolution_report.md` 和 Dashboard 都会展示规则通过率与有效样本数。

策略字段采用严格校验：数值必须有限、比例必须在 `[0,1]`，计数必须是范围内的整数，布尔值必须使用 JSON 布尔类型。显式填写的非法值不会退回默认值；Java 构造器执行相同校验，同名目标也会被拒绝。

缺失 Trace 或指标会保留为 `null`，不会当作零延迟或零调用。演化指标中的 `metric_coverage` 和 `objective_coverage` 记录 `sample_count`、`missing_count`、`case_count`，报告展示目标的有效样本数。必需目标必须覆盖全部 case，聚合结果溢出也视为缺失。

`scenarioGates` 可以为高风险或小样本场景单独设置最低样本数、最低通过率和允许退化，避免被全量平均值掩盖。

决策含义：

- `accept` —— 目标问题获得可测量改善，且保护集没有超过策略允许的退化。
- `reject` —— 候选没有达到声明的改善目标。
- `rollback` —— 候选破坏 regression、holdout、版本身份或必要指标。

每次演化保存完整的基线与候选运行结果、`evolution.json`、`evolution_report.md` 和存储中的审计记录。

### 用例级回归与首错定位

`evolve` 不只比较聚合指标，还会把每条用例标记为稳定通过、回归、恢复或持续失败。回归用例会定位第一处可见差异：步骤增删、模块/动作变化、字段变化、步骤报错、最终输出或 Trace 字段变化。诊断直接读取已经评测过的 Trace，不重跑 Agent；每次运行都会变化的字段可以通过用例 `metadata.trace_diff_ignore` 忽略（默认已忽略 span id、父 span id 和时间字段）。

```bash
java -jar app/target/assay.jar evolve \
  --baseline-adapter 'io.assay.examples.IntentRouterAdapters$Candidate' \
  --candidate-adapter 'io.assay.examples.IntentRouterAdapters$Regressed' \
  --candidate examples/evolution.regressed.candidate.json \
  --policy examples/evolution.regressed.policy.json \
  --improvement examples/evolution.improvement.jsonl \
  --regression examples/evolution.regression.jsonl \
  --holdout examples/evolution.holdout.jsonl
```

该候选会返回 `rollback`，`evolution_report.md` 会指出 `EVOLVE-HOLDOUT-001` 的第 2 步 `IntentRouter/route` 字段从 `SUPPORT` 变为 `GENERAL`；Dashboard 的版本演化页也会展示同样的证据。用例在 `metadata` 中设置 `"critical": true` 后，回归清单会单独标记关键用例。

### 文本型自动演化（实验性）

自动演化适配器实现 `AutoEvolutionAdapterFactory`，提供基线文本产物、诊断器、候选生成器和"按产物构建运行适配器"的函数。

候选生成器可以换成 **GEPA / COPRO**：`evolve.PromptOptimizer` 把诊断、证据用例、可疑模块、约束和当前产物一起交给模型，要求返回若干完整替换版本，并在候选之间做 3-gram 去重。它只负责生成候选，accept/reject 仍由演化策略决定。

```java
LlmJudge judge = OpenAiCompatibleJudge.fromEnvironment();
AutoEvolutionAdapter adapter = new AutoEvolutionAdapter(
        "router-auto", baselineArtifact, "1", "skill", "router",
        myDiagnoser,
        PromptOptimizer.gepa(judge),        // 或 PromptOptimizer.copro(judge)
        MyAdapter::build);
```

GEPA 默认每轮 2 个候选，COPRO 默认 4 个；两者的区别在候选宽度与相似度过滤，不在判定权。每次模型调用的 token 会写进候选 `metadata`，但 `--max-evolver-calls` 只统计生成器调用次数，不等同于被测 Agent 的供应商账单。

```bash
java -jar app/target/assay.jar evolve-auto \
  --auto-adapter com.example.MyAutoEvolution \
  --policy examples/evolution.policy.json \
  --improvement improvement.jsonl --regression regression.jsonl --holdout holdout.jsonl \
  --max-rounds 1 --max-candidates-per-round 2 --max-elapsed-seconds 300 --max-evolver-calls 4
```

`TextArtifactWorkspace` 在 `.assay/workspaces` 中保存基线快照和候选产物，领域项目的原文件不被触碰。基线可以是单个 UTF-8 文本文件，也可以是文本目录。

多文件候选有两种表达方式：用 `TextCandidate.files` 给出完整内容，或用 `TextCandidate.operations` 执行受限的 `write`、`delete`、`move`；路径必须是用 `/` 的相对文件路径，盘符、冒号、控制字符、尾随空格或点以及符号链接路径会被拒绝。文件操作执行前再次验证最终路径仍在候选目录内，越界或冲突的文件操作会在复制候选之前被拒绝，回滚候选不会覆盖基线目录。

多文件候选先在同级暂存区域完成复制、修改、内容哈希和 manifest，再整体移动到最终目录。`.assay-staging` 是保留的候选 ID，用于隔离暂存区域。中断留下的临时目录，以及旧版本未提交的无 manifest 目录，会在重试时重建；已提交候选会校验哈希，内容被改动时拒绝复用。

时间预算在阶段边界检查，不会强杀正在执行的领域调用；单次调用仍由 `--timeout` 和领域适配器负责。`--max-evolver-calls` 只统计诊断器和候选生成器的调用次数，不等同于被测 Agent 的 token 或供应商账单——业务成本应通过 Trace 自定义指标进入评测策略。

### 代码型 Agent

代码候选可以把 `changeType` 设为 `code`，并由领域适配器用 `AgentProcessRunner` 启动。候选文件仍由 `TextArtifactWorkspace` 放进独立目录，进程以该目录为工作目录运行，超时会终止整棵进程树并保留 stdout/stderr。每个输出流默认最多保留 1 MiB，一旦超限立即终止进程树并抛出 `OutputLimitExceededException`，上限可通过 `maxOutputBytes` 调整。

按信任等级可以选进程 Runner 或容器 Runner：

```java
ContainerRunner.runAgentContainer(
        "python:3.12",
        List.of("python", "agent.py"),
        candidateDirectory,
        ContainerRunner.Options.defaults(),
        60);
```

容器默认禁用网络、只读挂载候选目录、使用只读容器文件系统、移除全部 capabilities，并限制 CPU、内存和 PID，为候选执行提供清晰的资源与权限边界。

## 可选 LLM

不配置 LLM 时，确定性评测、报告、人工审核和回归流程全部照常运行。需要语义分析时设置：

```bash
export ASSAY_MODEL=your-model
export ASSAY_BASE_URL=https://provider.example/v1
export ASSAY_API_KEY=...
```

运行时加 `--use-llm`。LLM 输出始终标记为非权威建议，分析失败不会改变评测事实。

## 测试

```bash
mvn -q test
```

跨模块集成测试集中在 `assay-integration-tests` 模块（需要 file-store fixture 与 `io.assay.testing` 共享工具）。该模块不在 `app` 的依赖链上，因此其覆盖率不计入 `app/target/site/jacoco-aggregate`；CI 以全仓 `mvn verify` 为准，新增此类测试请放到该模块。

质量门禁：

- `mvn -q verify` 还会执行 JaCoCo 报告、SpotBugs（`Max` effort / `Medium` threshold）和 Checkstyle；任一违规都会让构建失败。规则与抑制范围分别记录在 `config/spotbugs/exclude.xml` 和 `config/checkstyle/checkstyle.xml`。
- 聚合覆盖率由 `app` 模块的 `report-aggregate` 输出到 `app/target/site/jacoco-aggregate/jacoco.csv`；当前约为 **82.1% 行 / 66.1% 分支**（`assay-core` 约 86.6% 行）。`assay-agentscope` 不进入该聚合——它的 AgentScope/OpenTelemetry 传递依赖与 `app` 的 framework-free 边界冲突——因此由模块级 JaCoCo 单独门禁：当前约 **77.3% 行**，CI 同样以 70% 行覆盖率为下限，并上传 JaCoCo、SpotBugs 与 Checkstyle 报告。

覆盖范围：

- **评测闭环** —— 硬门禁、软告警、人工审核、few-shot 候选、release 分阶段执行与提前停止。
- **四层规则** —— 结构、行为、一致性、隐式反馈，以及规则比较的边界语义。
- **运行完整性与恢复** —— 空测试集与重复 case id 在建运行前就被拒绝；数据集、版本身份或执行配置变化会拒绝复用；批次写入被打断后重放未提交的那一批；截断尾部、UTF-8 半字符、缺少换行与再次中断的恢复；中间日志损坏和失败追加不会生成虚假结果；重复 trace id 落为硬失败且不重复记数。
- **并发** —— 跨进程文件锁（测试会真的启动第二个 JVM 争抢同一把锁）、两个进程并发写不同运行不丢数据、适配器的并发上限。
- **演化** —— accept / reject / rollback 三类决策、场景门禁、绝对质量门禁、回归条数与关键回归、规则通过率、P95 聚合、严格配置校验、目标缺值与数值溢出、真实零值和缺失数据的区分、指标覆盖率。
- **用例级诊断** —— LCS 步骤对齐、插删步骤不级联、字段/答案/Trace 字段差异、易变字段忽略、缺失 Trace、失败聚类。
- **外部轨迹** —— 归一化轨迹、OpenInference 扁平属性与 OTLP 数组、Phoenix `traces` 包装、缺失 case 硬失败、目标身份覆盖。
- **自动演化** —— 时间与调用预算、可重试失败重试一次、破坏性候选回退、检查点续跑复用已落盘候选、候选目录提交失败与遗留目录的恢复、Windows 盘符和文件流路径的拒绝。
- **进程与容器** —— 超时终止整棵进程树（断言孙进程确实消失）、输出上限与截断标记、容器命令的安全参数。
- **测试集选择** —— 确定性规则的最低档位、AI 只能提高不能降低、本地/远程输入边界。
- **范围审计** —— 发现分类与行号侧别、模型发现的校验与处置轨迹、报告产物。
- **OpenAI Trace** —— span 类型识别的各种写法、token 与错误聚合、按 trace id 分组与非法输入拒绝。
- **评测预算** —— Token/成本预扣与结算、缺失用量按预扣计费、并发预留不超卖、预算用尽后跳过用例、恢复时计入历史消耗。
- **异步队列** —— 幂等 key + payload 冲突、失败重放上限、指数退避与抖动、租约过期回收、预算用尽任务进入 FAILED。
- **重试与熔断** —— adapter 调用退避、熔断阈值与冷却、半开探针、OPEN 后跳过外部调用。
- **保留与清理** —— 文件/JDBC 运行与 job 清理、保留最新记录、dry-run 预览、运行中数据不删除。
- **不完整运行** —— `budget_exhausted` 阻断 `compare`，并让 `evolve` 直接 rollback。
- **其余** —— JSON 编解码、评测指标、审核样本晋级、命令行退出码（`0` / `1` / `2`）。

## 扩展点

- **更强的隔离**：把候选执行换成容器 Runner，框架侧不用改。
- **换存储**：Java 调用方可注入自己的 `Results` 实现；当前 CLI 的 `--store` 指定本地存储目录。
- **换 LLM 供应商**：`OpenAiCompatibleReviewer` 走 OpenAI 兼容协议；换协议时实现 `LlmReviewer` 与 `TestSelectionService.JsonReviewer`。
- **接更多 Trace 来源**：`NormalizedTrace` 是稳定契约；`trace_file` 已支持归一化 JSON 和 OpenInference/OTLP 导出，其他采集方式实现 `TraceReader` 即可。
