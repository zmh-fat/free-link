/* Ocean · 简约反重力 —— 前端逻辑 */
const $ = (s, r = document) => r.querySelector(s);
const $$ = (s, r = document) => Array.from(r.querySelectorAll(s));

const S = {
  view: "chat",
  messages: [],
  busy: false,
  cfg: null,
  cloud: null,
  plugins: [],
  market: [],
  appVersion: "",
  name: "Ocean",
  threadSeen: new Set(),
  threadAfter: 0,
  threadInit: false,
  queue: [],
};

function esc(v) {
  return String(v == null ? "" : v)
    .replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;").replace(/'/g, "&#39;");
}

async function api(path, opt = {}) {
  const init = { method: opt.method || "GET", headers: {} };
  if (opt.body !== undefined) {
    init.headers["Content-Type"] = "application/json";
    init.body = typeof opt.body === "string" ? opt.body : JSON.stringify(opt.body);
  }
  let r;
  try {
    r = await fetch(path, init);
  } catch (e) {
    throw new Error("连不上本机服务（Ocean 没启动？）");
  }
  let j = null;
  const text = await r.text();
  try { j = JSON.parse(text); } catch (e) { /* ignore */ }
  if (!r.ok) {
    const msg = (j && (j.error || j.detail)) || ("HTTP " + r.status);
    throw new Error(msg);
  }
  return j || {};
}

let toastTimer = null;
function toast(msg, ms = 2600) {
  const el = $("#toast");
  el.textContent = msg;
  el.classList.add("show");
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => el.classList.remove("show"), ms);
}

/* ------------------------------------------------------------ 视图切换 */
function switchView(v) {
  S.view = v;
  $$(".navbtn").forEach(b => b.classList.toggle("active", b.dataset.view === v));
  $$(".view").forEach(x => x.classList.toggle("active", x.id === "view-" + v));
  if (v === "phone" || v === "tools") loadCloud();
  if (v === "tools") loadPlugins();
  if (v === "settings") loadConfig();
}

/* ------------------------------------------------------------ 首屏动画 / 背景星尘 */
function initDust() {
  const cv = $("#dust");
  if (!cv) return;
  const ctx = cv.getContext("2d");
  let W = 0, H = 0, dpr = Math.min(2, window.devicePixelRatio || 1);
  let stars = [];
  function resize() {
    W = window.innerWidth; H = window.innerHeight;
    cv.width = W * dpr; cv.height = H * dpr;
    cv.style.width = W + "px"; cv.style.height = H + "px";
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    const n = Math.max(46, Math.min(110, Math.round(W * H / 16000)));
    stars = Array.from({ length: n }, () => ({
      x: Math.random() * W,
      y: Math.random() * H,
      r: 0.35 + Math.random() * 1.5,
      vy: 0.03 + Math.random() * 0.2,
      vx: (Math.random() - .5) * 0.07,
      a: 0.18 + Math.random() * 0.55,
      ph: Math.random() * Math.PI * 2,
      warm: Math.random() > .82,
    }));
  }
  function draw(t) {
    ctx.clearRect(0, 0, W, H);
    for (const s of stars) {
      s.y -= s.vy;
      s.x += s.vx + Math.sin(t * 0.0004 + s.ph) * 0.12;
      if (s.y < -6) { s.y = H + 6; s.x = Math.random() * W; }
      if (s.x < -6) s.x = W + 6;
      if (s.x > W + 6) s.x = -6;
      const alpha = s.a * (0.55 + 0.45 * Math.sin(t * 0.001 + s.ph));
      ctx.beginPath();
      ctx.fillStyle = s.warm ? `rgba(255,180,235,${alpha})` : `rgba(180,205,255,${alpha})`;
      ctx.arc(s.x, s.y, s.r, 0, Math.PI * 2);
      ctx.fill();
    }
    requestAnimationFrame(draw);
  }
  resize();
  window.addEventListener("resize", resize);
  requestAnimationFrame(draw);
}

function initParallax() {
  const orb = $("#orbWrap");
  const copy = $(".hero-copy");
  window.addEventListener("mousemove", (e) => {
    const nx = e.clientX / window.innerWidth - .5;
    const ny = e.clientY / window.innerHeight - .5;
    if (orb) orb.style.transform = `translate3d(${nx * 14}px, ${ny * 10}px, 0)`;
    if (copy) copy.style.transform = `translate3d(${nx * -6}px, ${ny * -4}px, 0)`;
  });
}

