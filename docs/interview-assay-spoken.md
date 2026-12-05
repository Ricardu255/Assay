# Assay 面试口述稿（详细口语版）

> 这份文档不是论文，是“面试时怎么讲”的稿子。  
> 用法：先背 §0 的三句话，再按 §2 的开场练；§4 是展开，§5 是追问，§6 是故事。  
> 原则：**先讲人话，再讲术语；先讲取舍，再讲实现；不会的就说边界，不硬编。**

---

## 0. 先记住三句话

1. **Assay 是 Agent 的“发布前体检 + 退化定位”工具。**
2. **它不解决 Agent 怎么跑，解决的是“改完能不能发、变差了差在哪一步”。**
3. **硬门禁全部是确定性规则，LLM 只做辅助分析；首错是“首个可见分歧”，不是因果根因。**

面试里只要这三句没丢，后面就不会讲散。

---

## 1. 简历上的写法

### 1.1 项目一行

> **Assay｜领域无关的 Agent 评测与发布准出平台（个人项目）**  
> 解决 Agent 版本迭代中“改完能不能发、退化在哪一步”的问题：Trace 接入与归一化、四层评测、三集对比准出、LCS 首错定位、异步评测与资产回流。

技术栈：`Java 17 · Spring Boot 3 · JUnit 5 · JDBC · 原生 JavaScript`

### 1.2 四条 bullet

- **准出决策**：设计「结构 / 行为 / 一致性 / 隐式反馈」四层评测与 improvement / regression / holdout 三集对比；硬门禁全部由确定性规则执行，LLM 仅做语义分析与 few-shot 候选，输出可审计的 accept / reject / rollback 结论。
- **首错定位**：基于 LCS 对齐两次落盘 Trace，不重跑 Agent 即可定位首个分歧步骤、失败规则与失败簇，把“退化在哪一步”变成可复现证据。
- **Trace 接入**：抽象统一适配契约，将多框架的 model / tool / subagent 事件归一化为标准步骤模型；框架差异收敛在适配层，核心评测与报告不感知来源。
- **异步评测与资产回流**：实现带租约续租、超时回收、幂等提交的任务队列，支持文件 / JDBC 可插拔存储；将人工复核结论归档为 regression / few-shot / holdout 数据集，回流下一轮评测。

> 如果简历只放得下三条，删掉“Trace 接入”，把“多框架”并到第一条最后一句。  
> 如果投的是 AI 评测/平台岗，把第一条和第二条放最前；投 Java 后端，把异步队列放第二。

---

## 2. 开场怎么讲

### 2.1 30 秒版（自我介绍里用）

“我最近做的项目叫 Assay，是一个 Agent 评测和发布准出平台。它解决两个问题：第一，Agent 改完之后能不能发；第二，如果效果变差了，到底差在哪一步。

做法上，我先把不同来源的 Trace 归一化成统一结构，然后跑结构、行为、一致性、反馈四层评测，再用 improvement、regression、holdout 三组数据做对比，输出 accept、reject、rollback。如果候选变差，我会用 LCS 对齐两次已经落盘的 Trace，不重跑 Agent，直接定位第一个可见分歧。

整个项目是 Java 17、Maven 多模块，核心不依赖 Spring，文件存储和 JDBC 存储可以切换，评测任务走带租约的异步队列。”

### 2.2 90 秒版（面试官说“展开讲讲”）

“我可以从背景、做法和结果三个角度讲。

背景是，Agent 的版本迭代和普通后端不一样：它输出不稳定，跑一次通过不代表下一次通过；而且很多评测平台只告诉你‘分数掉了’，不告诉你‘哪一步开始掉的’。所以我想做的是一个发布准出闭环，而不是一个打分工具。

做法分四层：最上面是接入层，用 ProjectAdapter 把 Java、HTTP、离线 Trace、AgentScope 这些来源统一成 NormalizedTrace；中间是评测层，规则负责‘有没有’，指标负责‘多少分、为什么’，硬门禁只跑确定性规则；再上面是决策层，用三集对比和阈值输出 accept/reject/rollback；最后是诊断层，用 LCS 对齐两次 Trace，定位首个分歧和失败簇。

