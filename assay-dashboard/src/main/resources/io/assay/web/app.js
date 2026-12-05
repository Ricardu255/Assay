"use strict";

const sections = [
  ["overview", "总览", "▦"], ["setup", "开始评测", "+"], ["run", "运行记录", "▤"], ["compare", "版本对比", "⇋"],
  ["queue", "任务队列", "▶"], ["evolution", "版本演化", "⇄"], ["auto", "自动演化", "⟳"],
  ["audit", "范围审计", "◇"], ["release", "发布验证", "✓"]
];
const primarySections = new Set(["overview", "setup", "run", "compare"]);
const sectionHints = {
  run: "每次评测的用例、Trace、规则和原始证据。",
  compare: "同一批用例，比较两次已存运行的发布门禁。",
  evolution: "基线 vs 候选在 improvement / regression / holdout 三组数据上的决策。",
  auto: "自动诊断 → 生成候选 → 沙箱评测 → 接受 / 拒绝 / 回退的迭代记录。",
  audit: "检查 AI 改动是否越界，并查看 diff 证据。",
  release: "regression → smoke → full 的发布验证阶段。"
};
const labels = {
  passed: "通过", failed: "失败", warning: "软告警", accept: "接受", reject: "拒绝", rollback: "回退", ok: "成功", success: "成功", error: "错误", failure: "失败",
  completed: "已完成", running: "运行中", unknown: "未知", budget_exhausted: "预算用尽",
  time_budget_exhausted: "时间用尽", evolver_call_budget_exhausted: "调用预算用尽",
  no_acceptable_candidate: "无合格候选", no_candidates: "无候选", review_required: "需要复核",
  insufficient_evidence: "证据不足", no_obvious_issue: "未发现明显问题", clear_out_of_scope: "明确越界",
  suspected_out_of_scope: "疑似越界", reasonable_related: "合理关联", low: "低风险", medium: "中风险", high: "高风险",
  improvement: "改善集", regression: "回归集", holdout: "留出集", not_run: "未运行", related: "相关",
  hard: "硬门禁", soft: "软质量", candidate: "复核信号",
  queued: "排队中", running: "运行中", succeeded: "已完成", cancelled: "已取消",
  step_added: "新增步骤", step_removed: "缺失步骤", step_changed: "步骤变更", step_reordered: "步骤顺序",
  step_fields: "字段变化", step_error: "步骤报错", step_status: "状态变化", final_output: "最终输出",
  trace_fields: "Trace 字段", missing_trace: "缺少 Trace", no_visible_divergence: "无可见差异",
  pass: "通过", block: "阻断", info: "提示", estimated: "估算", critical: "关键", normal: "常规"
};
const state = { remote: [], imports: [], warnings: [], section: "overview", query: "", stack: [], request: 0,
  tab: "overview", caseFilter: "all", caseQuery: "", casePage: 0, caseIndex: 0, traceFilter: "all" };
const queueForm = { adapter: "io.assay.examples.EchoAdapter", suite: "ui-demo",
  cases: "examples/cases.example.jsonl", output: ".assay/runs", workers: "1", maxAttempts: "3" };
let queueTimer = null;
const setup = { mode: "example", shell: "powershell", jar: "app/target/assay.jar", adapter: "io.assay.examples.EchoAdapter",
  endpoint: "", outputPath: "output", tokenEnv: "", operator: "contains", expectedPath: "keyword",
  adapterClass: "", cases: "examples/cases.example.jsonl", suite: "smoke", output: ".assay/runs",
  casesText: AssayUI.exampleCases, validation: AssayUI.validateCases(AssayUI.exampleCases),
  filename: "内置示例", fileRequest: 0 };