/* ------------------------------------------------------------ 对话 */
function updateSend() {
  const btn = $("#send");
  if (btn) btn.disabled = S.busy;
}

function scrollBottom(smooth = true) {
  const sc = $("#chatScroll");
  if (!sc) return;
  requestAnimationFrame(() => {
    sc.scrollTo({ top: sc.scrollHeight, behavior: smooth ? "smooth" : "auto" });
  });
}

function addMsg(m) {
  const wrap = document.createElement("div");
  wrap.className = "msg " + (m.role === "user" ? "user" : "ai");
  const bub = document.createElement("div");
  bub.className = "bubble";
  bub.textContent = m.text || "";
  wrap.appendChild(bub);
  if (m.cards && m.cards.length) {
    const imgs = document.createElement("div");
    imgs.className = "imgs";
    for (const c of m.cards) {
      if (c.type !== "image" || !c.url) continue;
      const img = document.createElement("img");
      img.src = c.url;
      img.alt = "电脑截图";
      img.loading = "lazy";
      imgs.appendChild(img);
    }
    if (imgs.children.length) wrap.appendChild(imgs);
  }
  if (m.meta) {
    const meta = document.createElement("div");
    meta.className = "meta";
    meta.textContent = m.meta;
    wrap.appendChild(meta);
  }
  $("#msgs").appendChild(wrap);
  S.messages.push(m);
  return wrap;
}

function buildMeta(j) {
  const parts = [];
  const steps = (j.steps || []).length;
  if (steps) parts.push("执行了 " + steps + " 个动作");
  if (j.model) parts.push(j.model);
  if (j.elapsed != null) parts.push(j.elapsed + "s");
  return parts.join(" · ");
}

async function sendText(raw) {
  const text = String(raw == null ? "" : raw).trim();
  if (!text) return;
  if (S.busy) {
    S.queue.push(text);
    toast("上一条还在做，已排队 " + S.queue.length + " 条，做完自动发");
    return;
  }
  const input = $("#input");
  if (input) input.value = "";
  autoGrow();
  S.busy = true; updateSend();
  const chat = $("#view-chat");
  chat.classList.add("chatting");
  addMsg({ role: "user", text });
  scrollBottom();

  const think = document.createElement("div");
  think.className = "msg ai";
  think.innerHTML = '<div class="thinking"><span class="mini-orb"></span>正在想<span class="dots"><i></i><i></i><i></i></span></div>';
  $("#msgs").appendChild(think);
  scrollBottom();

  try {
    const j = await api("/api/app/chat", { method: "POST", body: { text } });
    think.remove();
    for (const tid of (j.thread_ids || [])) S.threadSeen.add(String(tid));
    addMsg({ role: "ai", text: j.reply || "好了。", cards: j.cards || [], meta: buildMeta(j) });
    if (!j.ok) toast("这次没做成：" + (j.reply || ""));
  } catch (e) {
    think.remove();
    addMsg({ role: "ai", text: "没做成：" + e.message });
    toast("出错了：" + e.message);
  } finally {
    S.busy = false; updateSend(); scrollBottom();
    if (S.queue.length) {
      const next = S.queue.shift();
      setTimeout(() => sendText(next), 120);
    }
  }
}

/* ------------------------------------------------------------ 电脑 ↔ 手机 消息同步 */
function threadMeta(e) {
  if (e.role === "user") return e.source === "phone" ? "来自手机" : "";
  const who = e.source === "phone" ? "手机" : "电脑";
  return who + (e.meta ? " · " + e.meta : "");
}

function appendThreadEntries(entries) {
  let added = 0;
  for (const e of entries || []) {
    const id = String(e.id);
    if (!id || S.threadSeen.has(id)) continue;
    S.threadSeen.add(id);
    if (e.role === "user") {
      if (!e.text) continue;
      addMsg({ role: "user", text: e.text, meta: threadMeta(e) });
    } else {
      if (!e.text) continue;
      addMsg({ role: "ai", text: e.text, cards: [], meta: threadMeta(e) });
    }
    added++;
    S.threadAfter = Math.max(S.threadAfter, Number(e.id) || 0);
  }
  if (added) {
    const chat = $("#view-chat");
    if (chat) chat.classList.add("chatting");
    scrollBottom();
  }
  return added;
}