结果是，这个项目现在有 16 个 Maven 模块、20 多个 CLI 命令、500 多项 Java 测试和 100 多项集成测试，核心模块零运行时依赖，文件/JDBC 双存储，CLI、HTTP server、Dashboard 三个入口共用同一套队列和存储。”

### 2.3 3 分钟版（白板前）

按这个顺序讲，不要一上来报模块：

1. **问题**：Agent 版本迭代，缺的是“发布准出 + 退化定位”，不是“再做一个观测平台”。
2. **输入输出**：输入是适配器 + 测试集 + 规则/阈值；输出是逐 case 证据、三集对比、accept/reject/rollback、首错步骤。
3. **主链路**：RunSpec → JobStore → worker claim → EvaluationEngine → CaseEvaluator → Results → Reporting/Compare/TraceDiff。
4. **三个关键设计**：四层评测、LCS 首错、租约队列 + 双存储。
5. **一个取舍**：LLM 不进硬门禁，保证可复现；代价是语义判断弱，需要人工复核。
6. **边界**：单机、无分布式锁、首错不是根因；不吹生产级高可用。

---

## 3. 项目全景（面试官白板版）

### 3.1 架构图

```text
CLI / Server / Dashboard
          │  RunSpec
          ▼
   JobStore（文件 / JDBC）
          │  claim + lease + heartbeat
          ▼
   RunOrchestrator（并发、批处理、resume、release）
          │
          ▼
   ProjectAdapter ──► 被评测 Agent
          │  原生 Trace
          ▼
   NormalizedTrace
          │
          ▼
   CaseEvaluator（重试、规则、指标、脱敏）
          │
          ▼
   Results（文件 / JDBC）
          │
          ├──► Reporting（report.md / results.json）
          ├──► Compare / Evolve（三集对比、决策）
          └──► TraceDiff（LCS 首错、失败簇）
```

### 3.2 依赖方向

一句话：**core 定义接口，适配器实现接口，runtime 只用接口，bootstrap 负责组装，cli/server 负责入口。**

- `assay-core`：只依赖 JDK；放 model、engine、rules、metrics、evolve、release、compare、report，以及 `Results`、`JobStore`、`ProjectAdapter` 这些端口。
- `assay-store-file` / `assay-store-jdbc`：实现 `Results` 和 `JobStore`。
- `assay-runtime`：评测执行、进程、Trace、审计、选择、评审、自动演化；只依赖 core 接口，不知道具体 store。
- `assay-bootstrap`：按路径或 `jdbc:` URL 打开具体 store，是唯一的组合层。
- `assay-cli` / `assay-server` / `assay-dashboard`：三个入口。
- `extensions/*`：Spring Boot Starter、Micrometer、OTel，可选。

面试官如果问“为什么 core 不依赖 Spring”，你就答：**为了单 jar、离线、可移植、可审计；JDBC/Spring/OTel 都在外围，Enforcer 和 ArchUnit 守住边界。**

### 3.3 一次评测的生命周期

1. CLI / Server / Dashboard 构造 `RunSpec`；
2. 提交到 `JobStore`，拿到 `job_id` / `run_id`；
3. worker 通过租约 `claim`，后台心跳续租；
4. `EvaluationEngine` 通过 `ProjectAdapter` 调用 Agent；
5. `CaseEvaluator` 归一化 Trace、重试、跑规则和指标、脱敏；
6. `RunOrchestrator` 控制并发窗口、批式落盘、resume、run 元数据；
7. `Results` 写 `results.json`、`cases.jsonl`、`run-summary.json`；
8. `Reporting` 生成 `report.md`、场景统计、review queue、few-shot 候选；
9. Dashboard/CLI 展示，`compare` / `evolve` 做版本对比和首错诊断。

---

## 4. 核心模块，一段一段讲

### 4.1 Trace 接入：把“各家格式”挡在核心外面

**一句话**：核心只认 `NormalizedTrace`，不认 OpenAI、AgentScope、OpenInference。

`ProjectAdapter` 只有四个能力：

