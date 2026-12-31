/* Free net 工作台 —— 前端逻辑（原生 JS，无框架） */

const $ = (s) => document.querySelector(s);
const $$ = (s) => Array.from(document.querySelectorAll(s));
const esc = (s) => String(s == null ? "" : s)
  .replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;")
  .replace(/"/g, "&quot;");

const S = {
  view: "chat",
  history: [],        // {role, content}
  busy: false,
  company: null,
  cfg: {},
  cz: null,
  czDefaults: null,
  models: [],
  sessionId: "s" + Date.now(),
};

/* ------------------------------------------------------------ 小工具 */

async function api(path, opts) {
  const res = await fetch(path, Object.assign({ headers: { "Content-Type": "application/json" } }, opts));
  const text = await res.text();
  let data = {};
  try { data = JSON.parse(text); } catch (e) { throw new Error("返回不是 JSON：" + text.slice(0, 200)); }
  if (!res.ok || data.ok === false) throw new Error(data.error || ("HTTP " + res.status));
  return data;
}

function md(src) {
  let s = esc(src || "");
  s = s.replace(/```[a-zA-Z0-9]*\n([\s\S]*?)```/g, (_, b) => "<pre><code>" + b.replace(/\n$/, "") + "</code></pre>");
  s = s.replace(/`([^`\n]+)`/g, "<code>$1</code>");
  s = s.replace(/^###\s+(.*)$/gm, "<h3>$1</h3>");
  s = s.replace(/^##\s+(.*)$/gm, "<h2>$1</h2>");
  s = s.replace(/\*\*([^*]+)\*\*/g, "<b>$1</b>");
  s = s.replace(/^\s*[-*]\s+(.*)$/gm, "<li>$1</li>");
  s = s.replace(/(<li>[\s\S]*?<\/li>)(?!\s*<li>)/g, (m) => "<ul>" + m + "</ul>");
  s = s.split(/\n{2,}/).map((p) => {
    const t = p.trim();
    if (!t) return "";
    if (/^<(h\d|ul|pre|li|blockquote)/.test(t)) return t;
    return "<p>" + t.replace(/\n/g, "<br>") + "</p>";
  }).join("");
  return s;
}

function toast(msg, bad) {
  const el = document.createElement("div");
  el.textContent = msg;
  el.style.cssText = "position:fixed;left:50%;bottom:28px;transform:translateX(-50%);z-index:99;" +
    "background:" + (bad ? "#3a1d1f" : "#1d2333") + ";color:" + (bad ? "#ff9a9d" : "#dbe3f5") + ";" +
    "border:1px solid #2c3446;padding:10px 16px;border-radius:10px;font-size:13px;max-width:70vw";
  document.body.appendChild(el);
  setTimeout(() => el.remove(), 2600);
}

/* ------------------------------------------------------------ 导航 */

function switchView(name) {
  S.view = name;
  if (location.hash !== "#" + name) location.hash = name;
  $$(".nav-item").forEach((b) => b.classList.toggle("active", b.dataset.view === name));
  $$(".view").forEach((v) => v.classList.toggle("active", v.id === "view-" + name));
  if (name === "settings") loadConfig();
  if (name === "plugins") loadPlugins();
  if (name === "customize") loadCustomize();
  if (name === "company") refreshCompany();
}

$$(".nav-item").forEach((b) => b.addEventListener("click", () => switchView(b.dataset.view)));

/* ------------------------------------------------------------ 状态 / 事件 */

async function loadStatus() {
  try {
    const d = await api("/api/status");
    $("#connDot").className = "dot ok";
    $("#connText").textContent = "已连接 · " + (d.model || "未配置模型");
    $("#lanUrl").textContent = d.lanUrl;
    $("#workspacePath").textContent = d.workspace;
    $("#aboutText").textContent =
      d.app + " v" + d.version + " · 工作区 " + d.workspace +
      " · 已装插件 " + d.plugins + " 个" +
      (d.configured ? "" : " · ⚠️ 还没配置模型接口");
    if (d.model) {
      const sel = $("#modelBadge");
      if (!Array.from(sel.options).some((o) => o.value === d.model)) {
        sel.innerHTML = '<option>' + esc(d.model) + "</option>";
      }
    }
  } catch (e) {
    $("#connDot").className = "dot bad";
    $("#connText").textContent = "连接断开";
  }
}

function connectEvents() {
  const es = new EventSource("/api/events");
  es.onmessage = (ev) => {
    let data;
    try { data = JSON.parse(ev.data); } catch (e) { return; }
    if (data.type === "company") {
      S.company = data.state;
      renderCompany(data.state);
    }
  };
  es.onerror = () => {
    $("#connDot").className = "dot bad";
    $("#connText").textContent = "事件流断开，重连中…";
  };
}

/* ------------------------------------------------------------ 对话 */

function renderHistory() {
  const body = $("#chatBody");
  body.innerHTML = "";
  if (!S.history.length) {
    body.innerHTML = emptyChatHtml();
    bindChips();
    return;
  }
  S.history.forEach((m) => body.appendChild(messageEl(m.role, m.content)));
  body.scrollTop = body.scrollHeight;
}

function emptyChatHtml() {
  return '<div class="empty" id="chatEmpty">' +
    '<div class="empty-logo">✦</div>' +
    "<h2>这台电脑上的 AI 工作台</h2>" +
    "<p>它能读写工作区文件、调用你装的插件，也能把活儿派给「虚拟公司」里的同事。</p>" +
    '<div class="chips">' +
    '<button class="chip" data-prompt="看看工作区里现在有什么文件">看看工作区</button>' +
    '<button class="chip" data-prompt="在工作区里建一个 notes 目录，写一份项目说明">建个目录写说明</button>' +
    '<button class="chip" data-prompt="介绍一下你能做什么">你能做什么</button>' +
    "</div></div>";
}

function bindChips() {
  $$(".chip").forEach((c) => c.addEventListener("click", () => {
    $("#chatInput").value = c.dataset.prompt || "";
    sendChat();
  }));
}

function messageEl(role, text) {
  const wrap = document.createElement("div");
  wrap.className = "msg " + (role === "user" ? "user" : "ai");
  wrap.innerHTML =
    '<div class="avatar">' + (role === "user" ? "🙋" : "✦") + "</div>" +
    '<div class="body"><div class="name">' + (role === "user" ? "你" : "Free net") + "</div>" +
    '<div class="text"></div></div>';
  wrap.querySelector(".text").innerHTML = role === "user" ? esc(text).replace(/\n/g, "<br>") : md(text);
  return wrap;
}

function toolCard(name, ok, result) {
  const el = document.createElement("div");
  el.className = "tool-card";
  el.innerHTML = "<b>" + (ok ? "✓" : "✗") + " " + esc(name) + "</b>" +
    '<span class="res">' + esc((result || "").slice(0, 400)) + "</span>";
  return el;
}

async function sendChat() {
  if (S.busy) return;
  const ta = $("#chatInput");
  const text = ta.value.trim();
  if (!text) return;
  ta.value = "";
  ta.style.height = "auto";

  S.history.push({ role: "user", content: text });
  if (S.history.length === 1) { $("#chatBody").innerHTML = ""; }
  const body = $("#chatBody");
  if ($("#chatEmpty")) body.innerHTML = "";
  body.appendChild(messageEl("user", text));

  const ai = messageEl("ai", "");
  body.appendChild(ai);
  const textEl = ai.querySelector(".text");
  let acc = "";
  S.busy = true;
  $("#btnSend").disabled = true;
  body.scrollTop = body.scrollHeight;

  try {
    const res = await fetch("/api/chat", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ sessionId: S.sessionId, messages: S.history }),
    });
    if (!res.ok) {
      const t = await res.text();
      throw new Error(t.slice(0, 300));
    }
    const reader = res.body.getReader();
    const dec = new TextDecoder();
    let buf = "";
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      buf += dec.decode(value, { stream: true });
      const parts = buf.split("\n\n");
      buf = parts.pop();
      for (const chunk of parts) {
        const line = chunk.split("\n").find((l) => l.startsWith("data:"));
        if (!line) continue;
        let ev;
        try { ev = JSON.parse(line.slice(5).trim()); } catch (e) { continue; }
        if (ev.type === "delta") {
          acc += ev.text;
          textEl.innerHTML = md(acc);
          body.scrollTop = body.scrollHeight;
        } else if (ev.type === "tool" && ev.phase === "start") {
          textEl.innerHTML = md(acc);
        } else if (ev.type === "tool" && ev.phase === "end") {
          const card = toolCard(ev.name, ev.ok, ev.result);
          ai.parentNode.insertBefore(card, ai.nextSibling);
          body.scrollTop = body.scrollHeight;
        } else if (ev.type === "done") {
          if (!acc && ev.content) { acc = ev.content; textEl.innerHTML = md(acc); }
        } else if (ev.type === "error") {
          throw new Error(ev.message || "出错了");
        }
      }
    }
    S.history.push({ role: "assistant", content: acc });
  } catch (e) {
    textEl.innerHTML = '<span style="color:#ff9a9d">' + esc(e.message || String(e)) + "</span>";
  } finally {
    S.busy = false;
    $("#btnSend").disabled = false;
  }
}

$("#btnSend").addEventListener("click", sendChat);
$("#chatInput").addEventListener("keydown", (e) => {
  if (e.key === "Enter" && !e.shiftKey) { e.preventDefault(); sendChat(); }
});
$("#chatInput").addEventListener("input", (e) => {
  e.target.style.height = "auto";
  e.target.style.height = Math.min(e.target.scrollHeight, 180) + "px";
});
$("#btnNewChat").addEventListener("click", () => {
  S.history = [];
  S.sessionId = "s" + Date.now();
  renderHistory();
});

/* ------------------------------------------------------------ 虚拟公司 */

const STATUS_TEXT = {
  idle: "待命", thinking: "思考中", working: "干活中", done: "完成",
};

async function refreshCompany() {
  try {
    const d = await api("/api/company");
    S.company = d.state;
    renderCompany(d.state);
  } catch (e) { toast(e.message, true); }
}

function renderCompany(state) {
  if (!state) return;
  $("#companyPhase").textContent = state.phase || "空闲";
  $("#btnAssign").disabled = !!state.busy;
  $("#btnAssign").textContent = state.busy ? "进行中…" : "下达命令";

  // 办公室
  const desks = $("#desks");
  const roster = state.roster || [];
  const emps = state.employees || {};
  const mgr = roster.filter((e) => e.id === "manager");
  const workers = roster.filter((e) => e.id !== "manager");

  const deskHtml = (e) => {
    const st = (emps[e.id] || {});
    const status = st.status || "idle";
    const total = st.total || 0;
    const done = st.done || 0;
    let label = STATUS_TEXT[status] || status;
    if ((status === "working" || status === "done") && total) label += " " + done + "/" + total;
    const bubble = st.bubble ? '<div class="bubble">' + esc(st.bubble) + "</div>" : "";
    return '<div class="desk ' + status + (e.id === "manager" ? " manager" : "") + '">' +
      bubble +
      '<div class="ava" style="color:' + e.color + '">' + e.emoji + "</div>" +
      '<div class="nm">' + esc(e.name) + "</div>" +
      '<div class="rl">' + esc(e.role) + "</div>" +
      '<div class="st">' + esc(label) + "</div>" +
      "</div>";
  };

  desks.innerHTML =
    '<div class="manager-row">' + mgr.map(deskHtml).join("") + "</div>" +
    '<div class="worker-row">' + workers.map(deskHtml).join("") + "</div>";

  // 任务看板
  const plan = state.plan || [];
  $("#planCount").textContent = plan.length + " 步";
  const planEl = $("#planList");
  if (!plan.length) {
    planEl.innerHTML = '<li class="plan-empty">还没下命令</li>';
  } else {
    planEl.innerHTML = plan.map((s) => {
      const emp = roster.find((e) => e.id === s.assignee) || {};
      let cls = "";
      if (state.currentStep === s.idx - 1) cls = state.status === "working" ? "doing" : "";
      if (s.idx <= state.currentStep) cls = "done";
      if (state.status === "done") cls = "done";
      return '<li class="' + cls + '">' + esc(s.title) +
        '<span class="who">' + esc(emp.name || s.assignee) + " · " + esc(emp.role || "") + "</span></li>";
    }).join("");
  }

  // 日志
  const logEl = $("#companyLog");
  const log = state.log || [];
  logEl.innerHTML = log.slice(-60).map((l) => {
    const who = roster.find((e) => e.id === l.who) || {};
    const t = new Date(l.t).toLocaleTimeString("zh-CN", { hour12: false });
    return '<div class="l"><span class="t">' + t + "</span><b>" +
      esc(who.name || l.who) + "</b> " + esc(l.text) + "</div>";
  }).join("");
  logEl.scrollTop = logEl.scrollHeight;

  // 报告
  $("#reportBox").innerHTML = state.report
    ? md(state.report)
    : (state.error
      ? '<div style="color:#ff9a9d">' + esc(state.error) + "</div>"
      : '<div class="plan-empty">公司干完活后，经理的验收报告会出现在这里。</div>');
}

async function assignGoal() {
  const goal = $("#goalInput").value.trim();
  if (!goal) return;
  $("#btnAssign").disabled = true;
  try {
    await api("/api/company/assign", { method: "POST", body: JSON.stringify({ goal }) });
    $("#goalInput").value = "";
    toast("已下达，经理开始拆解");
  } catch (e) {
    toast(e.message, true);
    $("#btnAssign").disabled = false;
  }
}

$("#btnAssign").addEventListener("click", assignGoal);
$("#goalInput").addEventListener("keydown", (e) => { if (e.key === "Enter") assignGoal(); });
$("#btnResetCompany").addEventListener("click", async () => {
  try { await api("/api/company/reset", { method: "POST", body: "{}" }); toast("已清空"); }
  catch (e) { toast(e.message, true); }
});

/* ------------------------------------------------------------ 插件 */

async function loadPlugins() {
  try {
    const [inst, mk] = await Promise.all([api("/api/plugins"), api("/api/market")]);
    renderPlugins(inst.items, mk.items);
  } catch (e) { toast(e.message, true); }
}

function renderPlugins(items, market) {
  const list = $("#pluginList");
  if (!items.length) {
    list.innerHTML = '<div class="plan-empty">还没装插件。下面市场里点一个就行。</div>';
  } else {
    list.innerHTML = items.map((p) => {
      const tools = (p.tools || []).map((t) => '<span class="tool">' + esc(t.name) + "</span>").join("");
      return '<div class="plugin">' +
        '<div class="top"><span class="nm">' + esc(p.name) + "</span>" +
        '<span class="tag ' + (p.running ? "on" : "off") + '">' + (p.running ? "运行中" : "未运行") + "</span>" +
        (p.enabled ? '<span class="tag">已启用</span>' : '<span class="tag off">已停用</span>') +
        "</div>" +
        '<div class="cmd">' + esc(p.command) + "</div>" +
        (tools ? '<div class="tools">' + tools + "</div>" : "") +
        (p.error ? '<div class="err">' + esc(p.error) + "</div>" : "") +
        '<div class="acts">' +
        '<button class="ghost" data-act="toggle" data-id="' + esc(p.id) + '" data-on="' + (p.enabled ? "1" : "0") + '">' +
        (p.enabled ? "停用" : "启用") + "</button>" +
        '<button class="ghost" data-act="del" data-id="' + esc(p.id) + '">卸载</button>' +
        "</div></div>";
    }).join("");
  }

  const mkEl = $("#marketList");
  const installedIds = new Set(items.map((p) => p.id));
  mkEl.innerHTML = market.map((m) => {
    const has = installedIds.has(m.id);
    return '<div class="plugin">' +
      '<div class="top"><span class="nm">' + esc(m.name) + "</span>" +
      (m.tags || []).map((t) => '<span class="tag">' + esc(t) + "</span>").join("") + "</div>" +
      '<div class="mini">' + esc(m.desc) + "</div>" +
      '<div class="cmd">' + esc(m.command) + "</div>" +
      '<div class="acts"><button class="primary" data-mk="' + esc(m.id) + '"' +
      (has ? " disabled" : "") + ">" + (has ? "已安装" : "安装") + "</button></div>" +
      "</div>";
  }).join("");

  $$('[data-act]').forEach((b) => b.addEventListener("click", async () => {
    const id = b.dataset.id;
    try {
      if (b.dataset.act === "toggle") {
        const d = await api("/api/plugins/toggle", {
          method: "POST", body: JSON.stringify({ id, enabled: b.dataset.on !== "1" }),
        });
        renderPlugins(d.items, market);
        loadStatus();
      } else {
        if (!confirm("卸载这个插件？")) return;
        const d = await api("/api/plugins/delete", { method: "POST", body: JSON.stringify({ id }) });
        renderPlugins(d.items, market);
        loadStatus();
      }
    } catch (e) { toast(e.message, true); }
  }));

  $$("[data-mk]").forEach((b) => b.addEventListener("click", async () => {
    const m = market.find((x) => x.id === b.dataset.mk);
    if (!m) return;
    b.disabled = true;
    b.textContent = "安装中…";
    try {
      await api("/api/plugins", {
        method: "POST",
        body: JSON.stringify({ id: m.id, name: m.name, command: m.command }),
      });
      toast("已安装 " + m.name + "，正在启动…");
      setTimeout(() => { loadPlugins(); loadStatus(); }, 2500);
    } catch (e) {
      toast(e.message, true);
      b.disabled = false;
      b.textContent = "安装";
    }
  }));
}

$("#btnRefreshPlugins").addEventListener("click", loadPlugins);
$("#btnCustomPlugin").addEventListener("click", async () => {
  const name = prompt("插件名字（随便起）：");
  if (!name) return;
  const command = prompt("启动命令，例如：\nnpx -y @modelcontextprotocol/server-memory");
  if (!command) return;
  try {
    await api("/api/plugins", { method: "POST", body: JSON.stringify({ name, command }) });
    toast("已添加，正在启动…");
    setTimeout(() => { loadPlugins(); loadStatus(); }, 2500);
  } catch (e) { toast(e.message, true); }
});

/* ------------------------------------------------------------ 设置 */

async function loadConfig() {
  try {
    const d = await api("/api/config");
    const c = d.config || {};
    S.cfg = c;
    $("#cfgBaseUrl").value = c.baseUrl || "";
    $("#cfgApiKey").value = c.apiKey || "";
    $("#cfgModel").value = c.model || "";
    $("#cfgManagerModel").value = c.managerModel || "";
    $("#cfgTemperature").value = c.temperature != null ? c.temperature : 0.7;
    $("#cfgMaxTokens").value = c.maxTokens || 4096;
    $("#cfgExtraHeaders").value = c.extraHeaders || "";
    $("#cfgWorkspace").value = c.workspace || "";
    $("#cfgAllowShell").checked = !!c.allowShell;
    $("#cfgLanAccess").checked = !!c.lanAccess;
    $("#cfgToken").value = c.token || "";
    $("#cfgPort").value = c.port || 8788;
  } catch (e) { toast(e.message, true); }
}

$("#btnSaveConfig").addEventListener("click", async () => {
  const patch = {
    baseUrl: $("#cfgBaseUrl").value.trim(),
    apiKey: $("#cfgApiKey").value.trim(),
    model: $("#cfgModel").value.trim(),
    managerModel: $("#cfgManagerModel").value.trim(),
    temperature: parseFloat($("#cfgTemperature").value) || 0.7,
    maxTokens: parseInt($("#cfgMaxTokens").value, 10) || 4096,
    extraHeaders: $("#cfgExtraHeaders").value,
    workspace: $("#cfgWorkspace").value.trim(),
    allowShell: $("#cfgAllowShell").checked,
    lanAccess: $("#cfgLanAccess").checked,
    token: $("#cfgToken").value.trim(),
    port: parseInt($("#cfgPort").value, 10) || 8788,
  };
  try {
    await api("/api/config", { method: "POST", body: JSON.stringify(patch) });
    toast("已保存");
    loadStatus();
  } catch (e) { toast(e.message, true); }
});

$("#btnFetchModels").addEventListener("click", async () => {
  $("#modelHint").textContent = "获取中…";
  try {
    const d = await api("/api/models", {
      method: "POST",
      body: JSON.stringify({
        baseUrl: $("#cfgBaseUrl").value.trim(),
        apiKey: $("#cfgApiKey").value.trim(),
        extraHeaders: $("#cfgExtraHeaders").value,
      }),
    });
    const sel = $("#modelBadge");
    sel.innerHTML = d.items.map((m) => '<option>' + esc(m) + "</option>").join("");
    $("#modelHint").textContent = "拿到 " + d.items.length + " 个模型";
  } catch (e) {
    $("#modelHint").textContent = e.message;
  }
});

/* ------------------------------------------------------------ 自定义 */

function empCard(e, i) {
  const dis = e.enabled === false ? " disabled" : "";
  return '<div class="emp-card' + dis + '" data-i="' + i + '">' +
    '<div class="emp-top">' +
    '<label>图标<input data-f="emoji" value="' + esc(e.emoji) + '" maxlength="4" /></label>' +
    '<label>名称<input data-f="name" value="' + esc(e.name) + '" /></label>' +
    '<label>职责短语<input data-f="role" value="' + esc(e.role) + '" /></label>' +
    '<label>颜色<input data-f="color" type="color" value="' + esc(e.color || "#4A6CFF") + '" /></label>' +
    "</div>" +
    '<div class="emp-mid">' +
    '<label>职责描述（给模型看的）<input data-f="desc" value="' + esc(e.desc) + '" /></label>' +
    '<label>模型（留空用默认）<input data-f="model" value="' + esc(e.model || "") + '" /></label>' +
    "</div>" +
    '<div class="emp-acts">' +
    '<label class="sw"><input type="checkbox" data-f="enabled"' +
    (e.enabled !== false ? " checked" : "") + " /> 启用</label>" +
    '<span class="emp-tag">' + (e.builtin ? "内置" : "自定义") + '</span>' +
    '<span class="emp-tag">id: ' + esc(e.id) + "</span>" +
    (e.id === "manager" ? '<span class="emp-tag">经理不参与派活</span>' : "") +
    '<span class="spacer"></span>' +
    (e.builtin ? "" : '<button class="emp-del" data-del="' + i + '">删除</button>') +
    "</div>" +
    '<label class="emp-prompt">专属提示词（留空用通用模板，支持 {name} {desc} {run}）' +
    '<textarea data-f="prompt" rows="2">' + esc(e.prompt || "") + "</textarea></label>" +
    "</div>";
}

function renderCustomize() {
  const c = S.cz;
  if (!c) return;
  $("#czMaxSteps").value = c.company.maxSteps;
  $("#czCompanyRounds").value = c.company.maxToolRounds;
  $("#czDelay").value = c.company.delayBetweenSteps;
  $("#czChatRounds").value = c.chat.maxToolRounds;
  $("#czChatPrompt").value = c.prompts.chat || "";
  $("#czManagerPrompt").value = c.prompts.manager || "";
  $("#czWorkerPrompt").value = c.prompts.worker || "";
  $("#czReviewPrompt").value = c.prompts.review || "";
  $("#empList").innerHTML = c.employees.map(empCard).join("");
  $$("[data-del]").forEach((b) => b.addEventListener("click", () => {
    collectCustomize();
    S.cz.employees.splice(+b.dataset.del, 1);
    renderCustomize();
  }));
}

function collectCustomize() {
  const c = S.cz;
  c.company.maxSteps = +$("#czMaxSteps").value || 5;
  c.company.maxToolRounds = +$("#czCompanyRounds").value || 4;
  c.company.delayBetweenSteps = parseFloat($("#czDelay").value) || 0;
  c.chat.maxToolRounds = +$("#czChatRounds").value || 8;
  c.prompts.chat = $("#czChatPrompt").value;
  c.prompts.manager = $("#czManagerPrompt").value;
  c.prompts.worker = $("#czWorkerPrompt").value;
  c.prompts.review = $("#czReviewPrompt").value;
  $$("#empList .emp-card").forEach((card) => {
    const e = c.employees[+card.dataset.i];
    if (!e) return;
    card.querySelectorAll("[data-f]").forEach((inp) => {
      const f = inp.dataset.f;
      if (f === "enabled") e.enabled = inp.checked;
      else if (f === "id") { if (!e.builtin) e.id = inp.value.trim() || e.id; }
      else e[f] = inp.value;
    });
  });
  return c;
}

async function loadCustomize() {
  try {
    const d = await api("/api/customize");
    S.cz = d.customize;
    S.czDefaults = d.defaults;
    renderCustomize();
  } catch (e) { toast(e.message, true); }
}

$("#btnSaveCustomize").addEventListener("click", async () => {
  const c = collectCustomize();
  try {
    const d = await api("/api/customize", {
      method: "POST",
      body: JSON.stringify({
        employees: c.employees, prompts: c.prompts, company: c.company, chat: c.chat,
      }),
    });
    S.cz = d.customize;
    renderCustomize();
    toast("已保存，下次派活就生效");
    refreshCompany();
  } catch (e) { toast(e.message, true); }
});

$("#btnAddEmp").addEventListener("click", () => {
  collectCustomize();
  S.cz.employees.push({
    id: "emp" + Date.now().toString(36).slice(-4),
    name: "新职位", role: "做什么", emoji: "🧑", color: "#4A6CFF",
    desc: "", prompt: "", model: "", enabled: true, builtin: false,
  });
  renderCustomize();
});

$("#btnResetPrompts").addEventListener("click", async () => {
  try {
    const d = await api("/api/customize/reset", {
      method: "POST", body: JSON.stringify({ section: "prompts" }),
    });
    S.cz = d.customize;
    renderCustomize();
    toast("提示词已恢复默认");
    refreshCompany();
  } catch (e) { toast(e.message, true); }
});

$("#btnResetAll").addEventListener("click", async () => {
  if (!confirm("把所有自定义恢复成默认？员工、提示词、参数都会重置。")) return;
  try {
    const d = await api("/api/customize/reset", {
      method: "POST", body: JSON.stringify({ section: "all" }),
    });
    S.cz = d.customize;
    renderCustomize();
    toast("已全部恢复默认");
    refreshCompany();
  } catch (e) { toast(e.message, true); }
});


/* ------------------------------------------------------------ 云端（手机连这台电脑） */

async function loadCloudStatus() {
  try {
    const j = await api("/api/cloud/status");
    S.cloud = j;
    renderCloud();
  } catch (e) { /* 云端接口不可用时静默 */ }
}

function renderCloud() {
  const c = S.cloud || {};
  const pill = $("#cloudState"), code = $("#cloudCode"), detail = $("#cloudDetail");
  const startBtn = $("#btnCloudStart"), stopBtn = $("#btnCloudStop"), refBtn = $("#btnCloudRefresh");
  if (!pill) return;
  if (!c.enabled) {
    pill.textContent = "未启动"; pill.className = "cloud-pill";
    if (code) code.textContent = c.pair_code || "------";
  } else if (c.paired) {
    pill.textContent = "已连接手机"; pill.className = "cloud-pill on";
    if (code) code.textContent = "已配对";
  } else {
    pill.textContent = "等待手机输入配对码"; pill.className = "cloud-pill wait";
    if (code) code.textContent = c.pair_code || "------";
  }
  if (startBtn) startBtn.style.display = c.enabled ? "none" : "";
  if (stopBtn) stopBtn.style.display = c.enabled ? "" : "none";
  if (refBtn) refBtn.style.display = (c.enabled && !c.paired) ? "" : "none";
  if (detail) {
    let t = "中继：" + (c.relay || "http://189.24.78.12");
    if (c.pc_id) t += " · 设备：" + c.name + "（" + c.pc_id.slice(0, 11) + "…）";
    if (c.last_error) t += " · 错误：" + c.last_error;
    detail.textContent = t;
  }
}

function openCloudPanel() {
  switchView("plugins");
  loadCloudStatus();
  setTimeout(() => {
    const el = $("#cloudCard");
    if (el) el.scrollIntoView({ behavior: "smooth", block: "start" });
  }, 220);
}

async function startCloud() {
  try {
    await api("/api/cloud/start", { method: "POST", body: JSON.stringify({}) });
    await loadCloudStatus();
    toast("云端已启动：把配对码填到手机「云端电脑」里");
    return true;
  } catch (e) {
    toast("启动云端失败：" + e.message, true);
    return false;
  }
}

async function stopCloud() {
  try {
    await api("/api/cloud/stop", { method: "POST", body: JSON.stringify({}) });
    await loadCloudStatus();
    toast("云端已停止");
  } catch (e) { toast("停止失败：" + e.message, true); }
}

async function refreshCloudCode() {
  try {
    await api("/api/cloud/refresh_code", { method: "POST", body: JSON.stringify({}) });
    await loadCloudStatus();
    toast("配对码已刷新，请填到手机里");
  } catch (e) { toast("刷新失败：" + e.message, true); }
}

$("#btnCloudTop")?.addEventListener("click", async () => {
  const c = S.cloud || {};
  if (!c.enabled) {
    const ok = await startCloud();
    if (!ok) return;
  }
  openCloudPanel();
});
$("#btnCloudStart")?.addEventListener("click", startCloud);
$("#btnCloudStop")?.addEventListener("click", stopCloud);
$("#btnCloudRefresh")?.addEventListener("click", refreshCloudCode);

/* ------------------------------------------------------------ 启动 */

(function boot() {
  renderHistory();
  bindChips();
  loadStatus();
  if (!location.search.includes("nosse")) connectEvents();
  refreshCompany();
  const h = location.hash.replace("#", "");
  if (h && document.getElementById("view-" + h)) switchView(h);
  window.addEventListener("hashchange", () => {
    const v = location.hash.replace("#", "");
    if (v && document.getElementById("view-" + v) && v !== S.view) switchView(v);
  });
  setInterval(loadStatus, 15000);
  loadCloudStatus();
  setInterval(loadCloudStatus, 5000);
})();