async function loadThreadInitial() {
  try {
    const j = await api("/api/app/thread?limit=60");
    appendThreadEntries(j.entries || []);
    const last = Number(j.last || 0);
    if (last > S.threadAfter) S.threadAfter = last;
  } catch (e) { /* 手机连接没开时静默 */ }
  S.threadInit = true;
}

async function pollThread() {
  if (!S.threadInit) return;
  try {
    const j = await api("/api/app/thread?after=" + S.threadAfter + "&limit=40");
    appendThreadEntries(j.entries || []);
    const last = Number(j.last || 0);
    if (last > S.threadAfter) S.threadAfter = last;
  } catch (e) { /* 静默 */ }
}

function autoGrow() {
  const el = $("#input");
  if (!el) return;
  el.style.height = "auto";
  el.style.height = Math.min(150, el.scrollHeight) + "px";
}

function initChat() {
  const input = $("#input");
  if (input) {
    input.addEventListener("input", autoGrow);
    input.addEventListener("keydown", (e) => {
      if (e.key === "Enter" && !e.shiftKey && !e.isComposing) {
        e.preventDefault();
        sendText(input.value);
      }
    });
  }
  $("#send")?.addEventListener("click", () => sendText(input ? input.value : ""));
  $$(".chips [data-prompt]").forEach(btn => {
    btn.addEventListener("click", () => sendText(btn.dataset.prompt));
  });
}

/* ------------------------------------------------------------ 手机连接 */
function cloudState() {
  const c = S.cloud || {};
  if (!c.enabled) return { key: "off", label: "未启动", pill: "未启动" };
  if (c.paired) return { key: "on", label: "已连接手机", pill: "已连接" };
  return { key: "wait", label: "等待配对", pill: "等待配对" };
}

function dotClass(key) {
  return "dot " + ({ on: "on", wait: "wait", off: "off", err: "err" }[key] || "off");
}

function renderCloud() {
  const c = S.cloud || {};
  const st = cloudState();
  const pillDot = $("#pillDot"), pillText = $("#pillText");
  if (pillDot) pillDot.className = dotClass(st.key);
  if (pillText) pillText.textContent = st.key === "on" ? "手机已连接" : (st.key === "wait" ? "等待配对" : "手机未连接");
  const railDot = $("#railDot");
  if (railDot) railDot.className = dotClass(st.key);

  const pState = $("#phonePillState"), state = $("#phoneState");
  if (pState) { pState.textContent = st.pill; pState.className = "pill " + (st.key === "on" ? "on" : (st.key === "wait" ? "wait" : "")); }
  if (state) { state.textContent = st.pill; state.className = "pill " + (st.key === "on" ? "on" : (st.key === "wait" ? "wait" : "")); }
  const name = $("#phoneName");
  if (name) name.textContent = c.name || "家里的电脑";
  const code = $("#pairCode");
  if (code) { code.textContent = c.paired ? "已配对" : (c.pair_code || "------"); code.className = "code" + (c.paired ? " paired" : ""); }
  const hint = $("#pairHint");
  if (hint) hint.textContent = c.paired ? "已绑定手机，无需再输入配对码" : (c.enabled ? "在手机 App 的「Ocean 云端」里输入这 6 位数字" : "点「启动连接」后生成配对码");
  const detail = $("#phoneDetail");
  if (detail) {
    let t = "中继：" + (c.relay || "http://189.24.78.12");
    if (c.pc_id) t += " · 设备：" + (c.name || "电脑") + "（" + c.pc_id.slice(0, 11) + "…）";
    if (c.last_error) t += " · 错误：" + c.last_error;
    detail.textContent = t;
  }
  const start = $("#btnCloudStart"), stop = $("#btnCloudStop"), ref = $("#btnCloudRefresh");
  if (start) start.style.display = c.enabled ? "none" : "";
  if (stop) stop.style.display = c.enabled ? "" : "none";
  if (ref) ref.style.display = (c.enabled && !c.paired) ? "" : "none";

  const miniDot = $("#miniDot"), miniText = $("#miniText");
  if (miniDot) miniDot.className = dotClass(st.key);
  if (miniText) {
    miniText.textContent = st.key === "on"
      ? "已连接手机 · 可远程截屏 / 看文件 / 跑命令"
      : (st.key === "wait" ? "等待手机输入配对码：" + (c.pair_code || "------") : "用手机 App「Ocean 云端」远程连这台电脑");
  }
}

