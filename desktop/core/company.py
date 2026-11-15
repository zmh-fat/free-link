# -*- coding: utf-8 -*-
"""虚拟 AI 公司：经理拆目标 → 派活 → 员工真的干活（真调模型、真写文件）→ 经理验收。

所有状态变化都会通过 publish() 推给前端，前端只负责把这个状态画成 2D 办公室。
"""
import json
import os
import threading
import time
import traceback

from . import config, customize, llm
from .agent import run_agent


class Company:

    def __init__(self, publish, plugins=None):
        self.publish = publish
        self.plugins = plugins
        self.lock = threading.Lock()
        self.thread = None
        self.state = config.load_company() or self._blank()
        self._normalize()

    # ------------------------------------------------------------------ 状态

    def _blank(self):
        return {
            "runId": "",
            "goal": "",
            "status": "idle",          # idle / planning / working / reviewing / done / error
            "phase": "空闲",
            "plan": [],
            "currentStep": -1,
            "employees": {e["id"]: {"status": "idle", "bubble": "", "done": 0, "total": 0}
                          for e in customize.employees()},
            "log": [],
            "artifacts": [],
            "report": "",
            "startedAt": 0,
            "finishedAt": 0,
            "error": "",
        }

    def _normalize(self):
        base = self._blank()
        base.update(self.state or {})
        for e in customize.employees():
            base["employees"].setdefault(e["id"], {"status": "idle", "bubble": "", "done": 0, "total": 0})
        self.state = base

    def snapshot(self):
        with self.lock:
            data = json.loads(json.dumps(self.state, ensure_ascii=False))
        data["roster"] = customize.employees()
        data["busy"] = self.thread is not None and self.thread.is_alive()
        return data

    def _emit(self):
        config.save_company(self.state)
        self.publish({"type": "company", "state": self.snapshot()})

    def _log(self, who, text):
        with self.lock:
            self.state["log"].append({"t": int(time.time() * 1000), "who": who, "text": text})
            self.state["log"] = self.state["log"][-200:]
        self._emit()

    def _set_emp(self, eid, **kwargs):
        with self.lock:
            self.state["employees"].setdefault(eid, {"status": "idle", "bubble": "", "done": 0, "total": 0})
            self.state["employees"][eid].update(kwargs)

    # ------------------------------------------------------------------ 对外

    def assign(self, goal):
        goal = (goal or "").strip()
        if not goal:
            raise ValueError("目标不能为空")
        if self.thread and self.thread.is_alive():
            raise RuntimeError("上一单还在做，等它结束")
        cfg = config.load_config()
        if not (cfg.get("baseUrl") and cfg.get("model")):
            raise RuntimeError("还没配置模型接口（设置里填 Base URL 和模型名）")
        self.thread = threading.Thread(target=self._run, args=(goal,), daemon=True)
        self.thread.start()

    def reset(self):
        if self.thread and self.thread.is_alive():
            raise RuntimeError("还在跑，稍后再清空")
        with self.lock:
            self.state = self._blank()
        self._emit()

    # ------------------------------------------------------------------ 主流程

    def _run(self, goal):
        run_id = time.strftime("%m%d-%H%M%S")
        cfg = config.load_config()
        model_mgr = (cfg.get("managerModel") or "").strip() or cfg.get("model")

        with self.lock:
            self.state.update({
                "runId": run_id,
                "goal": goal,
                "status": "planning",
                "phase": "经理正在拆解目标",
                "plan": [],
                "currentStep": -1,
                "log": [],
                "artifacts": [],
                "report": "",
                "error": "",
                "startedAt": int(time.time() * 1000),
                "finishedAt": 0,
            })
            for e in customize.employees():
                self.state["employees"][e["id"]] = {
                    "status": "idle", "bubble": "", "done": 0, "total": 0
                }
        self._set_emp("manager", status="thinking", bubble="正在拆解目标…")
        self._log("manager", "收到目标：%s" % goal)
        self._emit()

        try:
            plan = self._make_plan(cfg, model_mgr, goal)
            with self.lock:
                self.state["plan"] = plan
                self.state["status"] = "working"
                self.state["phase"] = "团队开始干活"
            counts = {}
            for step in plan:
                counts[step["assignee"]] = counts.get(step["assignee"], 0) + 1
            for eid, n in counts.items():
                self._set_emp(eid, total=n, status="idle")
            self._set_emp("manager", status="working", bubble="盯着进度…")
            self._log("manager", "拆成 %d 步：%s" % (
                len(plan), "、".join(s["title"] for s in plan)))
            self._emit()

            outputs = []
            for i, step in enumerate(plan):
                with self.lock:
                    self.state["currentStep"] = i
                self._run_step(cfg, run_id, goal, i, step, outputs)

            with self.lock:
                self.state["status"] = "reviewing"
                self.state["phase"] = "经理正在验收"
            self._set_emp("manager", status="thinking", bubble="正在验收…")
            self._emit()

            report = self._review(cfg, model_mgr, outputs)
            run_dir = os.path.join(config.workspace_dir(), "company", run_id)
            os.makedirs(run_dir, exist_ok=True)
            report_path = os.path.join(run_dir, "report.md")
            with open(report_path, "w", encoding="utf-8") as f:
                f.write("# %s\n\n%s\n" % (goal, report))

            with self.lock:
                self.state["report"] = report
                self.state["status"] = "done"
                self.state["phase"] = "已完成"
                self.state["finishedAt"] = int(time.time() * 1000)
                self.state["artifacts"].append({"name": "report.md", "path": "company/%s/report.md" % run_id})
            self._set_emp("manager", status="idle", bubble="验收完成", done=1, total=1)
            self._log("manager", "验收完成，报告已写入 company/%s/report.md" % run_id)
            self._emit()

        except Exception as e:
            with self.lock:
                self.state["status"] = "error"
                self.state["phase"] = "出错了"
                self.state["error"] = "%s: %s" % (type(e).__name__, e)
                self.state["finishedAt"] = int(time.time() * 1000)
            for e in customize.employees():
                self._set_emp(e["id"], status="idle", bubble="")
            self._log("manager", "出错：%s" % e)
            traceback.print_exc()
            self._emit()

    # ------------------------------------------------------------------ 分步

    def _make_plan(self, cfg, model, goal):
        staff = customize.workers()
        if not staff:
            raise RuntimeError("没有可用员工：去「自定义」里启用至少一个职位")
        worker_ids = [e["id"] for e in staff]
        roster = "\n".join(
            "- %s（id=%s）：%s" % (e["name"], e["id"], e["desc"])
            for e in staff
        )
        sys = customize.fill(customize.prompts()["manager"], roster=roster, ids="/".join(worker_ids))
        res = llm.chat_once(cfg, [
            {"role": "system", "content": sys},
            {"role": "user", "content": "目标：" + goal},
        ], model=model)
        text = (res.get("content") or "").strip()
        data = _extract_json(text)
        if not data or not isinstance(data.get("plan"), list) or not data["plan"]:
            raise RuntimeError("经理没给出可用的计划：%s" % text[:200])
        max_steps = int(customize.company_params().get("maxSteps", 5) or 5)
        plan = []
        for i, s in enumerate(data["plan"][:max_steps]):
            who = str(s.get("assignee") or "").strip()
            if who not in worker_ids:
                who = worker_ids[i % len(worker_ids)]
            plan.append({
                "idx": i + 1,
                "assignee": who,
                "title": str(s.get("title") or ("第 %d 步" % (i + 1)))[:40],
                "detail": str(s.get("detail") or "")[:400],
            })
        return plan

    def _run_step(self, cfg, run_id, goal, idx, step, outputs):
        eid = step["assignee"]
        emp = next((e for e in customize.employees() if e["id"] == eid), None)
        if emp is None:
            return

        self._set_emp(eid, status="working", bubble=step["title"])
        self._log(eid, "开始：%s" % step["title"])
        self._emit()

        context = "\n\n".join(
            "【%s · %s】\n%s" % (o["role"], o["title"], o["text"][:1200])
            for o in outputs[-3:]
        ) or "（还没有前序产出）"

        worker_tpl = (emp.get("prompt") or "").strip() or customize.prompts()["worker"]
        system = customize.fill(
            worker_tpl, name=emp["name"], desc=emp["desc"], run=run_id
        )
        user = "公司目标：%s\n\n经理交给你的任务：%s\n补充说明：%s\n\n前序同事的产出：\n%s\n\n请开始。" % (
            goal, step["title"], step["detail"], context)

        from .agent import build_toolset
        schemas, impl = build_toolset(self._plugins())
        text, transcript = run_agent(
            cfg,
            [{"role": "system", "content": system}, {"role": "user", "content": user}],
            schemas, impl, model=emp.get("model") or cfg.get("model"), max_rounds=customize.company_params().get("maxToolRounds", 4),
        )

        run_dir = os.path.join(config.workspace_dir(), "company", run_id)
        os.makedirs(run_dir, exist_ok=True)
        fname = "%02d-%s-%s.md" % (idx + 1, eid, _slug(step["title"]))
        fpath = os.path.join(run_dir, fname)
        with open(fpath, "w", encoding="utf-8") as f:
            f.write("# %s\n\n> %s · %s\n\n%s\n" % (
                step["title"], emp["name"], emp["role"], text))
        rel = "company/%s/%s" % (run_id, fname)

        outputs.append({
            "who": eid, "name": emp["name"], "role": emp["role"],
            "title": step["title"], "text": text, "path": rel,
        })
        with self.lock:
            emp_state = self.state["employees"].get(eid) or {}
            done = int(emp_state.get("done") or 0) + 1
            self.state["artifacts"].append({"name": fname, "path": rel})
        self._set_emp(eid, status="done", bubble="完成", done=done)
        self._log(eid, "完成：%s → %s" % (step["title"], rel))
        self._emit()

        # 干完之后稍微歇一下，让 2D 界面上能看清"完成"状态
        time.sleep(float(customize.company_params().get("delayBetweenSteps", 0.6)))

    def _review(self, cfg, model, outputs):
        body = "\n\n".join(
            "### %s（%s）— %s\n%s" % (o["name"], o["role"], o["title"], o["text"][:2500])
            for o in outputs
        ) or "（没有任何产出）"
        res = llm.chat_once(cfg, [
            {"role": "system", "content": customize.fill(customize.prompts()["review"], outputs=body)},
            {"role": "user", "content": "请出验收报告。"},
        ], model=model)
        return (res.get("content") or "").strip() or "（经理没有给出报告）"

    # ------------------------------------------------------------------ 依赖

    def _plugins(self):
        return self.plugins or _NoPlugins()


class _NoPlugins:
    def schemas(self):
        return []

    def call(self, name, args):
        raise RuntimeError("没有可用的插件")


def _slug(s):
    out = "".join(ch for ch in (s or "") if ch.isalnum() or ch in "-_")
    return (out or "task")[:20]


def _extract_json(text):
    """从模型输出里抠出第一个 JSON 对象。"""
    if not text:
        return None
    t = text.strip()
    if t.startswith("```"):
        t = t.split("```")[1] if "```" in t[3:] else t
        t = t.lstrip("json").strip()
    start = t.find("{")
    if start < 0:
        return None
    depth = 0
    for i in range(start, len(t)):
        if t[i] == "{":
            depth += 1
        elif t[i] == "}":
            depth -= 1
            if depth == 0:
                try:
                    return json.loads(t[start:i + 1])
                except Exception:
                    return None
    return None