1. `callAgent(case, context)`：怎么调用 Agent；
2. `readTrace(handle, case)`：怎么把原生 Trace 转成 `NormalizedTrace`；
3. `hardGates`：哪些规则阻断发布；
4. `softQuality`：哪些规则只告警。

接入方式有四类：

- Java 适配器：直接实现接口；
- HTTP：配置 endpoint、output_path、events_path，框架内置调用和读取；
- 离线 Trace：normalized、OpenInference/OTLP、Phoenix；
- AgentScope：typed event 在 `assay-agentscope` 里单独适配。

**面试官可能问“接入一个新框架要改核心吗？”**  
不用。新增一个 adapter 模块，实现 `readTrace`，核心评测、报告、对比都不动。框架差异收敛在适配层，这是我最想强调的设计点。

### 4.2 四层评测：规则和指标不是一回事

四层是：

1. **结构层**：Trace 完整吗、最终输出有没有、项目声明的字段在不在；
2. **行为层**：步骤数、重试、延迟、重复 module/action、模块错误；
3. **一致性层**：高价值节点多次运行，差异进入人工复核；
4. **反馈层**：隐式反馈只生成候选，不自动判 badcase。

规则和指标的区别，你可以用一句话讲：

> **规则回答“有没有”，指标回答“多少分、为什么”。**

- 规则是纯数据：`actual` 从 Trace 读路径，`expected` 从 case 读路径；10 种操作符：`eq`、`ne`、`contains`、`not_contains`、`min`、`max`、`in`、`exists`、`sequence_contains`、`sequence_eq`。
- 规则分 `hard` / `soft` / `candidate`：hard 阻断发布，soft 只告警，candidate 进人工复核。
- 指标是带 `score / threshold / reason / breakdown / evidence / status` 的检查；状态有 `PASS / FAIL / SKIP / ERROR / NOT_EVALUATED`。
- `SKIP` 是“没测到”，`ERROR` 是“测失败”，两者都不进通过率分母，不能伪装成通过。

**LLM 的边界**：默认只做语义分析、疑似模块、修改建议、few-shot 候选；硬门禁必须确定、可复现、可审计。G-Eval 是 opt-in 的语义指标，不能宣传“judge 准确率”。

### 4.3 三集对比与准出：不要只看平均分

三组数据：

- `improvement`：用来找方向、允许合成数据；
- `regression`：必须守住的历史回归；
- `holdout`：最后验收，不能拿来反复调参。

决策顺序你可以背这个版本：

1. 版本身份不匹配 → rollback；
2. regression 有硬失败、通过率下降、软告警增加 → rollback；
3. holdout 有硬失败、跌幅、软告警 → rollback；
4. 场景门禁不过 → rollback；
5. 绝对质量门禁不过 → rollback；
6. 数值目标缺失/退化/超上限 → rollback；没改善 → reject；
7. 都没有，且满足改善要求 → accept。

**隐藏回归**是很好的例子：baseline 通过 A-E，candidate 通过 A-D+F，通过率都是 50%，但 `regressed=[E]`、`recovered=[F]`。如果 `maximum_task_regressions=0`，直接 rollback——平均分一样，但 E 确实退化了。

**浮点容差**也是真实坑：0.9 − 0.87 在二进制浮点里是 0.030000000000000027，直接 `> 0.03` 会把本应 PASS 的候选判 BLOCK。所以门禁层所有比率/上界比较都加了 `1e-12` 容差。原则是：**发布准出系统里，误判 BLOCK 比漏判更致命。**

### 4.4 LCS 首错：把“失败了”变成“哪一步、哪个字段”

输入是 baseline 和 candidate 两份 `NormalizedTrace`，输出是 `first_divergence` 和后续 `divergences`。

算法分六步：

1. 抽步骤 key：`module + "\0" + action`；
2. 对 key 序列做 LCS，回溯锚点；
3. 锚点之间的缺口：同位置配对为替换/重排，剩下的是新增/缺失；
4. 匹配上的步骤比较 `error → status → fields`；
5. 字段 diff：map key 并集、list 下标、标量 `ValueOps.equal`；
6. 没有步骤差异，再比 `final_output` 和 trace 级 fields。