async function loadCloud() {
  try {
    S.cloud = await api("/api/cloud/status");
    renderCloud();
  } catch (e) { /* 静默 */ }
}

async function cloudAction(action) {
  try {
    if (action === "start") await api("/api/cloud/start", { method: "POST", body: {} });
    else if (action === "stop") await api("/api/cloud/stop", { method: "POST", body: {} });
    else if (action === "refresh") await api("/api/cloud/refresh_code", { method: "POST", body: {} });
    await loadCloud();
    if (action === "start") {
      const c = S.cloud || {};
      toast(c.paired ? "手机连接已开启" : "已开启，把配对码 " + (c.pair_code || "") + " 填到手机里");
    } else if (action === "refresh") toast("配对码已刷新");
    else toast("已停止手机连接");
  } catch (e) {
    toast("操作失败：" + e.message);
  }
}

function initCloudUi() {
  $("#phonePill")?.addEventListener("click", () => switchView("phone"));
  $("#miniGo")?.addEventListener("click", () => switchView("phone"));
  $("#btnCloudStart")?.addEventListener("click", () => cloudAction("start"));
  $("#btnCloudStop")?.addEventListener("click", () => cloudAction("stop"));
  $("#btnCloudRefresh")?.addEventListener("click", () => cloudAction("refresh"));
}

/* ------------------------------------------------------------ 能力 / 插件 */
function renderPlugins() {
  const installed = $("#installedList"), market = $("#marketList");
  if (!installed || !market) return;
  const countEl = $("#pluginCount");
  if (countEl) countEl.textContent = (S.plugins.length || 0) + " 已装 · " + (S.market.length || 0) + " 可装";

  installed.innerHTML = "";
  if (!S.plugins.length) {
    installed.innerHTML = '<div class="empty">还没有装插件。下面挑一个装上，AI 就多一种能力。</div>';
  }
  for (const p of S.plugins) {
    const card = document.createElement("div");
    card.className = "card";
    const tools = (p.tools || []).slice(0, 4).map(t => `<span>${esc(t.name || t.function?.name || t)}</span>`).join("");
    const running = p.running || p.enabled;
    card.innerHTML = `
      <div class="card-head"><b>${esc(p.name || p.id)}</b><span class="badge ${running ? "" : "off"}">${running ? "运行中" : "已停用"}</span></div>
      <p class="card-desc">${esc(p.command || p.id || "")}</p>
      <div class="tool-tags">${tools || "<span>（暂无工具）</span>"}</div>
      <div class="card-actions">
        <button class="btn ghost" data-toggle="${esc(p.id)}">${running ? "停用" : "启用"}</button>
        <button class="btn ghost" data-del="${esc(p.id)}">卸载</button>
      </div>`;
    installed.appendChild(card);
  }
  installed.querySelectorAll("[data-toggle]").forEach(b => {
    b.addEventListener("click", async () => {
      const p = S.plugins.find(x => x.id === b.dataset.toggle);
      if (!p) return;
      b.disabled = true;
      try {
        await api("/api/plugins/toggle", { method: "POST", body: { id: p.id, enabled: !(p.enabled || p.running) } });
        await loadPlugins();
      } catch (e) { toast("操作失败：" + e.message); b.disabled = false; }
    });
  });
  installed.querySelectorAll("[data-del]").forEach(b => {
    b.addEventListener("click", async () => {
      b.disabled = true;
      try {
        await api("/api/plugins/delete", { method: "POST", body: { id: b.dataset.del } });
        toast("已卸载");
        await loadPlugins();
      } catch (e) { toast("卸载失败：" + e.message); b.disabled = false; }
    });
  });

  market.innerHTML = "";
  if (!S.market.length) market.innerHTML = '<div class="empty">市场暂时没有可装的东西。</div>';
  for (const it of S.market) {
    const isIn = S.plugins.some(p => p.id === it.id || p.name === it.name);
    const card = document.createElement("div");
    card.className = "card";
    const tags = (it.tags || []).map(t => `<span>${esc(t)}</span>`).join("");
    card.innerHTML = `
      <div class="card-head"><b>${esc(it.name || it.id)}</b>${tags ? '<span class="mini">' + tags + '</span>' : ""}</div>
      <p class="card-desc">${esc(it.desc || "")}</p>
      <div class="card-actions">
        <button class="btn ${isIn ? "ghost" : "primary"}" data-install="${esc(it.id || it.name)}" ${isIn ? "disabled" : ""}>${isIn ? "已安装" : "安装"}</button>
      </div>`;
    market.appendChild(card);
  }
  market.querySelectorAll("[data-install]").forEach(b => {
    b.addEventListener("click", async () => {
      const it = S.market.find(x => (x.id || x.name) === b.dataset.install);
      if (!it) return;
      b.disabled = true; b.textContent = "安装中…";
      try {
        await api("/api/plugins", { method: "POST", body: { name: it.name, command: it.command, id: it.id } });
        toast("已安装「" + it.name + "」");
        await loadPlugins();
      } catch (e) {
        toast("安装失败：" + e.message);
        b.disabled = false; b.textContent = "安装";
      }
    });
  });
}