function preference(key, fallback) {
  try { return JSON.parse(localStorage.getItem(`assay.${key}`)) ?? fallback; } catch { return fallback; }
}
function savePreference(key, value) {
  try { localStorage.setItem(`assay.${key}`, JSON.stringify(value)); } catch { /* Storage may be disabled. */ }
}
let preferredSplit = preference("caseSplit", 0.5), traceCollapsed = preference("traceCollapsed", false) === true;
let disposeSplit = () => {}, routeReady = false, restoringRoute = false, lastSection = null;
const view = document.getElementById("view");
const $ = (id) => document.getElementById(id);
const array = (value) => Array.isArray(value) ? value : [];
const object = (value) => value && typeof value === "object" && !Array.isArray(value) ? value : {};
const number = (value) => typeof value === "number" && Number.isFinite(value) ? value : null;
const escape = (value) => String(value ?? "").replace(/[&<>"']/g, (character) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[character]));
const json = (value) => escape(JSON.stringify(value ?? null, null, 2));
const count = (value) => number(value) ?? 0;
const integer = (value) => number(value) === null ? "—" : value.toLocaleString("zh-CN");
const percent = (value) => number(value) === null ? "—" : `${(value * 100).toFixed(1)}%`;
const decimal = (value, suffix = "") => number(value) === null ? "—" : `${value.toLocaleString("zh-CN", { maximumFractionDigits: 3 })}${suffix}`;
const delta = (value, percentage = false) => number(value) === null ? "—" : `${value > 0 ? "+" : ""}${percentage ? percent(value) : decimal(value)}`;
const kindName = (kind) => sections.find((section) => section[0] === kind)?.[1] || kind;
const current = () => state.stack.at(-1);
const items = () => [...state.imports, ...state.remote];
const badge = (value) => `<span class="badge ${/^[a-z_]+$/.test(String(value)) ? escape(value) : "neutral"}">${escape(labels[value] || value || "未知")}</span>`;
const date = (value) => {
  const parsed = new Date(value);
  return Number.isNaN(parsed.getTime()) ? "—" : parsed.toLocaleString("zh-CN", { month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit" });
};
const scrollMotion = () => matchMedia("(prefers-reduced-motion: reduce)").matches ? "auto" : "smooth";
$("theme-select").value = AssayTheme.choice();

function toast(message) {
  $("toast").textContent = message;
  $("toast").hidden = false;
  clearTimeout(toast.timer);
  toast.timer = setTimeout(() => { $("toast").hidden = true; }, 4500);
}

async function request(path, options = {}) {
  const response = await fetch(path, { cache: "no-store", ...options });
  const body = await response.json();
  if (!response.ok) throw new Error(body.error || `请求失败 (${response.status})`);
  return body;
}

async function refresh() {
  $("refresh-button").disabled = true;
  try {
    const catalog = await request("/api/catalog");
    state.remote = array(catalog.items);
    state.warnings = array(catalog.warnings);
    $("source-path").textContent = `报告目录：${catalog.root}`;
    $("refresh-time").textContent = `上次刷新 ${new Date().toLocaleTimeString("zh-CN")}`;
    if (state.stack.length) {
      const id = state.stack[0].item.id;
      if (state.remote.some((item) => item.id === id)) await restoreLocation();
      else render();
    } else render();
  } catch (error) {
    toast(`读取失败：${error.message}`);
    if (!items().length) view.innerHTML = `<div class="error-box">无法读取报告：${escape(error.message)}</div>${empty()}`;
  } finally {
    $("refresh-button").disabled = false;
  }
}

function navButton([kind, title, icon]) {
  return `<button class="nav-button ${state.section === kind ? "active" : ""}" data-section="${kind}" title="${title}" ${state.section === kind ? 'aria-current="page"' : ""}>
    <span class="nav-icon" aria-hidden="true">${icon}</span><span class="nav-name">${title}</span>
    ${["overview", "setup", "queue"].includes(kind) ? "" : `<span class="nav-count">${items().filter((item) => item.kind === kind).length}</span>`}</button>`;
}

function renderNavigation() {
  const primary = sections.filter(([kind]) => primarySections.has(kind));
  const advanced = sections.filter(([kind]) => !primarySections.has(kind));
  const advancedActive = advanced.some(([kind]) => state.section === kind);
  $("navigation").innerHTML = `${primary.map(navButton).join("")}
    <details class="nav-more">
      <summary class="nav-button nav-more-toggle ${advancedActive ? "active" : ""}" title="更多功能"><span class="nav-icon" aria-hidden="true">⋯</span><span class="nav-name">更多</span></summary>
      <div class="nav-more-menu">${advanced.map(navButton).join("")}</div>
    </details>`;
  $("section-label").textContent = kindName(state.section);
}

function heading(title, subtitle, eyebrow = "EVALUATION WORKSPACE", actions = "") {
  return `<div class="page-heading"><div><div class="eyebrow">${escape(eyebrow)}</div><h1 tabindex="-1">${escape(title)}</h1><p class="subtitle">${escape(subtitle)}</p></div>${actions}</div>`;
}

function stat(title, value, note, color = "") {
  return `<div class="stat"><div class="stat-label">${escape(title)}</div><div class="stat-value ${color}">${escape(value)}</div><div class="stat-note">${escape(note)}</div></div>`;
}

function rateMeter(value, tone = "positive") {
  if (number(value) === null) return "";
  const width = Math.max(0, Math.min(100, value * 100));
  return `<span class="rate-meter ${tone}" aria-hidden="true"><span style="width:${width}%"></span></span>`;
}

function rateCell(value, tone = "positive") {
  return `<div class="rate-cell"><span class="number ${tone}">${percent(value)}</span>${rateMeter(value, tone)}</div>`;
}

function rateTone(value) {
  if (number(value) === null) return "muted";
  return value >= 0.9 ? "positive" : value >= 0.7 ? "warning-text" : "negative";
}

function empty(title = "还没有评测结果", description = "运行评测后点击刷新，或导入已有 JSON 报告。") {
  return `<div class="empty"><div class="empty-symbol" aria-hidden="true">▤</div><h2>${escape(title)}</h2><p>${escape(description)}</p></div>`;
}

function warnings() {
  return state.warnings.length ? `<details class="warnings"><summary>${state.warnings.length} 份报告暂时无法读取</summary><ul>${state.warnings.map((warning) => `<li>${escape(warning)}</li>`).join("")}</ul></details>` : "";
}

function filteredItems(kind) {
  const query = state.query.toLocaleLowerCase();
  return items().filter((item) => (!kind || item.kind === kind)
    && `${item.name} ${item.path} ${item.status} ${item.suite || ""}`.toLocaleLowerCase().includes(query));
}

function artifactTable(records, limit = Infinity) {
  if (!records.length) return empty("没有匹配的记录", "切换分类、清空搜索，或导入一份报告。");
  return `<div class="table-wrap"><table><thead><tr><th>记录</th><th>类型</th><th>结果</th><th>用例 / 版本</th><th>更新时间</th></tr></thead><tbody>
    ${records.slice(0, limit).map((item) => `<tr><td><button class="record-name" data-artifact="${escape(item.id)}">${escape(item.name)}</button><div class="record-path">${escape(item.path)}</div></td>
      <td class="muted">${escape(kindName(item.kind))}${item.suite ? `<div class="record-path">${escape(item.suite)}</div>` : ""}</td>
      <td>${badge(item.status === "passed" && count(item.soft_warnings) > 0 ? "warning" : item.status)}</td>
      <td class="number">${item.kind === "run" || item.kind === "compare" ? `${integer(item.case_count)} <span class="muted">条</span>` : item.current_version ? escape(item.current_version) : "—"}</td>
      <td class="muted number">${escape(date(item.modified_at))}</td></tr>`).join("")}</tbody></table></div>`;
}

function suiteHealthTable(rows) {
  if (!rows.length) return `<div class="panel-body"><p class="muted">还没有运行记录。</p></div>`;
  return `<div class="table-wrap"><table class="suite-health-table"><thead><tr><th>测试集</th><th>最近运行</th><th>状态</th><th>通过率</th><th>硬失败</th><th>软告警</th><th>较上次</th></tr></thead><tbody>
    ${rows.map((row) => {
      const change = row.delta === null ? "—" : `<span class="trend-delta ${row.delta > 0 ? "positive" : row.delta < 0 ? "negative" : ""}">${delta(row.delta, true)}</span>`;
      return `<tr><td><strong>${escape(row.suite)}</strong><div class="record-path">${integer(row.runs)} 次运行</div></td><td class="muted number">${row.lastAt ? escape(date(row.lastAt)) : "—"}</td><td>${badge(row.status)}</td><td>${rateCell(row.passRate, rateTone(row.passRate))}</td><td class="number">${integer(row.hardFailures)}</td><td class="number">${integer(row.softWarnings)}</td><td>${change}</td></tr>`;
    }).join("")}</tbody></table></div>`;
}

function onboardingCard(open) {
  return `<details class="panel onboarding-card" ${open ? "open" : ""}>
    <summary>第一次使用？三步开始</summary>
    <div class="panel-body">
      <div class="eyebrow">PREMIER PAS · 首次使用</div>
      <h2>三步开始使用 Assay</h2>
      <ol class="onboarding-steps">
        <li><strong>运行内置示例</strong><pre>java -jar app/target/assay.jar demo</pre><span>无需 API Key；会跑一条 EchoAdapter 评测，并自动打开本界面。</span></li>
        <li><strong>查看证据</strong><span>在「运行记录」里点开 demo 运行，查看用例、Trace 和规则检查。</span></li>
        <li><strong>接入自己的 Agent</strong><span>进入「开始评测」，选择 HTTP 接口，按向导生成配置和运行命令。</span></li>
      </ol>
      <div class="form-actions"><button class="button primary" data-section="setup">开始评测 →</button><button class="button secondary" data-section="queue">任务队列</button></div>
    </div>
  </details>`;
}

function overview() {
  const data = AssayModel.overviewView(items());
  const recent = filteredItems().slice(0, 8);
  const onboarding = onboardingCard(items().length === 0);
  const statusSegments = [
    { label: "全部通过", value: data.runStatus.passed, color: "var(--chart-good)" },
    { label: "通过但有软告警", value: data.runStatus.warning, color: "var(--chart-warning)" },
    { label: "硬门禁失败 / 预算用尽", value: data.runStatus.failed, color: "var(--chart-bad)" }
  ].filter((segment) => segment.value > 0);
  const healthItems = data.health.map((row) => ({
    label: row.suite,
    value: row.passRate,
    color: AssayCharts.rateColor(row.passRate)
  }));
  const trendPoints = data.trend.buckets.map((bucket) => ({ label: bucket.label, value: bucket.passRate }));
  return `${onboarding}${heading("评测工作台", "先看结论，再看证据；从一次评测到版本对比，都在同一条路径上。", "EVALUATION WORKSPACE", '<button class="button primary" data-section="setup">开始评测 →</button>')}${warnings()}
    <div class="stats">${stat("评测运行", integer(data.runs), "包含基线与候选的独立运行")}
      ${stat("硬门禁通过率", percent(data.passRate), `${integer(data.totalCases)} 条已记录用例`, "positive")}
      ${stat("硬失败用例", integer(data.hardFailures), "需要优先关注的执行或门禁失败", data.hardFailures ? "negative" : "")}
      ${stat("复核信号", integer(data.softWarnings), "软告警与人工复核候选信号", data.softWarnings ? "warning-text" : "")}</div>
    <div class="chart-grid">
      <section class="panel"><div class="panel-head"><h2>运行状态</h2><span class="muted">按运行计数</span></div><div class="panel-body">${AssayCharts.donut({ segments: statusSegments, centerValue: integer(data.runs), centerLabel: "次运行", label: "运行状态分布", empty: "还没有运行记录。" })}</div></section>
      <section class="panel"><div class="panel-head"><h2>测试集健康</h2><span class="muted">通过率按用例加权</span></div><div class="panel-body">${AssayCharts.barChart({ items: healthItems, max: 1, format: "percent", label: "测试集硬门禁通过率", empty: "还没有可统计的测试集。" })}</div></section>
    </div>
    <section class="panel section-gap"><div class="panel-head"><h2>最近 ${data.trend.days} 天</h2><span class="muted">硬门禁通过率 · 按用例加权</span></div><div class="panel-body">${AssayCharts.lineChart({ points: trendPoints, min: 0, max: 1, format: "percent", label: `最近 ${data.trend.days} 天硬门禁通过率`, empty: `最近 ${data.trend.days} 天没有运行记录。` })}<div class="trend-summary"><span><strong>${integer(data.trend.totals.runs)}</strong> 次运行</span><span><strong>${integer(data.trend.totals.caseCount)}</strong> 条用例</span><span><strong>${integer(data.trend.totals.hardFailures)}</strong> 条硬失败</span></div></div></section>
    <div class="grid"><section class="panel"><div class="panel-head"><h2>最近记录</h2><span class="count-chip">${items().length} 份报告</span></div>${recent.length ? artifactTable(recent) : empty()}</section>
      <section class="panel"><div class="panel-head"><h2>按测试集健康</h2><span class="muted">最近运行优先</span></div>${suiteHealthTable(data.health)}</section></div>
    <div class="artifact-counts">${sections.slice(4).map(([kind, title]) => `<button class="kind-tile" data-section="${kind}">${title}<strong>${items().filter((item) => item.kind === kind).length} <span class="muted">份报告</span></strong></button>`).join("")}</div>`;
}

function setupPage() {
  const field = (key, title, note = "") => `<label class="form-field">${title}<input data-setup="${key}" value="${escape(setup[key])}" autocomplete="off">${note ? `<small>${note}</small>` : ""}</label>`;
  const http = setup.mode === "http";
  return `${heading("开始一次评测", "选择接入方式 → 检查测试集 → 生成配置。已有队列时可直接提交，否则复制命令运行。", "START AN EVALUATION", '<div class="detail-actions"><button class="button secondary" data-setup-run-example>运行内置示例</button><button class="button primary" data-setup-queue>去任务队列 →</button></div>')}
    <div class="setup-grid"><section class="panel"><div class="panel-head"><h2>1 · 选择适配器</h2></div><div class="panel-body form-grid">
      <label class="form-field full">接入方式<select id="setup-mode"><option value="example" ${setup.mode === "example" ? "selected" : ""}>内置 Echo 示例（无需 API Key）</option><option value="http" ${http ? "selected" : ""}>HTTP 接口（推荐，无需写代码）</option><option value="custom" ${setup.mode === "custom" ? "selected" : ""}>Java 类 / JAR 适配器（高级）</option></select></label>
      ${http ? `${field("endpoint", "Agent 接口地址", "同步 POST JSON 接口；请求体直接使用用例的 input。")}${field("outputPath", "回答在响应中的字段", "如 output、data.answer、choices.0.message.content。")}
      ${field("tokenEnv", "Bearer 密钥环境变量名（可选）", "如 AGENT_API_KEY；请勿在此粘贴密钥。无需鉴权时留空。")}
      <label class="form-field">通过条件<select data-setup="operator"><option value="contains" ${setup.operator === "contains" ? "selected" : ""}>回答包含期望关键字</option><option value="eq" ${setup.operator === "eq" ? "selected" : ""}>回答与期望值完全相等</option></select></label>
      ${field("expectedPath", "用例 expected 中的期望字段", "默认 keyword；填写 answer 可检查 expected.answer。")}${field("adapter", "HTTP 配置文件路径", "下载后放在项目根目录；文件名需与这里一致。")}
      <div id="setup-http" class="full" aria-live="polite"></div>` : `${field("adapter", "适配器类名或 JAR 路径")}${field("adapterClass", "JAR 内的类名（可选）", "JAR 已注册单个服务实现时可留空。")}
      <div class="full model-note">自定义适配器实现 ProjectAdapterFactory：调用 Agent、转换 Trace、声明硬门禁与软质量规则。可参考项目内的 app/src/main/java/io/assay/examples/EchoAdapter.java。</div>`}
    </div></section><section class="panel"><div class="panel-head"><h2>2 · 检查测试集</h2></div><div class="panel-body form-grid">
      ${field("cases", "JSONL 文件路径", "选择文件只检查内容；请确认此处是它在电脑上的实际路径。")}${field("suite", "测试集名称")}
      <label class="form-field full">选择 JSONL 文件进行检查<input type="file" id="setup-cases" accept=".jsonl,.ndjson,application/x-ndjson,text/plain"></label>
      <div id="setup-validation" class="full" aria-live="polite"></div>
      ${http ? '<div class="full"><button class="button secondary" data-setup-download="cases">下载 HTTP 测试集模板</button><p class="mini-note">修改 input 为接口需要的完整请求体，修改 expected 为真实期望，再选择修改后的文件进行检查。</p></div>' : ""}
      <details class="full"><summary>查看一行一个用例的格式</summary><pre>${escape(http ? AssayUI.httpCases : AssayUI.exampleCases)}</pre></details>
    </div></section></div>
    <section class="panel section-gap"><div class="panel-head"><h2>3 · 生成运行命令</h2><span class="muted">复制到终端运行</span></div><div class="panel-body form-grid">
      <label class="form-field">终端<select data-setup="shell"><option value="powershell" ${setup.shell === "powershell" ? "selected" : ""}>Windows PowerShell</option><option value="bash" ${setup.shell === "bash" ? "selected" : ""}>Bash / Zsh</option></select></label>
      ${field("output", "报告输出目录")}<details class="full"><summary>高级：JAR 路径与手写配置</summary>${field("jar", "框架 JAR 路径")}<p class="mini-note">HTTP 配置可手动增加 hard_gates / soft_quality 规则；fields 保存完整 JSON 响应，可用 fields.route 等路径检查业务字段。events_path 可接入真实内部步骤。</p></details>
      <div id="setup-commands" class="full"></div>
    <p class="mini-note full">如果本界面由 <code>serve --worker</code> 启动，可以直接点「去任务队列」提交；否则按上面的命令在终端运行。</p>
    </div></section><section class="panel section-gap"><div class="panel-head"><h2>4 · 查看报告</h2></div><div class="panel-body"><p class="subtitle">在项目根目录的终端运行命令。源码版启动器需要 JDK 17+ 和 Maven，会自动构建。完成后会打印 report.md 的位置；若当前界面查看的是同一输出目录，点击顶部刷新即可。否则运行查看命令打开界面。</p><button class="button secondary section-gap" data-section="run">查看运行记录 →</button></div></section>`;
}

function updateSetup() {
  if (setup.mode === "http") {
    const generated = AssayUI.httpConfig(setup);
    const casesReady = setup.validation && !setup.validation.errors.length;
    $("setup-http").innerHTML = generated.errors.length ? `<ul class="validation-errors">${generated.errors.map((error) => `<li>${escape(error)}</li>`).join("")}</ul>` :
      `<div class="form-actions">${casesReady ? '<button class="button primary" data-setup-submit-http>直接提交到队列</button>' : ""}<button class="button secondary" data-setup-download="config" ${setup.adapter.endsWith(".json") ? "" : "disabled"}>下载 HTTP 配置</button></div>
      <p class="mini-note">直接提交需要 <code>serve --worker</code>；也可以下载配置后在终端运行。</p><details class="section-gap"><summary>预览配置（不含密钥）</summary><pre>${json(generated.config)}</pre></details>
      ${setup.tokenEnv ? `<p class="mini-note">运行前，在同一个终端执行下方命令，将占位文字替换为实际密钥。配置与评测命令只保存变量名。</p><pre>${escape(setup.shell === "bash" ? `export ${setup.tokenEnv}='替换为你的密钥'` : `$env:${setup.tokenEnv}='替换为你的密钥'`)}</pre>` : ""}`;
  }
  const check = setup.validation;
  $("setup-validation").innerHTML = !check ? '<p class="muted">请选择测试集，检查后即可复制命令。</p>' :
    `${badge(check.errors.length ? "failed" : "passed")} <span class="muted">${escape(setup.filename)} · ${check.count} 条有效用例 · ${check.scenarios.length} 个场景</span>
    ${check.errors.length ? `<ul class="validation-errors">${check.errors.slice(0, 20).map((error) => `<li>${escape(error)}</li>`).join("")}</ul>` : ""}
    ${check.warnings.length ? `<details class="warnings"><summary>${check.warnings.length} 条提示</summary><ul>${check.warnings.slice(0, 20).map((warning) => `<li>${escape(warning)}</li>`).join("")}</ul></details>` : ""}`;
  const commands = AssayUI.setupCommands(setup), errors = [...commands.errors];
  if (!check) errors.push("尚未检查测试集。");
  else if (check.errors.length) errors.push("请先修正测试集错误。");
  $("setup-commands").innerHTML = errors.length ? `<ul class="validation-errors">${errors.map((error) => `<li>${escape(error)}</li>`).join("")}</ul>` :
    `<div class="command-head"><strong>运行评测</strong><button class="button secondary" data-setup-copy="run">复制运行命令</button></div><pre>${escape(commands.run)}</pre>
    <div class="command-head section-gap"><strong>启动报告界面</strong><button class="button secondary" data-setup-copy="serve">复制查看命令</button></div><pre>${escape(commands.serve)}</pre><p class="mini-note">查看命令会自动打开浏览器；实际地址以终端输出为准，按 Ctrl+C 关闭服务。</p>`;
}

function queuePage() {
  const field = (key, title, note = "") => `<label class="form-field">${title}<input data-queue-field="${key}" value="${escape(queueForm[key])}" autocomplete="off">${note ? `<small>${note}</small>` : ""}</label>`;
  return `${heading("任务队列", "提交后由本地 worker 执行；运行中任务支持取消，失败任务按最大次数重试。", "LOCAL JOB QUEUE", '<button class="button primary" data-queue-example>运行示例</button>')}
    <section class="panel"><div class="panel-head"><h2>提交评测</h2><span class="muted">需要 serve --worker</span></div><div class="panel-body form-grid">
      ${field("adapter", "适配器类名或配置文件", "示例：io.assay.examples.EchoAdapter")}
      ${field("suite", "测试集名称")}
      ${field("cases", "用例 JSONL 路径")}
      ${field("output", "报告输出目录")}
      ${field("workers", "评测 worker 数")}
      ${field("maxAttempts", "最大尝试次数", "worker 异常或租约过期时重试")}
      <div class="full form-actions"><button class="button primary" data-queue-submit>提交任务</button><button class="button secondary" data-queue-refresh>刷新</button><span class="mini-note">需要先运行 <code>assay serve --worker</code>；只允许本机访问。</span></div>
    </div></section>
    <section class="panel section-gap"><div class="panel-head"><h2>最近任务</h2><span class="muted">每 3 秒刷新</span></div><div id="queue-list" class="panel-body"><div class="rule-history-loading"><div class="skeleton skeleton-row"></div><div class="skeleton skeleton-row"></div></div></div></section>`;
}

function renderQueueRows(jobs) {
  if (!jobs.length) return `<p class="muted">还没有任务。点「运行示例」可以提交一条内置 EchoAdapter 评测。</p>`;
  return `<div class="table-wrap"><table><thead><tr><th>任务</th><th>状态</th><th>尝试</th><th>租约</th><th>操作</th></tr></thead><tbody>
    ${jobs.map((job) => `<tr><td><strong>${escape(job.run_id || job.job_id)}</strong><div class="record-path">${escape(job.adapter || "")} · ${escape(job.suite || "")}</div></td><td>${badge(String(job.status).toLowerCase())}${job.cancel_requested ? '<div class="mini-note">已请求取消</div>' : ""}${job.error ? `<div class="record-path">${escape(job.error)}</div>` : ""}</td><td class="number">${integer(job.attempts)} / ${integer(job.max_attempts)}</td><td class="record-path">${escape(job.lease_owner || "—")}</td><td>${["QUEUED", "RUNNING"].includes(job.status) ? `<button class="link-button" data-job-cancel="${escape(job.job_id)}">取消</button>` : "—"}</td></tr>`).join("")}
  </tbody></table></div>`;
}

async function refreshQueue() {
  const target = $("queue-list");
  if (!target || state.section !== "queue") return;
  try {
    const data = await request("/api/jobs?limit=20");
    target.innerHTML = renderQueueRows(array(data.jobs));
  } catch (error) {
    target.innerHTML = `<div class="rule-history-error"><p class="error-box">${escape(error.message)}</p><p class="mini-note">启动命令：<code>assay serve --worker</code></p></div>`;
  }
}

async function submitQueue(example = false) {
  const payload = example ? {
    adapter: "io.assay.examples.EchoAdapter", suite: "ui-demo",
    cases: "examples/cases.example.jsonl", output: ".assay/runs", workers: 1, max_attempts: 3
  } : {
    adapter: document.querySelector('[data-queue-field="adapter"]')?.value.trim(),
    suite: document.querySelector('[data-queue-field="suite"]')?.value.trim(),
    cases: document.querySelector('[data-queue-field="cases"]')?.value.trim(),
    output: document.querySelector('[data-queue-field="output"]')?.value.trim(),
    workers: Number(document.querySelector('[data-queue-field="workers"]')?.value || 1),
    max_attempts: Number(document.querySelector('[data-queue-field="maxAttempts"]')?.value || 3)
  };
  if (!payload.adapter || !payload.suite || !payload.cases) { toast("请填写适配器、测试集和用例路径。"); return; }
  try {
    await request("/api/jobs", { method: "POST", headers: { "Content-Type": "application/json", "X-Assay-Request": "1" }, body: JSON.stringify(payload) });
    toast(example ? "示例任务已提交。" : "任务已提交。");
    await refreshQueue();
  } catch (error) { toast(`提交失败：${error.message}`); }
}

async function cancelQueueJob(jobId) {
  try {
    await request(`/api/jobs/${encodeURIComponent(jobId)}/cancel`, { method: "POST", headers: { "Content-Type": "application/json", "X-Assay-Request": "1" }, body: "{}" });
    toast("已请求取消；运行中的任务会在当前 case 后停止。");
    await refreshQueue();
  } catch (error) { toast(`取消失败：${error.message}`); }
}

function stopQueuePolling() {
  if (queueTimer) clearInterval(queueTimer);
  queueTimer = null;
}

function listing() {
  const records = filteredItems(state.section);
  return `${heading(kindName(state.section), sectionHints[state.section] || "选择一份报告，展开指标、规则结果与原始证据。")}${warnings()}
    <section class="panel"><div class="panel-head"><h2>报告记录</h2><span class="count-chip">${records.length} 份</span></div>${artifactTable(records)}</section>`;
}

function detailHeader(context) {
  const payload = context.payload;
  const gate = object(payload.gate);
  const status = String(gate.status || payload.decision || payload.conclusion || (payload.status === "passed" && count(payload.soft_warnings) ? "warning" : payload.status) || "unknown").toLowerCase();
  return `<button class="link-button back" data-back>← ${state.stack.length > 1 ? "返回上一级报告" : "返回记录列表"}</button>
    ${heading(context.item.name, context.item.path || "当前报告内的嵌套运行", kindName(context.item.kind),
      `<div class="detail-actions">${badge(status)}<button class="button secondary" data-download>下载 JSON</button></div>`)}`;
}

function caseStatus(result) {
  return result.hard_pass !== true ? "failed" : count(result.soft_warning_count) > 0 ? "warning" : "passed";
}

function filteredCases() {
  const query = state.caseQuery.toLocaleLowerCase();
  return array(current().payload.results).map((result, index) => ({ result, index })).filter(({ result }) => {
    const item = object(result.case);
    return (state.caseFilter === "all" || caseStatus(result) === state.caseFilter)
      && `${item.case_id} ${item.scenario || ""}`.toLocaleLowerCase().includes(query);
  });
}

function renderCaseRows() {
  const cases = filteredCases();
  const lastPage = Math.max(0, Math.ceil(cases.length / 50) - 1);
  state.casePage = Math.min(state.casePage, lastPage);
  const pageCases = cases.slice(state.casePage * 50, (state.casePage + 1) * 50);
  if (!pageCases.some(({ index }) => index === state.caseIndex)) state.caseIndex = pageCases[0]?.index ?? -1;
  $("case-rows").innerHTML = pageCases.map(({ result, index }) => `<tr class="case-row ${state.caseIndex === index ? "selected" : ""}" data-case="${index}">
    <td><button class="record-name" data-case="${index}" tabindex="${state.caseIndex === index ? 0 : -1}" ${state.caseIndex === index ? 'aria-current="true"' : ""}>${escape(object(result.case).case_id)}</button><div class="record-path">${escape(object(result.case).scenario || "default")}</div></td>
    <td>${badge(caseStatus(result))}</td><td class="number">${array(object(result.trace).events).length}</td><td class="number">${count(result.soft_warning_count)}</td></tr>`).join("");
  $("case-count").innerHTML = `<span>${cases.length} 条匹配 · 每页最多 50 条</span><div class="pager"><button class="link-button" data-case-page="-1" ${state.casePage === 0 ? "disabled" : ""}>上一页</button><span>${state.casePage + 1} / ${lastPage + 1}</span><button class="link-button" data-case-page="1" ${state.casePage >= lastPage ? "disabled" : ""}>下一页</button></div>`;
  renderTrace();
}

function focusToken(element) {
  if (!element || element === document.body) return null;
  if (element.id) return { id: element.id };
  const data = Object.entries(element.dataset || {});
  return data.length ? { data, tag: element.tagName } : null;
}
function restoreFocus(token) {
  if (!token) return false;
  const element = token.id ? $(token.id) : [...document.querySelectorAll("button,summary,input,select")]
    .find((candidate) => candidate.tagName === token.tag && token.data.every(([key, value]) => candidate.dataset[key] === value));
  if (!element || element.closest("[hidden]")) return false;
  element.focus({ preventScroll: true }); return true;
}
function focusCase() { document.querySelector('#case-rows button[aria-current="true"]')?.focus({ preventScroll: true }); }

function mountSplit() {
  const container = document.querySelector(".case-layout"), handle = $("case-resizer");
  if (!container || !handle) return;
  let drag = null, ratio = preferredSplit;
  const apply = (next) => {
    const width = container.getBoundingClientRect().width;
    ratio = AssayUI.splitRatio(next, width);
    container.style.setProperty("--case-split", `${ratio * 100}%`);
    handle.setAttribute("aria-valuenow", Math.round(ratio * 100));
    handle.setAttribute("aria-valuemin", Math.ceil(260 / Math.max(width, 700) * 100));
    handle.setAttribute("aria-valuemax", Math.floor((1 - 314 / Math.max(width, 700)) * 100));
  };
  const persist = () => { preferredSplit = ratio; savePreference("caseSplit", ratio); };
  const finish = (cancel = false) => {
    if (!drag) return;
    const previous = drag; drag = null;
    if (cancel) apply(previous.ratio); else persist();
    document.documentElement.classList.remove("pane-dragging");
    if (handle.hasPointerCapture(previous.id)) handle.releasePointerCapture(previous.id);
  };
  handle.addEventListener("pointerdown", (event) => {
    if (event.button !== 0) return;
    event.preventDefault(); handle.focus();
    drag = { x: event.clientX, ratio, id: event.pointerId };
    handle.setPointerCapture(event.pointerId);
  });
  handle.addEventListener("pointermove", (event) => {
    if (!drag || Math.abs(event.clientX - drag.x) < 4) return;
    document.documentElement.classList.add("pane-dragging");
    apply(drag.ratio + (event.clientX - drag.x) / container.getBoundingClientRect().width);
  });
  handle.addEventListener("pointerup", () => finish());
  handle.addEventListener("pointercancel", () => finish(true));
  handle.addEventListener("lostpointercapture", () => finish(true));
  handle.addEventListener("dblclick", () => { apply(0.5); persist(); });
  handle.addEventListener("keydown", (event) => {
    if (event.key === "Escape" && drag) { finish(true); return; }
    if (!["ArrowLeft", "ArrowRight", "Home", "End", "Enter"].includes(event.key)) return;
    event.preventDefault();
    apply(event.key === "Enter" ? 0.5 : event.key === "Home" ? 0 : event.key === "End" ? 1 : ratio + (event.key === "ArrowLeft" ? -1 : 1) * (event.shiftKey ? 0.1 : 0.02));
    persist();
  });
  const observer = new ResizeObserver(() => apply(preferredSplit)); observer.observe(container); apply(preferredSplit);
  disposeSplit = () => { finish(true); observer.disconnect(); document.documentElement.classList.remove("pane-dragging"); };
}

function syncLocation(push = false) {
  if (!routeReady || restoringRoute) return;
  const params = new URLSearchParams({ section: state.section });
  const root = state.stack[0], context = current();
  if (root?.item.id && !root.item.id.startsWith("import-")) {
    params.set("report", root.item.id);
    const trail = state.stack.slice(1).map((entry) => entry.trail).filter(Boolean).join(",");
    if (trail) params.set("trail", trail);
    if (context.item.kind === "run") {
      params.set("tab", state.tab); params.set("filter", state.caseFilter);
      if (state.caseQuery) params.set("caseQuery", state.caseQuery);
      const id = object(array(context.payload.results)[state.caseIndex]?.case).case_id;
      if (id) params.set("case", id);
    }
  }
  if (state.query) params.set("q", state.query);
  const hash = `#${params}`;
  if (location.hash !== hash) history[push ? "pushState" : "replaceState"](null, "", hash);
}

async function restoreLocation() {
  const params = new URLSearchParams(location.hash.slice(1));
  restoringRoute = true;
  try {
    state.section = sections.some(([kind]) => kind === params.get("section")) ? params.get("section") : "overview";
    state.query = (params.get("q") || "").slice(0, 1000); $("global-search").value = state.query; state.stack = [];
    const id = params.get("report");
    if (id && state.remote.some((item) => item.id === id)) {
      await openArtifact(id);
      if (state.stack[0]?.item.id !== id) return;
      for (const trail of (params.get("trail") || "").split(",").filter(Boolean).slice(0, 8)) {
        const [type, first, second] = trail.split(":"), payload = current().payload;
        if (type === "run" && ["baseline", "candidate"].includes(first) && ["improvement", "regression", "holdout"].includes(second)) {
          const run = object(payload[`${first}_runs`])[second]; if (!run) break;
          inlineReport("run", run, trail);
        } else if (type === "proposal" && /^\d+$/.test(first) && /^\d+$/.test(second)) {
          const evaluation = array(object(array(payload.rounds)[+first]).candidates)[+second]?.evaluation;
          if (!evaluation) break; inlineReport("evolution", evaluation, trail);
        } else if (type === "stage" && /^\d+$/.test(first)) {
          const run = array(payload.stages)[+first]; if (!run) break; inlineReport("run", run, trail);
        } else break;
      }
      if (current().item.kind === "run") {
        if (["overview", "cases", "scenarios", "rules", "metrics", "multi", "raw"].includes(params.get("tab"))) state.tab = params.get("tab");
        if (["all", "passed", "warning", "failed"].includes(params.get("filter"))) state.caseFilter = params.get("filter");
        state.caseQuery = (params.get("caseQuery") || "").slice(0, 1000);
        const selected = array(current().payload.results).findIndex((result) => object(result.case).case_id === params.get("case"));
        if (selected >= 0) { state.caseIndex = selected; state.casePage = Math.floor(selected / 50); }
      }
    } else if (id) toast("报告已不在当前目录，请从列表重新选择。");
    render();
  } finally { restoringRoute = false; syncLocation(); }
}

function details(title, value, open = false) {
  return `<details ${open ? "open" : ""}><summary>${escape(title)}</summary><pre>${json(value)}</pre></details>`;
}

function sequenceArgs(args) {
  const entries = Object.entries(object(args));
  if (!entries.length) return "";
  const text = entries.map(([key, value]) => `${key}=${typeof value === "string" ? value : JSON.stringify(value)}`).join(", ");
  return `<span class="sequence-args" title="${escape(text)}">${escape(text)}</span>`;
}

function sequenceChips(steps, side, mismatch) {
  let flatIndex = 0;
  const walk = (items) => items.map((step) => {
    if (step.group) return `<span class="sequence-group">${walk(step.group)}</span>`;
    const index = flatIndex++;
    const bad = side === "expected" && index === mismatch;
    return `<span class="sequence-step ${bad ? "mismatch" : ""}" title="${escape(step.key)}"><span class="sequence-key">${escape(step.key)}</span>${sequenceArgs(step.args)}</span>`;
  }).join("");
  return walk(steps);
}

function sequenceView(check) {
  const expected = AssayUI.sequenceSteps(check.expected);
  if (!expected || !expected.length) return "";
  const actual = AssayUI.sequenceSteps(check.actual) || [];
  const mismatch = check.passed ? -1 : AssayUI.sequenceMismatch(check.actual, check.expected, check.message);
  return `<div class="sequence-view ${check.passed ? "passed" : "failed"}">
    <div class="sequence-row"><span class="sequence-label">实际</span><div class="sequence-track">${actual.length ? sequenceChips(actual, "actual", mismatch) : '<span class="muted">没有可读取的步骤</span>'}</div></div>
    <div class="sequence-row"><span class="sequence-label">期望</span><div class="sequence-track">${sequenceChips(expected, "expected", mismatch)}</div></div>
  </div>`;
}

function renderTrace() {
  const result = array(current().payload.results)[state.caseIndex];
  if (!result) { $("trace-detail").innerHTML = empty("没有匹配的用例", "调整状态或搜索条件。"); return; }
  const trace = object(result.trace);
  const checks = array(result.checks);
  const events = array(trace.events);
  const review = object(result.llm_review);
  const failures = events.filter(AssayUI.failedEvent).length;
  const visibleEvents = events.map((event, index) => ({ event, index })).filter(({ event }) => state.traceFilter !== "failed" || AssayUI.failedEvent(event));
  $("trace-detail").innerHTML = `<div class="trace-title"><strong>${escape(object(result.case).case_id)}</strong>${badge(caseStatus(result))}</div><div class="trace-content">
    <dl class="metadata"><dt>Trace ID</dt><dd>${escape(trace.trace_id || "无 Trace")}</dd><dt>目标版本</dt><dd>${escape([trace.target_id, trace.target_version].filter(Boolean).join(" · ") || "—")}</dd></dl>
    ${result.error ? `<div class="error-box section-gap">${escape(result.error)}</div>` : ""}
    <h3 class="section-gap">执行时间线 <span class="muted">${events.length} 步 · ${failures} 步失败</span></h3>
    ${events.length ? `<div class="trace-tools"><div class="button-group"><button class="button secondary" data-trace-filter="all" aria-pressed="${state.traceFilter === "all"}">全部步骤</button><button class="button secondary" data-trace-filter="failed" aria-pressed="${state.traceFilter === "failed"}">仅失败</button></div><button class="link-button" data-jump-error ${failures ? "" : "disabled"}>定位首个失败</button><button class="link-button" data-expand-events>展开全部</button></div>
    ${visibleEvents.map(({ event, index }) => `<details class="trace-event ${AssayUI.failedEvent(event) ? "error" : ""}" data-event="${index}" ${AssayUI.failedEvent(event) ? "open" : ""}><summary><span class="step-number">${index + 1}</span><span class="step-main"><strong>${escape(event.module || "未标注模块")}</strong><span class="step-action">${escape(event.action || "未标注动作")}</span></span>${badge(event.status || "unknown")}<span class="muted number">${decimal(event.duration_ms, " ms")}</span></summary><div class="event-body">
      ${event.error ? `<p class="step-error">${escape(event.error)}</p>` : ""}<div class="command-head"><strong>步骤字段</strong><button class="link-button" data-copy-event="${index}">复制步骤 JSON</button></div><pre>${json(event.fields || {})}</pre>
      ${Object.keys(object(event.fields)).length ? "" : '<p class="mini-note">适配器未记录该步骤的额外字段。</p>'}</div></details>`).join("") || '<p class="muted">没有执行失败步骤；规则未通过的证据请查看下方规则检查。</p>'}` : `<p class="muted">${result.trace ? "本次 Trace 没有步骤记录。" : "执行未产生可读取的 Trace。"}</p>`}
    <h3 class="section-gap">规则检查</h3>${checks.length ? checks.map((check) => `<div class="check"><div class="check-head">${badge(check.passed ? "passed" : check.level === "hard" ? "failed" : "warning")}<strong>${escape(check.name)}</strong><span class="muted">${escape({ hard: "硬门禁", soft: "软质量", candidate: "复核信号" }[check.level] || check.level)}</span></div><p>${escape(check.message || check.layer || "")}</p>${sequenceView(check)}${details("实际值与期望值", { actual: check.actual, expected: check.expected, suspected_modules: check.suspected_modules })}</div>`).join("") : '<p class="muted">没有规则结果。</p>'}
    ${details("最终输出", trace.final_output, true)}${details("输入与期望", { input: object(result.case).payload, expected: object(result.case).expected })}${details("Trace 字段与反馈", { fields: trace.fields, feedback: trace.feedback })}
    ${Object.keys(review).length ? `<div class="model-note"><strong>模型建议 · 非权威</strong><p>${escape(review.summary || review.error || "查看建议详情")}</p>${details("建议详情", review)}</div>` : ""}</div>`;
}

function interval(successes, total) {
  if (!total) return [0, 0];
  const z = 1.959963984540054, rate = successes / total, denominator = 1 + z * z / total;
  const centre = rate + z * z / (2 * total), margin = z * Math.sqrt((rate * (1 - rate) + z * z / (4 * total)) / total);
  return [(centre - margin) / denominator, (centre + margin) / denominator];
}

function scenarioTable(results) {
  const groups = new Map();
  for (const result of results) {
    const name = object(result.case).scenario || "default";
    const stats = groups.get(name) || { total: 0, passed: 0, soft: 0 };
    stats.total++; stats.passed += result.hard_pass === true ? 1 : 0; stats.soft += count(result.soft_warning_count);
    groups.set(name, stats);
  }
  if (!groups.size) return empty("没有场景数据");
  return `<div class="table-wrap"><table><thead><tr><th>场景</th><th>样本数</th><th>硬门禁通过率</th><th>95% 置信区间</th><th>软告警</th></tr></thead><tbody>${[...groups.entries()].sort(([a], [b]) => a.localeCompare(b)).map(([name, stats]) => {
    const [low, high] = interval(stats.passed, stats.total);
    return `<tr><td>${escape(name)}</td><td class="number">${stats.passed} / ${stats.total}</td><td>${rateCell(stats.passed / stats.total, rateTone(stats.passed / stats.total))}</td>
      <td><svg class="scenario-ci" viewBox="0 0 150 20" role="img" aria-label="${percent(low)} 至 ${percent(high)}"><line x1="5" y1="10" x2="145" y2="10" stroke="var(--line)" stroke-width="3"/><line x1="${5 + low * 140}" y1="10" x2="${5 + high * 140}" y2="10" stroke="var(--chart-good)" stroke-width="4"/><circle cx="${5 + stats.passed / stats.total * 140}" cy="10" r="4" fill="var(--teal)"/></svg><span class="muted">${percent(low)} – ${percent(high)}</span></td><td class="number">${stats.soft}</td></tr>`;
  }).join("")}</tbody></table></div>`;
}

function ruleHistoryPanel(data) {
  const points = array(data.points);
  if (!points.length) {
    return `<div class="rule-history-empty"><strong>没有历史数据</strong><p class="muted">旧 run 可能没有 rule_stats，或这个 suite 还没有新 run。</p></div>`;
  }
  const valid = points.map((point, index) => ({ point, index }))
    .filter(({ point }) => number(point.pass_rate) !== null);
  const width = 520, height = 178, padX = 16, padTop = 14, padBottom = 30;
  const chartHeight = height - padTop - padBottom;
  const x = (index) => padX + (points.length <= 1 ? (width - 2 * padX) / 2 : index * (width - 2 * padX) / (points.length - 1));
  const y = (rate) => padTop + (1 - rate) * chartHeight;
  const line = valid.map(({ point, index }, position) => `${position ? "L" : "M"}${x(index).toFixed(1)} ${y(number(point.pass_rate)).toFixed(1)}`).join(" ");
  const dots = valid.map(({ point, index }) => `<circle cx="${x(index)}" cy="${y(number(point.pass_rate))}" r="3.5" class="trend-dot"><title>${escape(date(point.modified_at))}：${percent(point.pass_rate)}</title></circle>`).join("");
  const labelEvery = Math.max(1, Math.ceil(points.length / 7));
  const labels = points.map((point, index) => index % labelEvery === 0 || index === points.length - 1
    ? `<text x="${x(index)}" y="${height - 6}" text-anchor="middle" class="trend-label">${escape(date(point.modified_at).slice(0, 5))}</text>`
    : "").join("");
  return `<div class="rule-history-head"><strong>${escape(data.rule)}</strong><span class="muted">最近 ${points.length} 次 · ${escape(data.suite || "全部 suite")}</span></div>
    <svg class="trend-chart" viewBox="0 0 ${width} ${height}" role="img" aria-label="${escape(data.rule)} 最近通过率">${[0, 0.5, 1].map((rate) => `<line x1="${padX}" y1="${y(rate)}" x2="${width - padX}" y2="${y(rate)}" class="trend-grid"/>`).join("")}<path d="${line}" class="trend-line"/>${dots}${labels}</svg>
    <div class="table-wrap"><table><thead><tr><th>Run</th><th>时间</th><th>通过率</th><th>评测数</th><th>缺失</th></tr></thead><tbody>
      ${points.map((point) => `<tr><td><button class="record-name" data-artifact="${escape(point.id)}">${escape(point.run_id)}</button></td><td class="muted number">${escape(date(point.modified_at))}</td><td class="number">${percent(point.pass_rate)}</td><td class="number">${integer(point.evaluated)}</td><td class="number">${integer(point.missing)}</td></tr>`).join("")}
    </tbody></table></div>`;
}

async function loadRuleHistory(rule) {
  const panel = $("rule-history-panel");
  if (!panel) return;
  const context = current();
  const suite = String(object(context?.payload).suite || "");
  panel.innerHTML = `<div class="rule-history-loading"><div class="skeleton skeleton-title"></div><div class="skeleton skeleton-chart"></div><div class="skeleton skeleton-row"></div></div>`;
  try {
    const data = await request(`/api/rule-history?rule=${encodeURIComponent(rule)}&suite=${encodeURIComponent(suite)}&limit=20`);
    if (current() !== context || !$("rule-history-panel")) return;
    $("rule-history-panel").innerHTML = ruleHistoryPanel(data);
  } catch (error) {
    if (current() === context && $("rule-history-panel")) {
      $("rule-history-panel").innerHTML = `<div class="rule-history-error"><p class="error-box">读取失败：${escape(error.message)}</p><button class="button secondary" data-rule-history="${escape(rule)}">重试</button></div>`;
    }
  }
}

function ruleStatsTable(payload) {
  const rows = AssayUI.ruleStats(payload);
  if (!rows.length) return `<div class="panel-body"><p class="muted">本次运行没有规则统计。</p></div>`;
  return `<div class="table-wrap"><table class="rule-stats-table"><thead><tr><th>规则</th><th>层级</th><th>评测数</th><th>通过</th><th>通过率</th><th>缺失</th><th>历史</th></tr></thead><tbody>
    ${rows.map((row) => `<tr><td><strong>${escape(row.name)}</strong></td><td>${badge(row.level)}</td><td class="number">${integer(row.evaluated)}</td><td class="number">${integer(row.passed)}</td><td>${rateCell(row.passRate, rateTone(row.passRate))}</td><td class="number ${row.missing ? "warning-text" : "muted"}">${integer(row.missing)}</td><td><button class="link-button" data-rule-history="${escape(row.name)}">查看趋势</button></td></tr>`).join("")}</tbody></table></div>`;
}

function metricStatsTable(payload) {
  const rows = AssayUI.metricStats(payload);
  if (!rows.length) return `<div class="panel-body"><p class="muted">本次运行没有指标结果。使用 --preset 或 --metrics 启用指标。</p></div>`;
  const score = (value) => value === null ? "—" : Number(value).toFixed(3);
  return `<div class="table-wrap"><table class="rule-stats-table"><thead><tr><th>指标</th><th>层级</th><th>评测数</th><th>通过</th><th>通过率</th><th>平均分</th><th>跳过</th><th>错误</th><th>历史</th></tr></thead><tbody>
    ${rows.map((row) => `<tr><td><strong>${escape(row.name)}</strong></td><td>${badge(row.level)}</td><td class="number">${integer(row.evaluated)}</td><td class="number">${integer(row.passed)}</td><td>${rateCell(row.passRate, rateTone(row.passRate))}</td><td class="number">${score(row.meanScore)}</td><td class="number ${row.skipped ? "warning-text" : "muted"}">${integer(row.skipped)}</td><td class="number ${row.errors ? "negative" : "muted"}">${integer(row.errors)}</td><td><button class="link-button" data-metric-history="${escape(row.name)}">查看趋势</button></td></tr>`).join("")}</tbody></table></div>`;
}

function metricHistoryPanel(data) {
  const points = array(data.points);
  if (!points.length) {
    return `<div class="rule-history-empty"><strong>没有历史数据</strong><p class="muted">旧 run 可能没有 metric_stats，或这个 suite 还没有启用指标的 run。</p></div>`;
  }
  const valid = points.map((point, index) => ({ point, index }))
    .filter(({ point }) => number(point.pass_rate) !== null);
  const width = 520, height = 178, padX = 16, padTop = 14, padBottom = 30;
  const chartHeight = height - padTop - padBottom;
  const x = (index) => padX + (points.length <= 1 ? (width - 2 * padX) / 2 : index * (width - 2 * padX) / (points.length - 1));
  const y = (rate) => padTop + (1 - rate) * chartHeight;
  const line = valid.map(({ point, index }, position) => `${position ? "L" : "M"}${x(index).toFixed(1)} ${y(number(point.pass_rate)).toFixed(1)}`).join(" ");
  const dots = valid.map(({ point, index }) => `<circle cx="${x(index)}" cy="${y(number(point.pass_rate))}" r="3.5" class="trend-dot"><title>${escape(date(point.modified_at))}：${percent(point.pass_rate)}，均分 ${decimal(point.mean_score)}</title></circle>`).join("");
  const labelEvery = Math.max(1, Math.ceil(points.length / 7));
  const labels = points.map((point, index) => index % labelEvery === 0 || index === points.length - 1
    ? `<text x="${x(index)}" y="${height - 6}" text-anchor="middle" class="trend-label">${escape(date(point.modified_at).slice(0, 5))}</text>`
    : "").join("");
  return `<div class="rule-history-head"><strong>${escape(data.metric)}</strong><span class="muted">最近 ${points.length} 次 · ${escape(data.suite || "全部 suite")}</span></div>
    <svg class="trend-chart" viewBox="0 0 ${width} ${height}" role="img" aria-label="${escape(data.metric)} 最近通过率">${[0, 0.5, 1].map((rate) => `<line x1="${padX}" y1="${y(rate)}" x2="${width - padX}" y2="${y(rate)}" class="trend-grid"/>`).join("")}<path d="${line}" class="trend-line"/>${dots}${labels}</svg>
    <div class="table-wrap"><table><thead><tr><th>Run</th><th>时间</th><th>通过率</th><th>平均分</th><th>评测数</th><th>跳过</th></tr></thead><tbody>
      ${points.map((point) => `<tr><td><button class="record-name" data-artifact="${escape(point.id)}">${escape(point.run_id)}</button></td><td class="muted number">${escape(date(point.modified_at))}</td><td class="number">${percent(point.pass_rate)}</td><td class="number">${decimal(point.mean_score)}</td><td class="number">${integer(point.evaluated)}</td><td class="number">${integer(point.skipped)}</td></tr>`).join("")}
    </tbody></table></div>`;
}

async function loadMetricHistory(metric) {
  const panel = $("metric-history-panel");
  if (!panel) return;
  const context = current();
  const suite = String(object(context?.payload).suite || "");
  panel.innerHTML = `<div class="rule-history-loading"><div class="skeleton skeleton-title"></div><div class="skeleton skeleton-chart"></div><div class="skeleton skeleton-row"></div></div>`;
  try {
    const data = await request(`/api/metric-history?metric=${encodeURIComponent(metric)}&suite=${encodeURIComponent(suite)}&limit=20`);
    if (current() !== context || !$("metric-history-panel")) return;
    $("metric-history-panel").innerHTML = metricHistoryPanel(data);
  } catch (error) {
    if (current() === context && $("metric-history-panel")) {
      $("metric-history-panel").innerHTML = `<div class="rule-history-error"><p class="error-box">读取失败：${escape(error.message)}</p><button class="button secondary" data-metric-history="${escape(metric)}">重试</button></div>`;
    }
  }
}

function runVerdict(view) {
  const status = view.verdict.status;
  const sourceStatus = String(view.payload.status || "").toLowerCase();
  const budgetExhausted = sourceStatus === "budget_exhausted";
  const multi = object(view.payload.multi_agent);
  const points = [...view.verdict.points];
  if (count(multi.denied_tools)) points.push(`${integer(multi.denied_tools)} 次工具被全部拒绝`);
  if (count(multi.handoffs)) points.push(`${integer(multi.handoffs)} 次 subagent 交接`);
  if (count(multi.max_repeated_step) > 1) points.push(`最长连续重复步骤：${integer(multi.max_repeated_step)}`);
  return `<section class="panel run-verdict ${status}">
    <div class="run-verdict-head">${badge(status)}<h2>${escape(budgetExhausted ? "运行预算用尽" : view.verdict.title)}</h2></div>
    <p>${escape(budgetExhausted ? "运行预算用尽，部分用例被跳过；提高预算后重新运行。" : view.verdict.summary)}</p>
    ${points.length ? `<ul class="run-verdict-points">${points.map((point) => `<li>${escape(point)}</li>`).join("")}</ul>` : ""}
  </section>`;
}

function runSummary(view) {
  const statusSegments = [
    { label: "通过", value: view.passedCases.length, color: "var(--chart-good)" },
    { label: "软告警", value: view.warnedCases.length, color: "var(--chart-warning)" },
    { label: "硬失败", value: view.failedCases.length, color: "var(--chart-bad)" }
  ].filter((segment) => segment.value > 0);
  const ruleItems = view.rules.slice(0, 8).map((row) => ({
    label: row.name,
    value: row.passRate,
    color: AssayCharts.rateColor(row.passRate)
  }));
  const scenarioItems = view.scenarios.slice(0, 8).map((row) => ({
    label: row.name,
    value: row.rate,
    color: AssayCharts.rateColor(row.rate)
  }));
  const reasonItems = view.failureReasons.slice(0, 8).map((row) => ({
    label: `${row.name}（${row.level === "hard" ? "硬门禁" : row.level === "soft" ? "软质量" : row.level}）`,
    value: row.count,
    color: row.level === "hard" ? "var(--chart-bad)" : "var(--chart-warning)"
  }));
  return `<div class="chart-grid">
    <section class="panel"><div class="panel-head"><h2>用例状态</h2><span class="muted">${integer(view.caseCount)} 条用例</span></div><div class="panel-body">${AssayCharts.donut({ segments: statusSegments, centerValue: percent(view.passRate), centerLabel: "硬门禁通过", label: "用例状态分布", empty: "没有用例结果。" })}</div></section>
    <section class="panel"><div class="panel-head"><h2>规则通过率</h2><span class="muted">低通过率优先</span></div><div class="panel-body">${AssayCharts.barChart({ items: ruleItems, max: 1, format: "percent", label: "规则通过率", empty: "本次运行没有规则统计。" })}</div></section>
    <section class="panel"><div class="panel-head"><h2>场景通过率</h2><span class="muted">硬门禁 · 按用例加权</span></div><div class="panel-body">${AssayCharts.barChart({ items: scenarioItems, max: 1, format: "percent", label: "场景通过率", empty: "没有场景数据。" })}</div></section>
    <section class="panel"><div class="panel-head"><h2>失败原因</h2><span class="muted">按失败规则计数</span></div><div class="panel-body">${AssayCharts.barChart({ items: reasonItems, format: "number", label: "失败原因分布", empty: "没有失败用例。" })}</div></section>
  </div>${topFailuresPanel(view)}`;
}

function topFailuresPanel(view) {
  if (!view.topFailures.length) return "";
  return `<section class="panel section-gap"><div class="panel-head"><h2>需要优先处理的用例</h2><span class="count-chip">${view.failedCases.length} 条硬失败</span></div><div class="table-wrap"><table><thead><tr><th>用例 / 场景</th><th>失败规则</th><th>步骤</th><th>操作</th></tr></thead><tbody>${view.topFailures.map((item) => `<tr><td><strong>${escape(item.id)}</strong><div class="record-path">${escape(item.scenario)}</div></td><td>${item.reasons.length ? item.reasons.map((reason) => `<span class="badge hard">${escape(reason)}</span>`).join(" ") : '<span class="muted">执行失败</span>'}</td><td class="number">${integer(item.steps)}</td><td><button class="link-button" data-case-jump="${item.index}">查看 Trace →</button></td></tr>`).join("")}</tbody></table></div></section>`;
}

function multiAgentPanel(payload) {
  const multi = object(payload.multi_agent);
  if (!Object.keys(multi).length) {
    return `<section class="panel"><div class="panel-body"><p class="muted">本次运行没有多智能体指标。适配器没有上报模型/工具/subagent/权限拒绝事件。</p></div></section>`;
  }
  const agents = array(multi.agents);
  const covered = count(multi.cases);
  const metrics = [
    ["总步骤", multi.steps, "Trace 事件数"],
    ["模型调用", multi.model_calls, "model/call_start"],
    ["工具调用", multi.tool_calls, "tool/call_start"],
    ["Agent 交接", multi.handoffs, "subagent_exposed"],
    ["被拒工具", multi.denied_tools, "all_tools_denied"],
    ["最长重复", multi.max_repeated_step, "连续相同 module/action"]
  ];
  return `<section class="panel">
    <div class="panel-head"><h2>多智能体行为</h2><span class="muted">${covered ? `覆盖 ${integer(multi.cases)} 条用例 · ` : ""}来自 Trace 的结构性信号</span></div>
    <div class="panel-body">
      <div class="multi-metrics">${metrics.map(([title, value, note]) => `<div class="multi-metric"><span>${escape(title)}</span><strong>${integer(value)}</strong><small>${escape(note)}</small></div>`).join("")}</div>
      ${agents.length ? `<div class="agent-chips"><span class="muted">参与 Agent</span>${agents.map((agent) => `<span class="agent-chip">${escape(agent)}</span>`).join("")}</div>` : ""}
      <p class="mini-note">这些计数只描述结构，不直接判断质量；工具漏调、乱序、重复调用和权限拒绝会进入规则与首错证据。</p>
    </div>
  </section>`;
}

function renderRun(context) {
  const payload = context.payload;
  const view = AssayModel.runView(payload);
  const results = array(payload.results);
  const multi = object(payload.multi_agent);
  if (!Object.keys(multi).length && state.tab === "multi") state.tab = "overview";
  const tabs = [["overview", "概览"], ["cases", "用例与 Trace"], ["scenarios", "场景分布"], ["rules", "规则统计"]];
  if (view.metrics.length) tabs.push(["metrics", "指标"]);
  if (Object.keys(multi).length) tabs.push(["multi", "多智能体"]);
  tabs.push(["raw", "原始数据"]);
  if (!tabs.some(([tab]) => tab === state.tab)) state.tab = "overview";
  const header = `${detailHeader(context)}${runVerdict(view)}<div class="stats">${stat("用例数量", integer(view.caseCount), payload.suite || "当前数据集")}${stat("硬门禁通过率", percent(view.passRate), `${integer(view.caseCount - view.hardFailures)} 条通过`, "positive")}${stat("硬失败", integer(view.hardFailures), "规则或执行失败", view.hardFailures ? "negative" : "")}${stat("复核信号", integer(view.softWarnings), "软告警与复核候选", view.softWarnings ? "warning-text" : "")}</div>
    <div class="tabs" role="tablist" aria-label="运行详情">${tabs.map(([tab, title]) => `<button id="tab-${tab}" role="tab" aria-controls="run-panel" aria-selected="${state.tab === tab}" tabindex="${state.tab === tab ? 0 : -1}" class="tab ${state.tab === tab ? "active" : ""}" data-tab="${tab}">${title}</button>`).join("")}</div>`;
  const panel = `id="run-panel" role="tabpanel" tabindex="0" aria-labelledby="tab-${state.tab}"`;
  if (state.tab === "overview") return `${header}<div ${panel}>${runSummary(view)}</div>`;
  if (state.tab === "raw") return `${header}<div ${panel}><pre class="raw-data">${json(payload)}</pre></div>`;
  if (state.tab === "multi") return `${header}<div ${panel}>${multiAgentPanel(payload)}</div>`;
  if (state.tab === "scenarios") return `${header}<section class="panel" ${panel}><div class="panel-head"><h2>场景通过率</h2><span class="muted">Wilson 95% 区间 · 小样本区间更宽</span></div>${scenarioTable(results)}</section>`;
  if (state.tab === "rules") return `${header}<section class="panel rule-stats-panel" ${panel}><div class="panel-head"><h2>规则通过率</h2><span class="muted">按规则名聚合 · 低通过率优先</span></div><div class="rule-stats-layout"><div class="rule-stats-main">${ruleStatsTable(payload)}</div><div id="rule-history-panel" class="rule-history-panel" aria-live="polite"><div class="rule-history-empty"><strong>规则历史</strong><p class="muted">选择左侧「查看趋势」，查看同一 suite 最近 20 次运行。</p></div></div></div></section>`;
  if (state.tab === "metrics") return `${header}<section class="panel rule-stats-panel" ${panel}><div class="panel-head"><h2>指标得分</h2><span class="muted">按指标名聚合 · 低通过率优先</span></div><div class="rule-stats-layout"><div class="rule-stats-main">${metricStatsTable(payload)}</div><div id="metric-history-panel" class="rule-history-panel" aria-live="polite"><div class="rule-history-empty"><strong>指标历史</strong><p class="muted">选择左侧「查看趋势」，查看同一 suite 最近 20 次运行。</p></div></div></div></section>`;
  return `${header}<div ${panel}><div class="case-view-tools"><p class="muted">用例列表支持 ↑ ↓、Home / End 和 PageUp / PageDown。</p><button class="button secondary" data-toggle-trace aria-expanded="${!traceCollapsed}" aria-controls="trace-detail">${traceCollapsed ? "展开 Trace" : "折叠 Trace"}</button></div><div class="case-workspace"><div class="case-layout ${traceCollapsed ? "trace-collapsed" : ""}"><section class="panel" id="case-list"><div class="panel-head"><h2>用例明细</h2><span class="muted">选择一条查看证据</span></div><div class="case-tools">
    <input type="search" id="case-search" placeholder="搜索用例或场景" aria-label="搜索用例或场景" value="${escape(state.caseQuery)}"><select id="case-filter" aria-label="筛选用例状态">${[["all", "全部状态"], ["failed", "仅硬失败"], ["warning", "仅软告警"], ["passed", "全部通过"]].map(([value, title]) => `<option value="${value}" ${state.caseFilter === value ? "selected" : ""}>${title}</option>`).join("")}</select></div>
    <div class="table-wrap"><table><thead><tr><th>用例 / 场景</th><th>结果</th><th>步骤</th><th>告警</th></tr></thead><tbody id="case-rows"></tbody></table></div><div class="case-count" id="case-count"></div></section><div id="case-resizer" class="split-handle" role="separator" tabindex="0" aria-orientation="vertical" aria-controls="case-list trace-detail" aria-label="调整用例与 Trace 宽度，左右键调节，双击或 Enter 平分" aria-valuemin="0" aria-valuemax="100" aria-valuenow="50"></div><section class="panel" id="trace-detail" ${traceCollapsed ? "hidden" : ""}></section></div></div></div>`;
}

function coverage(metrics, name) {
  const entry = object(object(metrics.objective_coverage)[name]);
  return number(entry.sample_count) === null ? "未记录" : `${entry.sample_count} / ${entry.case_count}`;
}

function compareValue(value, format, estimated) {
  if (number(value) === null) return "—";
  return `${estimated ? "~" : ""}${format(value)}`;
}

function compareRow(label, baseline, candidate, deltaValue, format, deltaFormat = (value) => delta(value)) {
  return `<tr><td>${escape(label)}</td><td class="number">${baseline}</td><td class="number">${candidate}</td><td class="number">${number(deltaValue) === null ? "—" : deltaFormat(deltaValue)}</td></tr>`;
}

function compareVerdict(view) {
  const status = view.status;
  const statusClass = status === "block" ? "failed" : status === "warning" ? "warning" : "passed";
  const title = status === "block" ? "候选被门禁拦下" : status === "warning" ? "候选有风险，需要复核" : status === "pass" ? "候选通过门禁" : "门禁结论未知";
  const summary = status === "block"
    ? `${integer(view.kpis.regressed)} 条退化用例，其中关键 ${integer(view.kpis.criticalRegressions)} 条；候选通过率 ${percent(view.kpis.candidatePassRate)}。`
    : status === "warning"
      ? `候选通过率 ${percent(view.kpis.candidatePassRate)}，有 ${integer(view.kpis.regressed)} 条退化用例需要复核。`
      : `候选通过率 ${percent(view.kpis.candidatePassRate)}，没有发现阻断性退化。`;
  const violations = array(view.gate.violations);
  return `<section class="panel run-verdict ${statusClass}">
    <div class="run-verdict-head">${badge(status)}<h2>${escape(title)}</h2></div>
    <p>${escape(summary)}</p>
    ${violations.length ? `<ul class="run-verdict-points">${violations.slice(0, 5).map((raw) => {
      const row = object(raw);
      return `<li>${escape(row.rule || "门禁")}：${escape(row.message || "未满足阈值")}</li>`;
    }).join("")}</ul>` : ""}
  </section>`;
}

function renderCompare(context) {
  const payload = context.payload;
  const view = AssayModel.compareView(payload);
  const gate = object(payload.gate);
  const baseline = object(payload.baseline);
  const candidate = object(payload.candidate);
  const deltas = object(payload.deltas);
  const transitions = object(payload.transitions);
  const scenarios = object(payload.scenarios);
  const rules = object(payload.rules);
  const baselineEstimate = object(payload.baseline_estimated_efficiency);
  const candidateEstimate = object(payload.estimated_efficiency);
  const baselineEfficiency = object(baseline.efficiency);
  const candidateEfficiency = object(candidate.efficiency);
  const status = String(gate.status || "unknown").toLowerCase();
  const violations = array(gate.violations);
  const regressions = array(payload.regressions);
  const hasCaseTransitions = AssayUI.caseTransitions(payload).some(({ data }) => Object.keys(data).length);
  const usd = (value) => `$${Number(value).toFixed(6)}`;
  const ms = (value) => decimal(value, " ms");
  const estimatedValue = (row, key, format) => compareValue(row[key], format, true);
  const efficiencyText = (efficiency, estimate, key, format) => number(efficiency[key]) !== null
    ? compareValue(efficiency[key], format, false)
    : compareValue(estimate[key], format, true);

  const metricRows = [
    compareRow("硬门禁通过率", percent(baseline.hard_pass_rate), percent(candidate.hard_pass_rate), deltas.hard_pass_rate, percent, (value) => delta(value, true)),
    compareRow("软告警数", integer(baseline.soft_warning_count), integer(candidate.soft_warning_count), deltas.soft_warning_count, integer),
    compareRow("平均延迟", compareValue(baseline.mean_latency_ms, ms, false), compareValue(candidate.mean_latency_ms, ms, false), deltas.mean_latency_ms, ms, (value) => delta(value) + " ms"),
    compareRow("P95 延迟", compareValue(baseline.p95_latency_ms, ms, false), compareValue(candidate.p95_latency_ms, ms, false), deltas.p95_latency_ms, ms, (value) => delta(value) + " ms"),
    compareRow("平均步骤", compareValue(baseline.mean_steps, (value) => decimal(value), false), compareValue(candidate.mean_steps, (value) => decimal(value), false), deltas.mean_steps, (value) => decimal(value)),
    compareRow("平均 Token", efficiencyText(baselineEfficiency, baselineEstimate, "mean_total_tokens", (value) => decimal(value)), efficiencyText(candidateEfficiency, candidateEstimate, "mean_total_tokens", (value) => decimal(value)), deltas.mean_total_tokens, (value) => decimal(value)),
    compareRow("平均成本", efficiencyText(baselineEfficiency, baselineEstimate, "mean_cost_usd", usd), efficiencyText(candidateEfficiency, candidateEstimate, "mean_cost_usd", usd), deltas.mean_cost_usd, usd, (value) => delta(value) + " USD")
  ];

  const scenarioRows = Object.entries(scenarios).map(([name, row]) => {
    const item = object(row);
    return `<tr><td><strong>${escape(name)}</strong></td><td class="number">${integer(item.case_count)}</td><td class="number">${percent(item.baseline_hard_pass_rate)}</td><td class="number">${percent(item.candidate_hard_pass_rate)}</td><td class="number ${number(item.hard_pass_rate_delta) < 0 ? "negative" : "positive"}">${delta(item.hard_pass_rate_delta, true)}</td><td class="number">${integer(item.regressions)}</td><td class="number">${integer(item.critical_regressions)}</td></tr>`;
  }).join("");
  const scenarioGroups = view.scenarios.map((row) => ({
    label: row.name,
    values: [
      { label: "基线", value: row.baseline, color: "var(--silver)" },
      { label: "候选", value: row.candidate, color: "var(--teal)" }
    ]
  }));

  const regressionRows = regressions.map((raw) => {
    const row = object(raw);
    const divergence = object(row.first_divergence);
    const first = divergence.category
      ? `${escape(labels[divergence.category] || divergence.category)}${divergence.candidate_step == null ? "" : ` · 第 ${escape(divergence.candidate_step)} 步`}`
      : "—";
    const checks = array(row.failed_checks).map((check) => `${object(check).layer}/${object(check).name}`).join("、") || "—";
    return `<tr><td><strong>${escape(row.case_id)}</strong><div class="record-path">${escape(row.scenario || "default")}</div></td><td>${badge(row.critical ? "critical" : "normal")}</td><td>${first}<div class="record-path">${escape(divergence.reason || "")}</div></td><td class="muted">${escape(checks)}</td></tr>`;
  }).join("");

  const ruleRows = Object.entries(rules).map(([name, raw]) => {
    const row = object(raw);
    const left = object(row.baseline);
    const right = object(row.candidate);
    return `<tr><td><strong>${escape(name)}</strong></td><td class="number">${percent(left.pass_rate)}</td><td class="number">${percent(right.pass_rate)}</td><td class="number ${number(row.pass_rate_delta) < 0 ? "negative" : "positive"}">${delta(row.pass_rate_delta, true)}</td></tr>`;
  }).join("");

  const findingRows = violations.length
    ? `<ul class="evidence">${violations.map((raw) => {
        const row = object(raw);
        return `<li>${badge(row.severity)} <strong>${escape(row.rule)}</strong> · 实际 ${escape(row.actual ?? "—")} / 阈值 ${escape(row.threshold ?? "—")}<div class="record-path">${escape(row.message || "")}${row.estimated ? "（估算）" : ""}</div></li>`;
      }).join("")}</ul>`
    : '<p class="muted">所有已配置阈值均满足。</p>';

  const estimateNote = (number(candidateEfficiency.mean_total_tokens) === null || number(candidateEfficiency.mean_cost_usd) === null)
    ? `<section class="panel section-gap"><div class="panel-head"><h2>估算指标</h2><span class="muted">Trace 未上报 Token / 成本</span></div><div class="panel-body"><p class="muted">带 <strong>~</strong> 的值由文本长度和价格表估算，仅用于演示，不是账单数据；默认不参与门禁。</p><p>平均 Token：${estimatedValue(candidateEstimate, "mean_total_tokens", (value) => decimal(value))} · 平均成本：${estimatedValue(candidateEstimate, "mean_cost_usd", usd)} · 价格模型：${escape(candidateEstimate.price_model || "default")}</p></div></section>`
    : "";

  return `${detailHeader(context)}${compareVerdict(view)}
    <div class="stats">
      ${stat("候选通过率", percent(candidate.hard_pass_rate), `基线 ${percent(baseline.hard_pass_rate)}`, number(deltas.hard_pass_rate) < 0 ? "negative" : "positive")}
      ${stat("退化用例", integer(transitions.regressed_count), "基线通过、候选用例失败", count(transitions.regressed_count) ? "negative" : "")}
      ${stat("关键退化", integer(array(transitions.regressed).filter((row) => object(row).critical).length), "关键任务", array(transitions.regressed).some((row) => object(row).critical) ? "negative" : "")}
      ${stat("用例数", integer(candidate.case_count), `数据集 ${payload.dataset || "—"}`)}
    </div>
    <div class="chart-grid">
      <section class="panel"><div class="panel-head"><h2>用例状态迁移</h2><span class="muted">基线 → 候选</span></div><div class="panel-body">${AssayCharts.stackedBar({ segments: view.transitionSegments, format: "number", label: "用例状态迁移", empty: "没有用例级迁移数据。" })}</div></section>
      <section class="panel"><div class="panel-head"><h2>场景通过率对比</h2><span class="muted">基线 vs 候选</span></div><div class="panel-body">${AssayCharts.groupedBar({ groups: scenarioGroups, max: 1, format: "percent", label: "场景通过率对比", legend: [{ label: "基线", color: "var(--silver)" }, { label: "候选", color: "var(--teal)" }], empty: "没有场景切片数据。" })}</div></section>
    </div>
    <section class="panel section-gap"><div class="panel-head"><h2>门禁结论</h2>${badge(status)}</div><div class="panel-body">${findingRows}</div></section>
    <section class="panel section-gap"><div class="panel-head"><h2>指标对比</h2><span class="muted">${escape(baseline.run_id || "baseline")} → ${escape(candidate.run_id || "candidate")}</span></div><div class="table-wrap"><table><thead><tr><th>指标</th><th>基线</th><th>候选</th><th>变化</th></tr></thead><tbody>${metricRows.join("")}</tbody></table></div></section>
    ${scenarioRows ? `<details class="warnings section-gap"><summary>场景明细表（含退化数）</summary><div class="table-wrap"><table><thead><tr><th>场景</th><th>用例</th><th>基线通过</th><th>候选通过</th><th>变化</th><th>退化</th><th>关键</th></tr></thead><tbody>${scenarioRows}</tbody></table></div></details>` : ""}
    ${!hasCaseTransitions ? `<section class="panel section-gap"><div class="panel-head"><h2>退化用例</h2><span class="muted">只列基线通过、候选失败</span></div>${regressionRows ? `<div class="table-wrap"><table><thead><tr><th>用例</th><th>级别</th><th>首错步骤</th><th>失败规则</th></tr></thead><tbody>${regressionRows}</tbody></table></div>` : '<div class="panel-body"><p class="muted">没有用例从通过变为失败。</p></div>'}</section>` : ""}
    ${ruleRows ? `<section class="panel section-gap"><div class="panel-head"><h2>规则通过率</h2><span class="muted">同一规则在两次运行中的对比</span></div><div class="table-wrap"><table><thead><tr><th>规则</th><th>基线</th><th>候选</th><th>变化</th></tr></thead><tbody>${ruleRows}</tbody></table></div></section>` : ""}
    ${estimateNote}
    <details class="warnings section-gap"><summary>原始 JSON</summary><pre class="raw-data">${json(payload)}</pre></details>`;
}

function evolutionVerdict(decision, payload) {
  const statusClass = decision === "accept" ? "passed" : decision === "rollback" ? "failed" : "warning";
  const title = labels[decision] || "演化结论未知";
  const reasons = array(payload.reasons).map(AssayUI.reasonText).join("；") || "没有记录判定依据。";
  return `<section class="panel run-verdict ${statusClass}"><div class="run-verdict-head">${badge(decision)}<h2>${escape(title)}</h2></div><p>${escape(reasons)}</p></section>`;
}

function renderEvolution(context) {
  const payload = context.payload, candidate = object(payload.candidate), comparisons = object(payload.comparisons);
  const improvement = object(comparisons.improvement);
  const roles = ["improvement", "regression", "holdout"];
  const objectives = array(object(payload.policy).objectives);
  const qualityGates = array(object(payload.policy).quality_gates);
  const regressions = AssayUI.regressions(payload);
  const criticalRegressions = regressions.filter((item) => item.critical).length;
  const decision = String(payload.decision || "unknown").toLowerCase();
  const roleGroups = roles.map((role) => {
    const row = object(comparisons[role]);
    return {
      label: labels[role] || role,
      values: [
        { label: "基线", value: number(object(row.baseline).hard_pass_rate), color: "var(--silver)" },
        { label: "候选", value: number(object(row.candidate).hard_pass_rate), color: "var(--teal)" }
      ]
    };
  });
  const regressionItems = roles.map((role) => {
    const transitions = object(object(comparisons[role]).case_transitions);
    return {
      label: labels[role] || role,
      value: number(transitions.regressed_count) || 0,
      color: count(transitions.regressed_count) ? "var(--chart-bad)" : "var(--chart-good)"
    };
  });
  const ruleRows = roles.flatMap((role) => Object.entries(object(object(comparisons[role]).rule_deltas))
    .map(([name, row]) => ({ role, name, row: object(row) })));
  const latencySamples = (metrics) => {
    const stats = object(object(metrics.metric_coverage).latency_ms);
    return number(stats.sample_count) === null ? "样本未知" : `${stats.sample_count}/${stats.case_count}`;
  };
  const ruleRow = ({ role, name, row }) => {
    const baseline = object(row.baseline), proposed = object(row.candidate);
    const stats = Object.keys(proposed).length ? proposed : baseline;
    const level = { hard: "硬门禁", soft: "软质量", candidate: "复核信号" }[stats.level] || stats.level || "未知";
    const sample = (value) => {
      if (!Object.keys(value).length) return "—";
      const evaluated = number(value.evaluated), missing = number(value.missing);
      return evaluated === null ? "—" : `${evaluated} / ${evaluated + count(missing)}`;
    };
    const deltaValue = number(row.pass_rate_delta);
    const deltaClass = deltaValue === null ? "" : deltaValue < 0 ? "negative" : deltaValue > 0 ? "positive" : "";
    return `<tr><td>${labels[role]}</td><td>${escape(name)}</td><td>${escape(level)}</td><td class="number">${percent(baseline.pass_rate)}</td><td class="number">${percent(proposed.pass_rate)}</td><td class="number ${deltaClass}">${deltaValue === null ? "缺失" : `${deltaValue > 0 ? "+" : ""}${percent(deltaValue)}`}</td><td class="muted number">${sample(baseline)}</td><td class="muted number">${sample(proposed)}</td></tr>`;
  };
  const ruleTable = (rows) => `<div class="table-wrap"><table><thead><tr><th>数据集</th><th>规则</th><th>级别</th><th>基线</th><th>候选</th><th>变化</th><th>基线样本</th><th>候选样本</th></tr></thead><tbody>${rows.map(ruleRow).join("")}</tbody></table></div>`;
  const changedRuleRows = ruleRows.filter(({ row }) => {
    const delta = number(row.pass_rate_delta);
    return delta === null || delta !== 0;
  });
  return `${detailHeader(context)}${evolutionVerdict(decision, payload)}<div class="stats">${stat("候选版本", candidate.candidate_version || "—", `${candidate.target_type || "目标"} · ${candidate.target_id || "未标注"}`)}${stat("改善集通过率变化", delta(improvement.hard_pass_rate_delta, true), "候选减去基线", count(improvement.hard_pass_rate_delta) >= 0 ? "positive" : "negative")}${stat("改善集告警变化", delta(improvement.soft_warning_delta), "负值表示告警减少", count(improvement.soft_warning_delta) <= 0 ? "positive" : "warning-text")}${stat("回归用例", integer(regressions.length), criticalRegressions ? `其中关键 ${criticalRegressions} 条` : "基线通过、候选失败", regressions.length ? "negative" : "")}</div>
    <div class="chart-grid">
      <section class="panel"><div class="panel-head"><h2>三组数据通过率</h2><span class="muted">基线 vs 候选</span></div><div class="panel-body">${AssayCharts.groupedBar({ groups: roleGroups, max: 1, format: "percent", label: "三组数据通过率", legend: [{ label: "基线", color: "var(--silver)" }, { label: "候选", color: "var(--teal)" }], empty: "没有可对比的数据集。" })}</div></section>
      <section class="panel"><div class="panel-head"><h2>回归用例数</h2><span class="muted">按数据集</span></div><div class="panel-body">${AssayCharts.barChart({ items: regressionItems, format: "number", label: "各数据集回归用例数", empty: "没有回归数据。" })}</div></section>
    </div>
    <div class="comparison-grid"><section class="panel"><div class="panel-head"><h2>数据集对比</h2><span class="muted">基线 ${escape(candidate.baseline_version || "—")} → 候选 ${escape(candidate.candidate_version || "—")}</span></div>
      <div class="table-wrap"><table><thead><tr><th>数据集</th><th>基线通过率</th><th>候选通过率</th><th>变化</th><th>平均延迟变化</th><th>P95 延迟变化</th></tr></thead><tbody>${roles.map((role) => {
        const row = object(comparisons[role]);
        return `<tr><td><strong>${labels[role]}</strong><div><button class="link-button" data-run-side="baseline" data-role="${role}">基线明细</button> <span class="muted">/</span> <button class="link-button" data-run-side="candidate" data-role="${role}">候选明细</button></div></td><td class="number">${percent(object(row.baseline).hard_pass_rate)}</td><td class="number">${percent(object(row.candidate).hard_pass_rate)}</td><td class="number ${count(row.hard_pass_rate_delta) < 0 ? "negative" : "positive"}">${delta(row.hard_pass_rate_delta, true)}</td><td class="muted number">${number(row.mean_latency_ms_delta) === null ? "缺失" : delta(row.mean_latency_ms_delta) + " ms"}</td><td class="muted number">${number(row.p95_latency_ms_delta) === null ? "缺失" : delta(row.p95_latency_ms_delta) + " ms"}<div class="record-path">${latencySamples(object(row.baseline))} → ${latencySamples(object(row.candidate))}</div></td></tr>`;
      }).join("")}</tbody></table></div></section><section class="panel"><div class="panel-head"><h2>判定依据</h2><span class="muted">确定性策略</span></div><div class="panel-body"><ul class="evidence">${array(payload.reasons).map((reason) => `<li>${escape(AssayUI.reasonText(reason))}</li>`).join("") || '<li>没有记录判定依据。</li>'}</ul></div></section></div>
    ${caseTransitionPanels(payload)}
    ${objectives.length ? `<section class="panel"><div class="panel-head"><h2>目标指标与样本覆盖</h2><span class="muted">缺失指标保留为缺失</span></div><div class="table-wrap"><table><thead><tr><th>数据集 / 目标</th><th>基线</th><th>候选</th><th>基线样本</th><th>候选样本</th></tr></thead><tbody>${roles.flatMap((role) => objectives.map((objective) => {
      const row = object(comparisons[role]), baseline = object(row.baseline), proposed = object(row.candidate);
      return `<tr><td>${labels[role]} · ${escape(objective.name)}<div class="record-path">${escape(objective.metric)} · ${escape(objective.aggregation)}${objective.required ? " · 必需" : ""}${objective.maximum != null ? ` · 上限 ${decimal(objective.maximum)}` : ""}</div></td><td class="number">${decimal(object(baseline.objectives)[objective.name])}</td><td class="number">${decimal(object(proposed.objectives)[objective.name])}</td><td class="muted number">${coverage(baseline, objective.name)}</td><td class="muted number">${coverage(proposed, objective.name)}</td></tr>`;
    })).join("")}</tbody></table></div></section>` : ""}
    ${qualityGates.length ? `<section class="panel section-gap"><div class="panel-head"><h2>绝对质量门禁</h2><span class="muted">不依赖基线，只约束候选自身</span></div><div class="table-wrap"><table><thead><tr><th>数据集</th><th>最低硬通过率</th><th>最大回归数</th><th>最大关键回归</th><th>最小样本</th></tr></thead><tbody>${qualityGates.flatMap((gate) => array(gate.roles).map((role) => `<tr><td>${labels[role] || escape(role)}</td><td class="number">${gate.minimum_hard_pass_rate == null ? "—" : percent(gate.minimum_hard_pass_rate)}</td><td class="number">${integer(gate.maximum_task_regressions)}</td><td class="number">${integer(gate.maximum_critical_task_regressions)}</td><td class="number">${integer(gate.minimum_samples)}</td></tr>`)).join("")}</tbody></table></div></section>` : ""}
    ${ruleRows.length ? `<section class="panel section-gap"><div class="panel-head"><h2>规则通过率</h2><span class="muted">只显示相对基线有变化的规则</span></div>
      ${changedRuleRows.length ? ruleTable(changedRuleRows) : '<div class="panel-body"><p class="muted">所有规则的通过率与基线一致。</p></div>'}
      ${ruleRows.length > changedRuleRows.length ? `<div class="panel-body"><details><summary>查看全部 ${ruleRows.length} 条规则（含未变化）</summary>${ruleTable(ruleRows)}</details></div>` : ""}
    </section>` : ""}
    <section class="panel section-gap"><div class="panel-head"><h2>候选说明与策略</h2></div><div class="panel-body"><p class="muted">${escape(candidate.summary || "未提供候选说明")}</p>${details("候选清单", candidate)}${details("评测策略", payload.policy)}</div></section>`;
}

function caseTransitionPanels(payload) {
  const transitions = AssayUI.caseTransitions(payload);
  if (!transitions.some(({ data }) => Object.keys(data).length)) {
    return '<section class="panel section-gap"><div class="panel-head"><h2>用例状态迁移</h2></div><div class="panel-body"><p class="muted">这份报告生成于用例级诊断之前；重新运行演化即可看到回归用例与首错。</p></div></section>';
  }
  const regressions = AssayUI.regressions(payload);

  const summary = `<section class="panel section-gap"><div class="panel-head"><h2>用例状态迁移</h2><span class="muted">基线通过、候选失败才算回归</span></div>
    <div class="table-wrap"><table><thead><tr><th>数据集</th><th>用例</th><th>回归</th><th>恢复</th><th>持续失败</th><th>稳定通过</th></tr></thead><tbody>${transitions.map(({ role, data }) => `<tr><td><strong>${labels[role]}</strong></td><td class="number">${integer(data.case_count)}</td><td class="number">${count(data.regressed_count) ? '<strong class="negative">' + integer(data.regressed_count) + '</strong>' : integer(data.regressed_count)}</td><td class="number">${integer(data.recovered_count)}</td><td class="number">${integer(data.persistent_failure_count)}</td><td class="number">${integer(data.stable_pass_count)}</td></tr>`).join("")}</tbody></table></div></section>`;

  const rows = regressions.map((item) => {
    const first = object(item.first_divergence);
    const checks = array(item.failed_checks).map((check) => escape(check.name || "")).filter(Boolean).join("、") || "—";
    const evidence = `<details><summary>查看证据</summary><pre>${json({
      category: first.category, reason: first.reason, changed_paths: first.changed_paths,
      baseline: first.baseline, candidate: first.candidate,
      baseline_values: first.baseline_values, candidate_values: first.candidate_values
    })}</pre></details>`;
    return `<tr><td>${labels[item.role] || escape(item.role)}</td><td><strong>${escape(item.case_id)}</strong><div class="record-path">${escape(item.scenario || "default")}</div></td><td>${item.critical ? '<span class="badge warning">关键</span>' : "—"}</td><td class="number">${first.step == null ? "—" : integer(first.step)}</td><td>${badge(first.category)}</td><td>${checks}</td><td>${escape(AssayUI.divergenceText(first))}${evidence}</td></tr>`;
  }).join("");
  const regressionPanel = `<section class="panel section-gap"><div class="panel-head"><h2>回归用例与首错</h2><span class="count-chip">${regressions.length} 条</span></div>
    ${regressions.length ? `<div class="table-wrap"><table><thead><tr><th>数据集</th><th>用例 / 场景</th><th>关键</th><th>首错步骤</th><th>类型</th><th>失败规则</th><th>首处差异</th></tr></thead><tbody>${rows}</tbody></table></div>` : '<div class="panel-body"><p class="muted">没有用例从通过变为失败。</p></div>'}</section>`;

  const clusterRows = AssayUI.failureClusters(regressions);
  const clusterItems = clusterRows.slice(0, 8).map((cluster) => ({
    label: `${labels[cluster.category] || cluster.category} · ${[cluster.module, cluster.action].filter(Boolean).join("/") || "—"}`,
    value: cluster.count,
    color: "var(--chart-bad)"
  }));
  const stepCounts = new Map();
  for (const item of regressions) {
    const first = object(item.first_divergence);
    const step = number(first.step ?? first.candidate_step);
    if (step !== null) stepCounts.set(step, (stepCounts.get(step) || 0) + 1);
  }
  const stepItems = [...stepCounts.entries()]
    .sort((left, right) => left[0] - right[0])
    .map(([step, count]) => ({ label: `第 ${step} 步`, value: count }));
  const clusterTable = `<div class="table-wrap"><table><thead><tr><th>类型</th><th>模块 / 动作</th><th>回归数</th><th>用例</th></tr></thead><tbody>${clusterRows.map((cluster) => `<tr><td>${badge(cluster.category)}</td><td>${escape([cluster.module, cluster.action].filter(Boolean).join("/") || "—")}</td><td class="number">${cluster.count}</td><td class="muted">${escape(cluster.cases.join("、"))}${cluster.count > cluster.cases.length ? " …" : ""}</td></tr>`).join("")}</tbody></table></div>`;
  const clusterPanel = regressions.length ? `<section class="panel"><div class="panel-head"><h2>失败聚类</h2><span class="muted">柱长为回归数 · 展开看用例</span></div>
    <div class="panel-body">${AssayCharts.barChart({ items: clusterItems, format: "number", label: "失败聚类回归数", empty: "没有可归类的回归用例。" })}<details class="cluster-details"><summary>查看 ${clusterRows.length} 类聚类明细</summary>${clusterTable}</details></div></section>` : "";
  const stepPanel = stepItems.length ? `<section class="panel"><div class="panel-head"><h2>首错步骤分布</h2><span class="muted">回归用例集中出现在第几步</span></div>
    <div class="panel-body">${AssayCharts.lineChart({ points: stepItems, min: 0, max: Math.max(2, ...stepItems.map((item) => item.value)), format: "number", label: "首错步骤分布", empty: "没有可统计的首错步骤。" })}</div></section>` : "";
  const diagnosisCharts = clusterPanel || stepPanel ? `<div class="chart-grid section-gap">${clusterPanel}${stepPanel}</div>` : "";

  return summary + diagnosisCharts + regressionPanel;
}

function renderAuto(context) {
  const payload = context.payload, rounds = array(payload.rounds);
  const view = AssayModel.autoView(payload);
  const decisionColors = {
    accept: "var(--chart-good)", reject: "var(--chart-bad)", rollback: "var(--chart-warning)"
  };
  const roundDecisionGroups = view.roundDecisions.map((row) => ({
    label: row.label,
    values: ["accept", "reject", "rollback"].map((name) => ({
      label: labels[name], value: row.counts[name], color: decisionColors[name]
    }))
  }));
  const passRateSeries = [
    {
      label: "基线",
      color: "var(--silver)",
      points: view.roundPassRates.map((row) => ({ label: row.label, value: row.baseline }))
    },
    {
      label: "最佳候选",
      color: "var(--teal)",
      points: view.roundPassRates.map((row) => ({ label: row.label, value: row.candidate }))
    }
  ];
  return `${detailHeader(context)}<div class="stats">${stat("当前版本", payload.current_version || "—", "沙箱内的候选版本")}${stat("已记录轮次", integer(rounds.length), "展开候选查看完整演化对比")}${stat("诊断 / 生成调用", integer(view.usage.evolver_calls), "按演化器调用计数")}${stat("循环状态", labels[payload.status] || payload.status || "—", "结果保留在工作区")}</div>
    <div class="chart-grid">
      <section class="panel"><div class="panel-head"><h2>每轮决策</h2><span class="muted">共 ${integer(view.candidates)} 个候选 · 接受 / 拒绝 / 回退</span></div><div class="panel-body">${AssayCharts.groupedBar({ groups: roundDecisionGroups, format: "number", label: "每轮候选决策", legend: ["accept", "reject", "rollback"].map((name) => ({ label: labels[name], color: decisionColors[name] })), empty: "还没有完成的轮次。" })}</div></section>
      <section class="panel"><div class="panel-head"><h2>通过率趋势</h2><span class="muted">改善集 · 基线 vs 最佳候选</span></div><div class="panel-body">${AssayCharts.lineChart({ series: passRateSeries, min: 0, max: 1, format: "percent", label: "每轮基线 vs 最佳候选通过率", empty: "还没有轮次数据。" })}</div></section>
    </div>
    ${payload.error ? `<div class="error-box">${escape(payload.error)}</div>` : ""}
    ${rounds.map((round, roundIndex) => `<section class="panel round"><div class="panel-head"><h2>第 ${escape(round.round || roundIndex + 1)} 轮</h2><span class="count-chip">${array(round.candidates).length} 个候选</span></div><div class="panel-body"><p class="round-note">${escape(object(round.diagnosis).summary || "没有诊断说明")}</p>
      ${array(round.candidates).length ? `<div class="table-wrap"><table><thead><tr><th>候选</th><th>版本</th><th>决策</th><th>查看</th></tr></thead><tbody>${array(round.candidates).map((entry, candidateIndex) => `<tr><td>${escape(object(entry.candidate).candidate_id)}<div class="record-path">${escape(object(entry.candidate).summary)}</div></td><td>${escape(object(entry.candidate).candidate_version)}</td><td>${badge(object(entry.evaluation).decision)}</td><td><button class="link-button" data-round="${roundIndex}" data-proposal="${candidateIndex}">对比详情 →</button></td></tr>`).join("")}</tbody></table></div>` : '<p class="muted">本轮未生成候选。</p>'}</div></section>`).join("") || empty("没有已完成的轮次", "可在下方查看预算、检查点与循环的原始状态。")}
    <section class="panel section-gap"><div class="panel-head"><h2>循环记录</h2></div><div class="panel-body">${details("预算与使用情况", { budget: payload.budget, usage: payload.usage })}${details("原始数据", payload)}</div></section>`;
}

function renderAudit(context) {
  const payload = context.payload, findings = array(payload.findings), tests = object(payload.tests);
  const statusCounts = new Map(), riskCounts = new Map();
  for (const finding of findings) {
    const status = String(finding.status || "unknown");
    const risk = String(finding.risk || "unknown");
    statusCounts.set(status, (statusCounts.get(status) || 0) + 1);
    riskCounts.set(risk, (riskCounts.get(risk) || 0) + 1);
  }
  const statusColor = (status) => status === "clear_out_of_scope" ? "var(--chart-bad)"
    : status === "suspected_out_of_scope" ? "var(--chart-warning)"
      : status === "no_obvious_issue" ? "var(--chart-good)" : "var(--silver)";
  const riskColor = (risk) => risk === "high" ? "var(--chart-bad)"
    : risk === "medium" ? "var(--chart-warning)" : "var(--chart-good)";
  const statusItems = [...statusCounts].map(([status, value]) => ({
    label: labels[status] || status, value, color: statusColor(status)
  })).sort((left, right) => right.value - left.value);
  const riskItems = [...riskCounts].map(([risk, value]) => ({
    label: labels[risk] || risk, value, color: riskColor(risk)
  })).sort((left, right) => right.value - left.value);
  return `${detailHeader(context)}<div class="stats">${stat("变更文件", integer(array(payload.changed_files).length), "本次审计覆盖的文件")}${stat("审计发现", integer(findings.length), "按规则与模型证据整理")}${stat("新增 / 删除", `${integer(payload.additions)} / ${integer(payload.deletions)}`, "Git Diff 行数")}${stat("相关测试", labels[tests.status] || tests.status || "未运行", "测试结论与范围结论分别展示")}</div>
    <div class="chart-grid">
      <section class="panel"><div class="panel-head"><h2>发现状态分布</h2><span class="muted">按结论计数</span></div><div class="panel-body">${AssayCharts.barChart({ items: statusItems, format: "number", label: "审计发现状态分布", empty: "没有审计发现。" })}</div></section>
      <section class="panel"><div class="panel-head"><h2>风险分布</h2><span class="muted">按风险等级计数</span></div><div class="panel-body">${AssayCharts.barChart({ items: riskItems, format: "number", label: "审计发现风险分布", empty: "没有风险数据。" })}</div></section>
    </div>
    <section class="panel"><div class="panel-head"><h2>任务与验收标准</h2></div><div class="panel-body"><p>${escape(payload.requirement || "未提供任务说明")}</p><ul class="evidence">${array(payload.acceptance_criteria).map((item) => `<li>${escape(item)}</li>`).join("")}</ul></div></section>
    <section class="panel section-gap"><div class="panel-head"><h2>范围发现</h2><span class="muted">保留文件、行号与 Diff 侧别</span></div>${findings.map((finding, index) => `<article class="finding"><div class="finding-top">${badge(finding.status)}${badge(finding.risk)}<code>${escape(finding.path)}:${escape(finding.line ?? "?")} (${escape(finding.line_side || "target")})</code>${Number.isInteger(finding.line) && finding.line > 0 ? `<button class="link-button" data-finding="${index}">定位代码行 →</button>` : ""}</div><p>${escape(finding.reason)}</p>${details("证据", finding.evidence)}</article>`).join("") || empty("没有记录范围发现")}</section>
    <section class="panel section-gap"><div class="panel-head"><h2>代码差异</h2><div class="trace-tools"><button class="button secondary" data-load-patch>加载代码差异</button><label class="patch-upload button secondary">选择 diff.patch<input id="audit-patch" type="file" accept=".patch,.diff,text/plain" aria-label="选择审计补丁"></label></div></div><div id="audit-diff" class="panel-body"></div></section>
    <section class="panel section-gap"><div class="panel-head"><h2>审计记录</h2></div><div class="panel-body">${details("测试结果", tests)}${details("模型发现的校验与处置", payload.model_finding_trace)}${details("原始数据", payload)}</div></section>`;
}

function renderAuditPatch(context) {
  const container = $("audit-diff");
  if (!container) return;
  if (!context.patch) {
    container.innerHTML = `<p class="muted">${escape(context.patchError || "加载报告旁的 diff.patch，或选择本地补丁。将核对报告记录的 SHA-256。")}</p>`;
    return;
  }
  const patch = context.patch, parsed = context.parsedPatch || (context.parsedPatch = AssayUI.parseDiff(patch.text));
  const split = context.diffMode === "split";
  container.innerHTML = `<div class="diff-toolbar">${badge(patch.verified ? "passed" : "warning")}<span class="muted">${patch.verified ? "补丁与报告校验一致" : "报告未记录校验值，仅供浏览"}</span><div class="button-group"><button class="button secondary" data-diff-mode="unified" aria-pressed="${!split}">统一视图</button><button class="button secondary" data-diff-mode="split" aria-pressed="${split}">分屏视图</button></div></div>
    ${parsed.truncated ? '<p class="warnings">页面最多展示 5,000 行、200 个文件；完整内容请查看原始 diff.patch。</p>' : ""}
    ${parsed.files.map((file) => `<section class="diff-file" data-old-path="${escape(file.oldPath)}" data-new-path="${escape(file.newPath)}"><h3>${escape(file.newPath || file.oldPath || "未命名文件")}</h3>${file.binary ? '<p class="muted diff-meta">二进制变更，仅显示补丁元信息。</p>' : ""}<div class="table-wrap"><table class="diff-table ${split ? "split" : "unified"}" aria-label="${escape(file.newPath || file.oldPath || "文件")} 的代码差异"><thead><tr>${split ? '<th>旧行</th><th>修改前</th><th>新行</th><th>修改后</th>' : '<th>旧行</th><th>新行</th><th>变更</th>'}</tr></thead><tbody>${file.rows.map((row) => {
      if (["hunk", "meta"].includes(row.type)) return `<tr class="diff-meta"><td colspan="${split ? 4 : 3}">${escape(row.text)}</td></tr>`;
      const attributes = `${row.oldLine == null ? "" : `data-old-line="${row.oldLine}"`} ${row.newLine == null ? "" : `data-new-line="${row.newLine}"`}`;
      return `<tr class="diff-row ${row.type}" ${attributes} tabindex="-1">${split ? `<td class="line-number">${row.oldLine ?? ""}</td><td class="diff-code ${row.type === "addition" ? "diff-blank" : ""}">${row.type === "addition" ? "" : escape(row.text)}</td><td class="line-number">${row.newLine ?? ""}</td><td class="diff-code ${row.type === "deletion" ? "diff-blank" : ""}">${row.type === "deletion" ? "" : escape(row.text)}</td>` : `<td class="line-number">${row.oldLine ?? ""}</td><td class="line-number">${row.newLine ?? ""}</td><td class="diff-code"><span class="diff-sign">${row.type === "addition" ? "+" : row.type === "deletion" ? "−" : " "}</span>${escape(row.text)}</td>`}</tr>`;
    }).join("")}</tbody></table></div></section>`).join("") || '<p class="muted">补丁为空，或没有可展示的 Git 差异。</p>'}`;
}

async function loadAuditPatch(context) {
  if (context.patch) return true;
  if (context.patchLoading) return false;
  if (!context.item.id || context.item.id.startsWith("import-")) { toast("请使用“选择 diff.patch”为导入的报告附上补丁。"); return false; }
  context.patchLoading = true;
  $("audit-diff").innerHTML = '<p class="muted">正在读取并核对补丁…</p>';
  try {
    context.patch = await request(`/api/audit-patch/${encodeURIComponent(context.item.id)}`);
    if (current() === context) renderAuditPatch(context);
    return true;
  } catch (error) {
    context.patchError = `补丁无法读取：${error.message}`;
    if (current() === context) renderAuditPatch(context);
    return false;
  } finally { context.patchLoading = false; }
}

async function locateFinding(index) {
  const context = current(), finding = array(context.payload.findings)[index];
  if (!finding || !await loadAuditPatch(context) || current() !== context) return;
  const file = [...document.querySelectorAll(".diff-file")].find((element) => element.dataset.oldPath === finding.path || element.dataset.newPath === finding.path);
  const key = finding.line_side === "base" ? "oldLine" : "newLine";
  const row = file && [...file.querySelectorAll(".diff-row")].find((element) => Number(element.dataset[key]) === finding.line);
  if (!row) { toast("该文件或行不在补丁可见上下文内；请查看完整 diff.patch。"); return; }
  document.querySelectorAll(".diff-row.highlighted").forEach((element) => element.classList.remove("highlighted"));
  row.classList.add("highlighted"); row.focus({ preventScroll: true }); row.scrollIntoView({ block: "center", behavior: scrollMotion() });
}

function renderRelease(context) {
  const payload = context.payload;
  const view = AssayModel.releaseView(payload);
  const stages = view.stages;
  const stageItems = stages.map((stage) => ({
    label: stage.suite,
    value: stage.passRate,
    color: stage.passRate === null ? "var(--silver)" : stage.passRate >= 0.9 ? "var(--chart-good)"
      : stage.passRate >= 0.7 ? "var(--chart-warning)" : "var(--chart-bad)"
  }));
  const stageGroups = stages.map((stage) => ({
    label: stage.suite,
    values: [
      { label: "通过", value: stage.passed, color: "var(--chart-good)" },
      { label: "硬失败", value: stage.hardFailures, color: "var(--chart-bad)" }
    ]
  }));
  return `${detailHeader(context)}
    <div class="chart-grid">
      <section class="panel"><div class="panel-head"><h2>阶段通过率</h2><span class="muted">硬门禁 · 按用例加权</span></div><div class="panel-body">${AssayCharts.barChart({ items: stageItems, max: 1, format: "percent", label: "发布验证阶段通过率", empty: "没有阶段数据。" })}<p class="mini-note">未运行或没有用例的阶段不参与通过率统计，详情见下表。</p></div></section>
      <section class="panel"><div class="panel-head"><h2>阶段通过 / 硬失败</h2><span class="muted">按用例数</span></div><div class="panel-body">${AssayCharts.groupedBar({ groups: stageGroups, format: "number", label: "阶段通过 / 硬失败", legend: [{ label: "通过", color: "var(--chart-good)" }, { label: "硬失败", color: "var(--chart-bad)" }], empty: "没有阶段数据。" })}</div></section>
    </div>
    <section class="panel"><div class="panel-head"><h2>发布验证阶段</h2><span class="muted">硬门禁失败后停止后续阶段</span></div><div class="table-wrap"><table><thead><tr><th>阶段</th><th>结果</th><th>用例</th><th>硬失败</th><th>查看</th></tr></thead><tbody>${stages.map((stage) => `<tr><td>${escape(stage.suite)}</td><td>${badge(stage.status)}</td><td>${integer(stage.caseCount)}</td><td>${integer(stage.hardFailures)}</td><td><button class="link-button" data-stage="${stage.index}">运行明细 →</button></td></tr>`).join("")}</tbody></table></div></section>`;
}

function enterPage(sectionChanged) {
  if (!sectionChanged || matchMedia("(prefers-reduced-motion: reduce)").matches) return;
  view.classList.remove("page-enter");
  void view.offsetWidth;
  view.classList.add("page-enter");
}

function render(pushLocation = false) {
  const token = focusToken(document.activeElement);
  const sectionChanged = lastSection !== state.section;
  lastSection = state.section;
  disposeSplit();
  stopQueuePolling();
  renderNavigation();
  const context = current();
  if (!context) {
    view.innerHTML = state.section === "overview" ? overview() : state.section === "setup" ? setupPage() : state.section === "queue" ? queuePage() : listing();
    if (state.section === "setup") updateSetup();
    if (state.section === "queue") {
      refreshQueue();
      queueTimer = setInterval(refreshQueue, 3000);
    }
    enterPage(sectionChanged);
    syncLocation(pushLocation); restoreFocus(token);
    return;
  }
  const renderers = { run: renderRun, compare: renderCompare, evolution: renderEvolution, auto: renderAuto, audit: renderAudit, release: renderRelease };
  view.innerHTML = renderers[context.item.kind](context);
  if (context.item.kind === "run" && state.tab === "cases") renderCaseRows();
  if (context.item.kind === "audit") renderAuditPatch(context);
  if (context.item.kind === "run" && state.tab === "cases") mountSplit();
  enterPage(sectionChanged);
  syncLocation(pushLocation); restoreFocus(token);
}

function resetCaseView(payload) {
  state.tab = "overview"; state.caseFilter = "all"; state.caseQuery = ""; state.casePage = 0; state.traceFilter = "all";
  const firstFailure = array(payload.results).findIndex((result) => result.hard_pass !== true);
  state.caseIndex = firstFailure >= 0 ? firstFailure : 0;
  state.casePage = Math.floor(state.caseIndex / 50);
}

async function openArtifact(id) {
  const item = items().find((entry) => entry.id === id);
  if (!item) return;
  const requestId = ++state.request;
  const returnFocus = focusToken(document.activeElement);
  view.innerHTML = '<div class="empty">正在读取报告…</div>';
  try {
    const payload = item.payload || await request(`/api/artifacts/${encodeURIComponent(id)}`);
    if (requestId !== state.request) return;
    state.section = item.kind;
    state.stack = [{ item, payload, returnFocus }];
    resetCaseView(payload);
    render(true); view.querySelector("h1")?.focus({ preventScroll: true });
  } catch (error) {
    if (requestId !== state.request) return;
    state.stack = [];
    render();
    toast(`报告读取失败：${error.message}`);
  }
}

function inlineReport(kind, payload, trail) {
  if (!payload || typeof payload !== "object") { toast("本报告没有记录该运行。"); return; }
  const name = payload.run_id || payload.experiment_id || kindName(kind);
  state.stack.push({ item: { kind, name, path: "当前报告内的完整评测结果" }, payload, trail, returnFocus: focusToken(document.activeElement) });
  resetCaseView(payload);
  render(true); view.querySelector("h1")?.focus({ preventScroll: true });
  window.scrollTo({ top: 0, behavior: scrollMotion() });
}

function importedKind(payload) {
  if (payload.run_id && Array.isArray(payload.results)) return "run";
  if (payload.experiment_id && payload.comparisons) return "evolution";
  if (payload.loop_id && Array.isArray(payload.rounds)) return "auto";
  if (payload.conclusion && Array.isArray(payload.findings)) return "audit";
  if (payload.release_id && Array.isArray(payload.stages)) return "release";
  return null;
}

$("file-input").addEventListener("change", async (event) => {
  let added = 0, first = null;
  for (const file of event.target.files) {
    try {
      if (file.size > 64 * 1024 * 1024) throw new Error("文件超过 64 MiB");
      const payload = JSON.parse(await file.text()), kind = importedKind(payload);
      if (!kind) throw new Error("不支持的报告结构");
      const item = { id: `import-${Date.now()}-${state.imports.length}`, kind, payload, path: `导入 / ${file.name}`,
        name: payload.run_id || payload.experiment_id || payload.loop_id || payload.release_id || payload.requirement || file.name,
        modified_at: new Date(file.lastModified).toISOString(), status: payload.decision || payload.conclusion || payload.status,
        case_count: payload.case_count, hard_failures: payload.hard_failures, soft_warnings: payload.soft_warnings, suite: payload.suite,
        current_version: payload.current_version };
      state.imports.unshift(item); first ||= item; added++;
    } catch (error) { toast(`${file.name}：${error.message}`); }
  }
  event.target.value = "";
  if (first) { await openArtifact(first.id); toast(`已导入 ${added} 份报告，仅在当前页面查看。`); }
});

document.addEventListener("click", async (event) => {
  const target = event.target.closest("button,[data-case]");
  if (!target || target.disabled) return;
  if (target.dataset.section) {
    state.request++; state.section = target.dataset.section; state.stack = []; render(true);
    if (!target.closest("#navigation")) view.querySelector("h1")?.focus({ preventScroll: true });
  } else if (target.dataset.setupDownload) {
    const cases = target.dataset.setupDownload === "cases", generated = AssayUI.httpConfig(setup);
    if (!cases && generated.errors.length) { toast("请先修正 HTTP 配置。"); return; }
    const url = URL.createObjectURL(new Blob([cases ? AssayUI.httpCases + "\n" : JSON.stringify(generated.config, null, 2) + "\n"], { type: cases ? "application/x-ndjson" : "application/json" }));
    const link = document.createElement("a"); link.href = url;
    link.download = cases ? "http-cases.jsonl" : setup.adapter.split(/[\\/]/).pop() || "my-agent.http.json";
    link.click(); setTimeout(() => URL.revokeObjectURL(url), 1000);
    toast("请将下载文件放在项目根目录，或将路径改为实际位置。");
  } else if (target.dataset.setupCopy) {
    try { await navigator.clipboard.writeText(AssayUI.setupCommands(setup)[target.dataset.setupCopy]); toast("命令已复制。"); }
    catch { toast("复制失败，请在命令框中手动选择并复制。"); }
  } else if (target.hasAttribute("data-setup-submit-http")) {
    const generated = AssayUI.httpConfig(setup);
    if (generated.errors.length) { toast("请先修正 HTTP 配置。"); return; }
    try {
      await request("/api/setup/jobs", { method: "POST", headers: { "Content-Type": "application/json", "X-Assay-Request": "1" }, body: JSON.stringify({
        config: generated.config, cases: setup.casesText || AssayUI.httpCases, suite: setup.suite, output: setup.output
      }) });
      toast("任务已提交到队列。");
      state.section = "queue"; state.stack = []; render(true); await refreshQueue();
    } catch (error) { toast(`提交失败：${error.message}`); }
  } else if (target.hasAttribute("data-setup-run-example")) {
    state.section = "queue"; state.stack = []; render(true);
    await submitQueue(true);
  } else if (target.hasAttribute("data-setup-queue")) {
    queueForm.adapter = setup.adapter; queueForm.suite = setup.suite; queueForm.cases = setup.cases; queueForm.output = setup.output;
    state.section = "queue"; state.stack = []; render(true);
    toast("已带入当前配置；确认后提交任务。");
  } else if (target.dataset.traceFilter) { state.traceFilter = target.dataset.traceFilter; renderTrace(); }
  else if (target.hasAttribute("data-jump-error")) {
    const first = document.querySelector(".trace-event.error");
    if (first) { first.open = true; first.querySelector("summary").focus(); first.scrollIntoView({ block: "center", behavior: scrollMotion() }); }
  } else if (target.hasAttribute("data-expand-events")) {
    const events = [...document.querySelectorAll(".trace-event")], open = events.some((entry) => !entry.open);
    events.forEach((entry) => { entry.open = open; }); target.textContent = open ? "折叠全部" : "展开全部";
  } else if (target.dataset.copyEvent !== undefined) {
    const result = array(current().payload.results)[state.caseIndex];
    try { await navigator.clipboard.writeText(JSON.stringify(array(object(result.trace).events)[Number(target.dataset.copyEvent)], null, 2)); toast("步骤 JSON 已复制。"); }
    catch { toast("复制失败，请手动选择原始数据复制。"); }
  } else if (target.hasAttribute("data-load-patch")) await loadAuditPatch(current());
  else if (target.dataset.diffMode) { current().diffMode = target.dataset.diffMode; renderAuditPatch(current()); }
  else if (target.dataset.finding !== undefined) await locateFinding(Number(target.dataset.finding));
  else if (target.hasAttribute("data-queue-example")) await submitQueue(true);
  else if (target.hasAttribute("data-queue-submit")) await submitQueue(false);
  else if (target.hasAttribute("data-queue-refresh")) await refreshQueue();
  else if (target.dataset.jobCancel) await cancelQueueJob(target.dataset.jobCancel);
  else if (target.dataset.ruleHistory) await loadRuleHistory(target.dataset.ruleHistory);
  else if (target.dataset.metricHistory) await loadMetricHistory(target.dataset.metricHistory);
  else if (target.dataset.artifact) openArtifact(target.dataset.artifact);
  else if (target.hasAttribute("data-back")) {
    const closed = state.stack.pop(); if (current()) resetCaseView(current().payload); render(true);
    if (!restoreFocus(closed?.returnFocus)) view.querySelector("h1")?.focus({ preventScroll: true });
  } else if (target.dataset.tab) { state.tab = target.dataset.tab; render(); }
  else if (target.hasAttribute("data-toggle-trace")) { traceCollapsed = !traceCollapsed; savePreference("traceCollapsed", traceCollapsed); render(); }
  else if (target.dataset.caseJump !== undefined) {
    state.tab = "cases"; state.caseIndex = Number(target.dataset.caseJump); state.casePage = Math.floor(state.caseIndex / 50); render(); syncLocation();
  }
  else if (target.dataset.case !== undefined) {
    state.caseIndex = Number(target.dataset.case); renderCaseRows(); syncLocation(); focusCase();
  } else if (target.dataset.casePage) { state.casePage += Number(target.dataset.casePage); renderCaseRows(); syncLocation(); }
  else if (target.dataset.runSide) {
    inlineReport("run", object(current().payload[`${target.dataset.runSide}_runs`])[target.dataset.role], `run:${target.dataset.runSide}:${target.dataset.role}`);
  } else if (target.dataset.proposal !== undefined) {
    inlineReport("evolution", array(object(array(current().payload.rounds)[Number(target.dataset.round)]).candidates)[Number(target.dataset.proposal)]?.evaluation, `proposal:${target.dataset.round}:${target.dataset.proposal}`);
  } else if (target.dataset.stage !== undefined) inlineReport("run", array(current().payload.stages)[Number(target.dataset.stage)], `stage:${target.dataset.stage}`);
  else if (target.hasAttribute("data-download") && current()) {
    const url = URL.createObjectURL(new Blob([JSON.stringify(current().payload, null, 2)], { type: "application/json" }));
    const link = document.createElement("a"); link.href = url; link.download = `${current().item.kind}-report.json`; link.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  }
});

document.addEventListener("input", (event) => {
  if (event.target.dataset.setup) { setup[event.target.dataset.setup] = event.target.value.trim(); updateSetup(); }
  else if (event.target.id === "global-search") { state.query = event.target.value; if (!state.stack.length) render(); else syncLocation(); }
  else if (event.target.id === "case-search") { state.caseQuery = event.target.value; state.casePage = 0; renderCaseRows(); syncLocation(); }
});
document.addEventListener("change", async (event) => {
  if (event.target.id === "theme-select") AssayTheme.set(event.target.value);
  else if (event.target.id === "case-filter") { state.caseFilter = event.target.value; state.casePage = 0; renderCaseRows(); syncLocation(); }
  else if (event.target.id === "audit-patch") {
    const context = current(), file = event.target.files[0];
    if (!file) return;
    try {
      if (file.size > 8 * 1024 * 1024) throw new Error("补丁超过 8 MiB 查看上限。");
      const bytes = await file.arrayBuffer(), digest = await crypto.subtle.digest("SHA-256", bytes);
      const hash = [...new Uint8Array(digest)].map((byte) => byte.toString(16).padStart(2, "0")).join("");
      const expected = context.payload.diff_sha256;
      if (expected != null && String(expected).toLowerCase() !== hash) throw new Error("补丁 SHA-256 与审计报告不一致。");
      context.patch = { text: new TextDecoder("utf-8", { fatal: true }).decode(bytes), verified: expected != null };
      context.parsedPatch = null;
      if (current() === context) renderAuditPatch(context);
    } catch (error) { toast(error.message); }
    event.target.value = "";
  } else if (event.target.id === "setup-mode") {
    setup.fileRequest++;
    setup.mode = event.target.value; setup.adapterClass = "";
    setup.adapter = setup.mode === "example" ? "io.assay.examples.EchoAdapter" : setup.mode === "http" ? "my-agent.http.json" : "";
    setup.cases = setup.mode === "example" ? "examples/cases.example.jsonl" : setup.mode === "http" ? "http-cases.jsonl" : "";
    setup.casesText = setup.mode === "http" ? AssayUI.httpCases : setup.mode === "example" ? AssayUI.exampleCases : "";
    setup.validation = setup.casesText ? AssayUI.validateCases(setup.casesText) : null;
    setup.filename = setup.mode === "http" ? "HTTP 模板" : setup.mode === "example" ? "内置示例" : "自定义";
    render();
  } else if (event.target.id === "setup-cases") {
    const file = event.target.files[0], requestId = ++setup.fileRequest;
    if (!file) return;
    try {
      if (file.size > 16 * 1024 * 1024) throw new Error("引导页检查上限为 16 MiB；较大测试集请直接使用 CLI。");
      const text = await file.text();
      if (requestId !== setup.fileRequest) return;
      setup.casesText = text;
      setup.validation = AssayUI.validateCases(text); setup.filename = file.name;
      setup.cases = file.name;
      if (state.section === "setup") { document.querySelector('[data-setup="cases"]').value = setup.cases; updateSetup(); }
    } catch (error) {
      setup.validation = { count: 0, scenarios: [], errors: [error.message], warnings: [] };
      if (state.section === "setup") updateSetup();
    }
  }
});
$("refresh-button").addEventListener("click", refresh);
$("import-button").addEventListener("click", () => $("file-input").click());
document.querySelector(".brand").addEventListener("click", (event) => {
  event.preventDefault(); state.request++; state.section = "overview"; state.stack = []; render(true);
});
document.addEventListener("keydown", (event) => {
  if (event.isComposing || event.keyCode === 229) return;
  if (event.target.matches('#case-rows button[data-case]') && ["ArrowUp", "ArrowDown", "Home", "End", "PageUp", "PageDown"].includes(event.key)) {
    event.preventDefault();
    const cases = filteredCases(), index = cases.findIndex((entry) => entry.index === state.caseIndex);
    const next = event.key === "Home" ? 0 : event.key === "End" ? cases.length - 1 : index + ({ ArrowUp: -1, ArrowDown: 1, PageUp: -50, PageDown: 50 })[event.key];
    const position = Math.max(0, Math.min(cases.length - 1, next));
    if (cases[position]) { state.caseIndex = cases[position].index; state.casePage = Math.floor(position / 50); renderCaseRows(); syncLocation(); focusCase(); }
  } else if (event.target.matches('[role="tab"]') && ["ArrowLeft", "ArrowRight", "Home", "End"].includes(event.key)) {
    event.preventDefault();
    const tabs = ["cases", "scenarios", "rules"];
    if (Object.keys(object(current().payload.multi_agent)).length) tabs.push("multi");
    tabs.push("raw");
    const index = tabs.indexOf(state.tab);
    state.tab = tabs[event.key === "Home" ? 0 : event.key === "End" ? tabs.length - 1 : (index + (event.key === "ArrowLeft" ? -1 : 1) + tabs.length) % tabs.length];
    render(); $(`tab-${state.tab}`).focus();
  }
});
window.addEventListener("hashchange", restoreLocation);
refresh().then(() => { routeReady = true; return restoreLocation(); });