**为什么不用逐位置比较？**  
前面插入一步，后面全部错位，首错会误报在第一步。LCS 把增删限制在局部，代价是 O(n×m)，所以有 300 步上限；超过就退化成位置比较。

**噪声怎么控制？**  
默认忽略 `span_id`、`parent_span_id`、时间、耗时字段；用例可以用 `metadata.trace_diff_ignore` 追加。耗时问题交给指标/门禁，不交给诊断。

**边界要主动说**：首错是“首个可见分歧”，不是因果根因；两侧没 Trace 是 `missing_trace`，步骤一样但答案变了是 `final_output`，都一样是 `no_visible_divergence`。它进入报告和人工复核，不直接改变发布判定。

### 4.5 存储与恢复：崩溃后能继续，且不混数据

文件存储是 JSONL + manifest + 批式落盘；JDBC 是事务 + `run_id` 索引 + `DatabaseMetaData` 迁移。

恢复有三条规则：

1. 只允许最后一行未完成时截断；
2. 完整但缺换行，补分隔符；UTF-8 半字符可恢复；
3. 中间行损坏明确报错，不猜。

resume 的关键是 **case 内容哈希 + 身份清单**：数据集、身份、执行配置变了就拒绝 resume。哪些元数据允许变化，收敛在 `Results.metadataWithoutDerivedFields` 单点，文件/JDBC 不会语义漂移。

锁的差异也要讲：

- 文件锁靠 OS，进程死了句柄自动释放；
- JDBC 锁是 `assay_lock` 表 + `holder_id`，持锁进程每 15 秒心跳刷新 `acquired_at`，60 秒没心跳视为孤儿，其他进程可以接管；
- 心跳和释放都按 `holder_id` 作用域，被接管的旧进程复活也误删不了新锁行。

### 4.6 队列：至少一次，不是“恰好一次”

状态机：`QUEUED → RUNNING → SUCCEEDED / FAILED / CANCELLED`。

关键机制：

- worker 租约 + 心跳续租 + 过期回收；
- 取消是协作式的，在当前 case 边界停，不强杀 Agent；
- 取消和成功竞争终态时，取 `CANCELLED`；
- 幂等键绑定 payload 的 canonical JSON，不是只绑 key；同一个 key 配不同 payload 直接 409；
- 失败按 `max-attempts` 重试，指数退避 + 抖动；
- 投递语义是 **at-least-once**，不是 exactly-once；所以下游要幂等。

**面试官问“怎么防重复执行？”**  
答：租约保证同一时刻只有一个 owner；幂等键防重复提交；run lock 防同一个 run 并发；但网络分区/租约过期时仍可能重复执行，所以语义定为 at-least-once，不承诺 exactly-once。

### 4.7 Dashboard：为什么手写 SVG

Dashboard 是本地只读工具，要零构建、离线可用、单 jar 分发。所以图表全部手写 SVG/HTML：`barChart`、`groupedBar`、`donut`、`lineChart`、`stackedBar`。

`dashboard-model.js` 把不同报告统一成 view model：`runView`、`overviewView`、`compareView`、`autoView`、`releaseView`；页面只负责渲染，Node 测试直接测纯函数。

默认只读；只有 `serve --worker` 才开放提交/取消。HTTP 直提队列只允许 loopback、`X-Assay-Request: 1`、只写报告目录，路径做多重逃逸防护。

### 4.8 工程质量：不是“能跑就行”

- 16 个 Maven 模块，core 零运行时依赖；
- 500+ Java 测试、100+ 跨模块集成测试；
- Checkstyle、SpotBugs、JaCoCo、Maven Enforcer 全部进 `mvn verify`；
- ArchUnit 9 条规则固定依赖方向：core 独立、runtime 不依赖具体 store/入口、store 只依赖 core、bootstrap 只组合、dashboard/synth/examples 不反向依赖；
- CI 会 build Docker 镜像并真实运行一次容器，不是“只 build 不 run”；
- server 默认只监听 127.0.0.1，绑非 loopback 且没 token 时拒绝启动。

---

## 5. 高频追问（按面试官思路）

### Q1. 为什么做这个？和 LangSmith / DeepEval 有什么区别？