async function loadPlugins() {
  try {
    const [p, m] = await Promise.all([api("/api/plugins"), api("/api/market")]);
    S.plugins = p.items || [];
    S.market = m.items || [];
    renderPlugins();
  } catch (e) { /* 静默 */ }
}

/* ------------------------------------------------------------ 设置 */
async function loadConfig() {
  try {
    const info = await api("/api/app/config");
    const c = info.config || {};
    S.cfg = c;
    S.appVersion = info.version || "";
    $("#setBase").value = c.base_url || "";
    $("#setModel").value = c.model || "";
    $("#setKey").value = "";
    $("#setKey").placeholder = c.has_key ? ("已配置：" + (c.key_hint || "••••••")) + " · 留空不修改" : "填入 API Key";
    $("#setShell").checked = !!c.allow_shell;
    $("#setWorkspace").textContent = c.workspace || "—";
    $("#setVersion").textContent = (info.name || "Ocean") + " v" + (info.version || "—");
    $("#appVersion").textContent = "v" + (info.version || "—");
    $("#modelHint").textContent = c.model || "未配置模型";
  } catch (e) { /* 静默 */ }
}

function initSettings() {
  $("#btnSaveSet")?.addEventListener("click", async () => {
    const btn = $("#btnSaveSet");
    const body = {
      base_url: $("#setBase").value.trim(),
      model: $("#setModel").value.trim(),
      allow_shell: $("#setShell").checked,
    };
    const key = $("#setKey").value.trim();
    if (key) body.key = key;
    btn.disabled = true; btn.textContent = "保存中…";
    try {
      await api("/api/app/config", { method: "POST", body });
      toast("设置已保存");
      await loadConfig();
    } catch (e) {
      toast("保存失败：" + e.message);
    } finally {
      btn.disabled = false; btn.textContent = "保存设置";
    }
  });
}

/* ------------------------------------------------------------ 原生窗口（pywebview） */
function initWindow() {
  const mark = () => document.body.classList.add("has-py");
  window.addEventListener("pywebviewready", mark);
  setTimeout(() => { if (window.pywebview) mark(); }, 900);

  const py = () => (window.pywebview && window.pywebview.api) || null;
  $("#winMin")?.addEventListener("click", () => { const p = py(); if (p && p.win_min) p.win_min(); });
  $("#winClose")?.addEventListener("click", () => { const p = py(); if (p && p.win_close) p.win_close(); });

  // 窗口拖拽交给 pywebview 原生 easy_drag（frameless 下整个窗口可拖）；这里只留自定义按钮。
}

/* ------------------------------------------------------------ 启动 */
( function boot() {
  $$(".navbtn").forEach(b => b.addEventListener("click", () => switchView(b.dataset.view)));
  initChat();
  initCloudUi();
  initSettings();
  initWindow();
  initDust();
  initParallax();
  loadConfig();
  loadCloud();
  loadPlugins();
  setInterval(loadCloud, 5000);
  loadThreadInitial();
  setInterval(pollThread, 3000);
  const h = location.hash.replace("#", "");
  if (h && document.getElementById("view-" + h)) switchView(h);
  const q = new URLSearchParams(location.search).get("q");
  if (q) setTimeout(() => sendText(q), 700);
  window.addEventListener("hashchange", () => {
    const v = location.hash.replace("#", "");
    if (v && document.getElementById("view-" + v)) switchView(v);
  });
})();