“LangSmith 这类更偏观测和实验管理，DeepEval 更偏单次指标打分。Assay 的差异点是**发布准出和退化定位的闭环**：不只是告诉你分数，而是告诉你 accept/reject/rollback，以及第一个可见分歧在哪一步。它是可以离线、单 jar、可审计的，适合在 CI 或本地做发布前门禁。”

### Q2. 为什么是四层，不是一套规则？

“一套规则只能回答‘有没有’，回答不了‘稳不稳定、值不值得人工看’。结构层保证输入完整，行为层看执行过程，一致性层处理非确定性，反馈层把隐式信号变成候选。分层的目的不是多，是**不同层进不同的决策**：硬门禁、软告警、人工复核。”

### Q3. 为什么 LLM 不进硬门禁？

“硬门禁要可复现、可审计、抗 prompt injection。LLM 的输出有随机性，还可能被输入注入，所以默认只做语义分析、疑似模块、修改建议和 few-shot 候选；G-Eval 是 opt-in，而且要明确它不承诺 judge 准确率。发布结论不能建立在一个不可复现的裁判上。”

### Q4. LCS 为什么不用普通 diff？复杂度多少？

“普通逐位置 diff 遇到‘前面插入一步’会整体错位，首错会误报。LCS 把增删限制在局部，能回溯锚点。复杂度是 O(n×m)，所以有 300 步上限，超过就退化成位置比较；字段 diff 最多 12 条。”

### Q5. 300 步上限不够怎么办？

“当前是硬边界，超过降级并明确标注。更好的做法是分段 LCS、按 span 树做层次对齐，或者对超长 Trace 只保留关键节点；这是后续方向，不是当前已实现的能力。”

### Q6. 首错是根因吗？

“不是。它只是首个可见分歧，能帮人快速定位，但不能把相关性说成因果。报告里会明确写‘首个可见分歧’，并给对齐统计和证据，最终判断还是靠人。”

### Q7. Agent 本身不确定，评测还有意义吗？

“有意义，但不能用一次运行下结论。我的做法是一致性层、样本覆盖、场景门禁、人工复核；对高价值节点多次运行，差异进复核。评测的目标不是消灭非确定性，而是让发布决策在非确定性下仍然可审计。”

### Q8. 三集怎么分？合成数据为什么只能进 improvement？

“improvement 用来找方向，可以放合成/对抗数据；regression 是历史回归，必须可信；holdout 是最后验收，不能拿来调参。合成数据如果进 regression/holdout，候选就在自己调过的数据上被评判，系统会直接 rollback。”

### Q9. accept / reject / rollback 怎么定？

“先看身份是否匹配，再看 regression，再看 holdout，再看场景门禁、绝对质量门禁、数值目标。任何一层硬失败或退化就是 rollback；没有退化但也没改善是 reject；全部满足才 accept。顺序不能乱，因为 rollback 的优先级高于 reject。”

### Q10. 什么是隐藏回归？

“baseline 和 candidate 通过率一样，但通过的 case 换了。比如 baseline 过 A-E，candidate 过 A-D+F，都是 50%，但 E 退化了。所以除了通过率，还要看 `regressed` 列表和 `maximum_task_regressions`。”

### Q11. 为什么文件/JDBC 双存储？为什么不只用数据库？

“文件存储是默认实现：零依赖、可读、易恢复，适合本地和 CI；JDBC 是给多实例、共享队列用的。两者共享同一套 `Results`/`JobStore` 语义，用契约测试保证不漂移。不是‘为了炫技’，是两种部署形态。”

### Q12. resume 怎么保证不混数据？

“case 内容哈希 + 身份清单；数据集、身份、执行配置变化就拒绝 resume。允许变化的元数据在 `Results` 接口单点定义，文件/JDBC 都调同一套逻辑。另外只允许最后一行未完成时截断，中间损坏直接报错。”

### Q13. 队列怎么防重复？at-least-once 怎么理解？

“租约保证同一时刻只有一个 owner；幂等键 + payload canonical JSON 防重复提交；run lock 防同一个 run 并发。但租约过期、网络分区时仍可能重复执行，所以语义是 at-least-once，不承诺 exactly-once。要 exactly-once 就得引入事务性消息或去重表，成本和复杂度更高。”

### Q14. 租约过期和取消竞态怎么处理？

“取消是协作式的，worker 在 case 边界检查取消标记；如果取消和成功同时发生，终态取 CANCELLED。租约过期后新 owner 可以接管，旧 owner 的写入按 holder_id 隔离，避免复活后误删新锁。”

### Q15. 16 个模块是不是过度设计？

“模块是按变更原因和依赖方向拆的，不是按行数拆。core 零依赖，runtime 只依赖接口，store 可替换，cli/server/dashboard 是三个入口。代价是模块多、构建复杂；收益是边界可测试、可选依赖不污染核心。如果只是一个小工具，确实不需要这么多模块；但这个项目要同时支持文件/JDBC、CLI/HTTP/Dashboard，拆分是合理的。”

### Q16. 4 万行，是你一个人写的吗？

“代码量确实不小，但大部分是测试、适配器、报告和前端。核心链路是我自己设计的：四层评测、三集决策、LCS 首错、队列和双存储。项目里也用了 AI 辅助写测试和文档，但关键设计、取舍和排错是我自己做的。您可以从任意一个模块问我，我可以现场讲代码。”

> 这题不要回避，也不要吹“全手写”。诚实说清楚“哪些是核心、哪些是配套”，比硬撑更加分。

### Q17. 最大的 bug / 最难的问题？

讲三个里的一个，见 §6。推荐讲 JDBC 孤儿锁，因为它是“文件锁语义对齐”的真实设计问题，不是 CRUD。

### Q18. 怎么测试评测器本身？

“`review` 保存人工结论，`calibrate` 输出混淆矩阵、precision、recall、F1、agreement；`skip/error` 记为 not applicable，不进矩阵。不能宣称 judge 准确率，只能报可复现的校准口径。”

### Q19. 安全怎么做的？

“server 默认只绑 127.0.0.1；绑非 loopback 且没 token 直接拒绝启动；token 常量时间比较；未授权 401 ProblemDetail；队列幂等冲突 409；Dashboard 直提只允许 loopback、`X-Assay-Request`、只写报告目录；路径做符号链接和逃逸防护。”

### Q20. 项目最大的不足？

“单机、没有分布式锁/leader election；JDBC 只在 CI 用 H2 跑契约，MySQL/PostgreSQL 需要目标库冒烟；没有真实生产流量；首错不是因果根因；LLM 语义判断弱。这些边界我在文档里都标了，不包装成生产级高可用。”

### Q21. 数据量到 10k case 怎么扩？

“先批处理 + worker 并发，JDBC 存储 + 索引，结果分页；Trace 接入流式化，报告摘要缓存；再往上就 worker 独立部署、对象存储、队列换 Kafka/RabbitMQ。当前是单机 + 可选 JDBC，不假装已经支持大规模。”

### Q22. 为什么手写 SVG，不用 ECharts？

“Dashboard 要离线、零构建、单 jar、CSP 简单；报告只需要结论一眼可见，不需要 BI 级交互。代价是交互能力有限，收益是分发和测试简单。”

---

## 6. 三个能讲 10 分钟的难点故事

### 故事一：浮点误差把 PASS 判成 BLOCK

**S（场景）**：balanced 预设下，0.9 − 0.87 在二进制浮点里是 0.030000000000000027，原来的 `> 0.03` 把本应 PASS 的候选判成 BLOCK。

**T（任务）**：门禁的判定本身必须可信，误判 BLOCK 比漏判更致命。

**A（行动）**：给门禁层所有比率/上界比较加 `1e-12` 容差，和 BudgetLedger 的既有惯例对齐；写“十进制阈值按书写语义生效”的回归测试。

**R（结果）**：候选不再被浮点误差误杀；这个 bug 也成了“怎么保证判定代码正确”的面试素材。

### 故事二：JDBC 孤儿锁

**S**：文件锁靠 OS，进程死了自动释放；JDBC 锁是插一行 `assay_lock`，正常 close 才删。进程被 kill 后锁行永久残留，同名 run 永远“already running”。

**T**：让 JDBC 锁具备文件锁的崩溃恢复语义。

**A**：持锁进程每 15 秒心跳刷新 `acquired_at`，60 秒没心跳视为孤儿，其他进程可接管；锁行带 `holder_id`，心跳和释放都按 holder 作用域。

**R**：进程崩溃后 60 秒内可恢复；旧进程复活也误删不了新锁行。关键不是“加心跳”，是**把文件锁的语义当成 JDBC 实现的对齐目标**。

### 故事三：LLM 输出是不可信输入

**S**：一段千层嵌套的模型输出触发 StackOverflowError；`Error` 不被 `RuntimeException` 捕获，直接炸穿调用线程。另外 synthesize 一次 429 就中止整个任务，已花的预算和已生成的 case 全作废。

**T**：外部数据进入框架的接缝处，不能信任。

**A**：JSON 解析加递归深度上限 200；解析失败降级为 `parse_error` 占位；LLM 客户端共享 JVM 级 HttpClient，429/5xx/IO 线性退避；单候选失败跳过，连续 3 次失败才中止；中止时带部分报告落盘。

**R**：模型输出再离谱也不会炸穿流程；长任务有部分产出，瞬时故障不清零已花预算。原则是：**故障的语义应该跟随调用方配置，而不是异常发生点。**

---

## 7. 系统设计延伸（面试官爱问）

### 7.1 如果要做成多租户 SaaS

- 加 `tenant_id` 到 run/job/case/manifest；
- 存储按 tenant 分区，查询强制带 tenant 条件；
- token/配额/审计日志；
- 队列按租户限流，避免一个大客户打满 worker；
- 报告和 artifact 加签名 URL，不暴露本地路径。

### 7.2 如果要做分布式

- 队列换数据库/消息队列，租约用 DB 行锁或 Redis；
- run lock 用数据库唯一约束或分布式锁；
- 结果存储换对象存储 + 元数据库；
- worker 无状态，水平扩展；
- 需要 leader election 做清理/补偿任务。

### 7.3 Trace schema 怎么演进

- 加 `schema_version`；
- 归一化层做向后兼容；
- 报告和对比只读统一模型，不直接读原始事件；
- 迁移时保留旧版本解析器，跑契约测试。

---

## 8. 诚实边界与禁语

**可以说**：

- 单机 + 可选 JDBC；
- 首错是“首个可见分歧”；
- LLM 默认非权威，G-Eval 是 opt-in；
- 500+ 测试、100+ 集成测试、覆盖率 80% 左右；
- secure by default：loopback + fail-fast。

**不要说**：

- “生产级高可用”“分布式集群”；
- “真实 LLM Agent 吞吐”；
- “judge 准确率”；
- “首错是根因”；
- “LLM 完全不参与判定”；
- “绝对安全”。

被追问时，宁可说“当前没做，原因是……”，也不要编一个没实现的方案。

---

## 9. 反问面试官（选 2-3 个）

- 团队现在 Agent 的发布准出是怎么做的？更看重离线评测还是线上指标？
- 评测结果出问题的时候，通常怎么定位是模型、prompt 还是工具链的问题？
- 团队更缺“评测平台”还是“Agent 运行时/工程化”？
- 如果我进来，前三个月最希望我交付什么？
- 团队怎么做 code review 和事故复盘？

---

## 10. 上场前检查清单

- [ ] 30 秒版能不看稿讲完；
- [ ] 90 秒版能画出架构图；
- [ ] 能讲清四层评测、三集决策、LCS 首错；
- [ ] 能讲清租约、幂等、at-least-once；
- [ ] 能讲一个真实 bug（浮点 / 孤儿锁 / LLM 输入）；
- [ ] 能说出三个边界（单机、首错非根因、LLM 非权威）；
- [ ] 被问“4 万行”时不慌，能说清核心与配套；
- [ ] 准备 2 个反问。

最后一句：**面试不是把 4 万行讲完，是把一条主线讲透。主线就是“归一化 → 四层评测 → 三集准出 → LCS 定位 → 队列/存储承载”。**
