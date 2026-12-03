#!/usr/bin/env node
/**
 * A2 · 生成层消融对比实验
 * ---------------------------------------------------------------------------
 * 目的：用同一套病例、同一套核验口径，比较四种"配餐生成"策略的客观指标。
 *
 *   A 无约束基线（代理）  ：不看风险等级，直接按"家常菜"选食与份量，不优化不核验
 *   B 规则轮换（改造前）  ：白名单 + 结构模板 + 按热量反推份量
 *   C 规则 + 坐标下降优化 ：白名单 + 结构模板 + MealOptimizer（当前默认通路）
 *   D LLM 约束生成 + 核验 ：需配置模型（见文末），未配置时该列显示 n/a
 *
 * 指标：营养达标率、整例全达标率、低GI合格率、硬约束违反率、食物多样性、
 *       生成耗时、可复现性（同输入两次结果一致率）。
 *
 * 用法：
 *   node experiments/ablation.js
 *   node experiments/ablation.js --out experiments/results
 *   DIADIET_LLM_ENDPOINT=http://127.0.0.1:8000/v1/chat/completions \
 *   DIADIET_LLM_KEY=sk-xxx DIADIET_LLM_MODEL=gpt-4o-mini \
 *   node experiments/ablation.js --llm=http
 * ---------------------------------------------------------------------------
 * 重要声明：A 组是"无约束"行为的代理基线，用于量化约束层的贡献，
 * 不是大模型输出。D 组只有在显式配置 endpoint 时才会运行，否则该列为 n/a，
 * 脚本绝不伪造模型结果。
 */
"use strict";

const fs = require("fs");
const path = require("path");
const { loadLogic } = require("../lib/load-logic");

const ROOT = path.resolve(__dirname, "..");

/* ---------- 1. 逻辑层来自共享加载器（与 tests/ 用同一份，避免多份副本漂移） ---------- */

/* ---------- 2. 20 个合成病例（覆盖风险分级、体型、性别、合并症） ---------- */
function buildCases() {
  const base = [
    { sex: "male", age: 45, h: 170, w: 85, act: "light", fpg: 7.4, ogtt: 12.0, a1c: 7.1, waist: 96, purine: true, tag: "高风险+肥胖+限嘌呤" },
    { sex: "male", age: 52, h: 172, w: 78, act: "sedentary", fpg: 7.2, ogtt: null, a1c: 6.8, waist: 94, purine: false, tag: "高风险/久坐" },
    { sex: "female", age: 58, h: 155, w: 70, act: "sedentary", fpg: 6.4, ogtt: 9.0, a1c: 6.2, waist: 88, purine: false, tag: "糖尿病前期" },
    { sex: "female", age: 30, h: 160, w: 52, act: "light", fpg: 5.0, ogtt: null, a1c: 5.4, waist: 68, purine: false, tag: "低风险/偏瘦" },
    { sex: "male", age: 35, h: 175, w: 92, act: "moderate", fpg: 5.4, ogtt: 7.0, a1c: 5.6, waist: 98, purine: false, tag: "血糖正常+代谢高风险" },
    { sex: "female", age: 42, h: 163, w: 76, act: "light", fpg: 6.0, ogtt: null, a1c: 6.0, waist: 90, purine: true, tag: "临界值+腹型肥胖" },
    { sex: "male", age: 60, h: 168, w: 72, act: "moderate", fpg: 8.2, ogtt: 13.5, a1c: 8.0, waist: 92, purine: true, tag: "高风险/老年" },
    { sex: "female", age: 26, h: 165, w: 55, act: "active", fpg: 4.8, ogtt: null, a1c: 5.2, waist: 70, purine: false, tag: "低风险/高活动" },
    { sex: "male", age: 38, h: 180, w: 105, act: "sedentary", fpg: 6.6, ogtt: 10.2, a1c: 6.4, waist: 108, purine: false, tag: "重度肥胖/前期" },
    { sex: "female", age: 48, h: 158, w: 66, act: "light", fpg: 6.2, ogtt: null, a1c: 5.9, waist: 84, purine: false, tag: "空腹受损" },
    { sex: "male", age: 70, h: 165, w: 62, act: "light", fpg: 7.0, ogtt: null, a1c: 7.3, waist: 88, purine: true, tag: "高风险/低体重老年" },
    { sex: "female", age: 34, h: 170, w: 80, act: "light", fpg: 5.6, ogtt: 8.6, a1c: 5.7, waist: 96, purine: false, tag: "糖耐量异常" },
    { sex: "male", age: 29, h: 178, w: 74, act: "active", fpg: 5.2, ogtt: null, a1c: 5.3, waist: 82, purine: false, tag: "低风险/运动人群" },
    { sex: "female", age: 65, h: 152, w: 58, act: "sedentary", fpg: 6.8, ogtt: 11.0, a1c: 6.6, waist: 86, purine: false, tag: "高风险/高龄女性" },
    { sex: "male", age: 41, h: 173, w: 88, act: "moderate", fpg: 6.1, ogtt: null, a1c: 6.1, waist: 97, purine: false, tag: "临界/超重腹型" },
    { sex: "female", age: 22, h: 162, w: 48, act: "moderate", fpg: 4.6, ogtt: null, a1c: 5.0, waist: 64, purine: false, tag: "低风险/低体重" },
    { sex: "male", age: 55, h: 169, w: 82, act: "light", fpg: 7.8, ogtt: null, a1c: 7.6, waist: 100, purine: true, tag: "高风险/腹型+限嘌呤" },
    { sex: "female", age: 51, h: 161, w: 72, act: "light", fpg: 6.3, ogtt: 8.9, a1c: 6.3, waist: 89, purine: false, tag: "前期/围绝经" },
    { sex: "male", age: 47, h: 176, w: 96, act: "light", fpg: 6.9, ogtt: 9.6, a1c: 6.7, waist: 104, purine: false, tag: "接近确诊/肥胖" },
    { sex: "female", age: 39, h: 167, w: 60, act: "moderate", fpg: 5.8, ogtt: null, a1c: 5.8, waist: 76, purine: true, tag: "临界/限嘌呤" },
  ];
  return base.map((c, i) => ({
    id: i + 1,
    tag: c.tag,
    age: c.age, sex: c.sex, height_cm: c.h, weight_kg: c.w, activity: c.act,
    fpg: c.fpg, ogtt_2h: c.ogtt, hba1c: c.a1c, random_glucose: null,
    waist: c.waist, symptoms: false, limit_purine: c.purine,
  }));
}

/* ---------- 3. 各组生成策略 ---------- */

/* A 组：无约束代理——"不看风险，直接按家常菜配" */
function unconstrainedPlan(goals, db, seed) {
  const pickOne = (names, fallbackCat) => {
    for (const n of names) { const f = db.get(n); if (f) return f; }
    const list = db.all().filter(f => f.category === fallbackCat);
    return list[seed % list.length] || null;
  };
  const HOMESTYLE = {
    breakfast: [["白馒头", "staple", 0.55], ["牛奶", "dairy", 0.30], ["香蕉", "fruit", 0.15]],
    lunch: [["白米饭", "staple", 0.56], ["猪里脊", "protein", 0.24], ["黄瓜", "vegetable", 0.20]],
    dinner: [["红薯", "staple", 0.52], ["带鱼", "protein", 0.24], ["番茄", "vegetable", 0.24]],
  };
  const meals = {};
  for (const mealKey in HOMESTYLE) {
    const items = [];
    for (const [name, cat, share] of HOMESTYLE[mealKey]) {
      const f = pickOne([name], cat);
      if (!f) continue;
      let p = Math.round((goals.meal_kcal[mealKey] * share / f.kcal * 100) / 10) * 10;
      p = Math.max(30, Math.min(p, 400));
      items.push({ name: f.name, portion_g: p, reason: "家常做法（未做约束判断）" });
    }
    /* 家常炒菜用油更多：每餐 15 g */
    items.push({ name: "植物油", portion_g: 15, reason: "家常炒菜用油" });
    meals[mealKey] = { items, notes: "无约束基线" };
  }
  return {
    meals,
    general_advice: ["（无约束基线，不提供个性化建议）"],
    disclaimer: "基线方案，仅用于对比实验。",
  };
}

function makeCtx(mod, c) {
  const bp = mod.AssessmentService.buildProfile(c);
  const profile = bp.profile;
  const metrics = new mod.LabMetrics(c);
  const report = new mod.DiabetesRiskEvaluator().evaluate(metrics);
  const goals = new mod.NutritionGoalsCalculator().calc(profile);
  const flt = new mod.HardRuleFilter().filter(mod.SERVICE.db.all(),
    report.diet_risk_level || report.risk_level, { limit_purine: !!c.limit_purine });
  return {
    profile, report, goals, flt,
    allowed: flt.allowed.map(a => a.food),
    checker: new mod.ComplianceChecker(),
    planner: new mod.RuleBasedMealPlanner(),
    optimizer: new mod.MealOptimizer(),
    db: mod.SERVICE.db,
    seed: profile.age % 9,
  };
}

/* ---------- 4. 指标计算（所有组共用同一核验器） ---------- */
const MACRO_LABELS = ["总热量", "碳水化合物", "蛋白质", "脂肪", "膳食纤维"];

function evaluatePlan(plan, ctx) {
  const comp = ctx.checker.check(plan, ctx.goals, ctx.db);
  const rows = comp.rows.filter(r => MACRO_LABELS.indexOf(r.label) >= 0);
  const passRows = rows.filter(r => r.status === "达标").length;

  /* 硬约束违反：出现被白名单排除的食物（GI 超限 / 嘌呤超限） */
  const excluded = new Set(ctx.flt.excluded.map(e => e.name));
  const used = [];
  for (const k in plan.meals) for (const it of plan.meals[k].items) if (it.name !== "植物油") used.push(it.name);
  const violations = used.filter(n => excluded.has(n));

  const uniq = new Set(used).size;
  return {
    rowsTotal: rows.length,
    rowsPass: passRows,
    allPass: passRows === rows.length,
    gi: comp.weighted_gi,
    giPass: comp.weighted_gi <= 55,
    gl: comp.daily_gl,
    violations: violations.length,
    violationNames: violations,
    diversity: used.length ? uniq / used.length : 0,
    uniqueFoods: uniq,
    items: used.length,
  };
}

/* ---------- 5. 主流程 ---------- */
async function main() {
  const args = process.argv.slice(2);
  const argOf = (k) => { const a = args.find(x => x.startsWith("--" + k + "=")); return a ? a.split("=")[1] : null; };
  const outDir = path.resolve(ROOT, argOf("out") || "experiments/results");
  fs.mkdirSync(outDir, { recursive: true });

  const mod = loadLogic();
  const cases = buildCases();

  /* D 组配置：只有显式提供 endpoint 才启用，否则该列为 n/a */
  const endpoint = process.env.DIADIET_LLM_ENDPOINT || "";
  const llmCfg = endpoint
    ? { mode: "http", endpoint, apiKey: process.env.DIADIET_LLM_KEY || "", model: process.env.DIADIET_LLM_MODEL || "gpt-4o-mini", timeoutMs: 30000, retry: 1 }
    : { mode: "off" };

  const groups = {
    A: { name: "A 无约束基线（代理）", deterministic: true, gen: (ctx, seed) => unconstrainedPlan(ctx.goals, ctx.db, seed) },
    B: { name: "B 规则轮换（改造前）", deterministic: true, gen: (ctx, seed) => ctx.planner.generate(ctx.goals, ctx.allowed, seed) },
    C: { name: "C 规则+坐标下降优化", deterministic: true, gen: (ctx, seed) => ctx.optimizer.refine(ctx.planner.generate(ctx.goals, ctx.allowed, seed), ctx.goals, ctx.db, ctx.checker, ctx.allowed, seed).plan },
  };
  if (endpoint) {
    groups.D = {
      name: "D LLM 约束生成+核验",
      deterministic: false,
      gen: async (ctx) => {
        const gen = new mod.LLMGenerator(llmCfg);
        const out = await gen.generate({
          goals: ctx.goals, db: ctx.db, checker: ctx.checker, optimizer: ctx.optimizer,
          allowedFoods: ctx.allowed, structure: ctx.planner.STRUCTURE,
          profile: ctx.profile, report: ctx.report, oil_g: ctx.planner.oilPerMeal(ctx.goals),
        });
        return out.plan;
      },
    };
  }

  /* 跨 5 个 seed 的食物覆盖：衡量"长期吃会不会每天重复"。
     单日结构固定为 3 餐 × 3 类，单日多样性恒为 1，没有区分度，故用跨日口径。 */
  const SEEDS = [0, 1, 2, 3, 4];
  function coverageOf(ctx, genFn) {
    const names = [];
    for (const s of SEEDS) {
      const p = genFn(ctx, s);
      if (!p) continue;
      for (const k in p.meals) {
        for (const it of p.meals[k].items) if (it.name !== "植物油") names.push(it.name);
      }
    }
    const uniq = new Set(names).size;
    return { coverage: names.length ? uniq / names.length : 0, coverageFoods: uniq };
  }

  const perCase = [];
  for (const c of cases) {
    const ctx = makeCtx(mod, c);
    const row = { id: c.id, tag: c.tag, risk: ctx.report.diet_risk_level, kcal: ctx.goals.target_kcal, groups: {} };
    for (const g of Object.keys(groups)) {
      const t0 = process.hrtime.bigint();
      let plan = null, meta = null;
      try {
        plan = await groups[g].gen(ctx, ctx.seed);
      } catch (e) { meta = { error: String(e.message || e) }; }
      const ms = Number(process.hrtime.bigint() - t0) / 1e6;

      /* 可复现性：同 seed 再跑一次，比较 meals 结构 */
      let same = null;
      if (plan && groups[g].deterministic) {
        try {
          const again = await groups[g].gen(ctx, ctx.seed);
          if (again) same = JSON.stringify(plan.meals) === JSON.stringify(again.meals);
        } catch (e) { same = null; }
      }

      if (!plan) { row.groups[g] = { failed: true, ms, meta }; continue; }
      const ev = evaluatePlan(plan, ctx);
      if (groups[g].deterministic) {
        try { Object.assign(ev, coverageOf(ctx, groups[g].gen)); } catch (e) { ev.coverage = NaN; }
      } else {
        ev.coverage = NaN; ev.coverageFoods = NaN;
      }
      ev.ms = ms; ev.reproducible = same; ev.meta = meta;
      row.groups[g] = ev;
    }
    perCase.push(row);
  }

  /* ---------- 6. 汇总 ---------- */
  const agg = {};
  for (const g of Object.keys(groups)) {
    const rs = perCase.map(r => r.groups[g]).filter(x => x && !x.failed);
    const n = rs.length;
    const avg = (f) => (n ? rs.reduce((s, x) => s + f(x), 0) / n : NaN);
    agg[g] = {
      name: groups[g].name,
      cases: n,
      rowPassRate: n ? rs.reduce((s, x) => s + x.rowsPass, 0) / rs.reduce((s, x) => s + x.rowsTotal, 0) : NaN,
      allPassRate: n ? rs.filter(x => x.allPass).length / n : NaN,
      giPassRate: n ? rs.filter(x => x.giPass).length / n : NaN,
      violationRate: n ? rs.filter(x => x.violations > 0).length / n : NaN,
      violationItems: n ? rs.reduce((s, x) => s + x.violations, 0) : 0,
      diversity: avg(x => x.diversity),
      coverage: avg(x => x.coverage),
      uniqueFoods: avg(x => x.uniqueFoods),
      avgGi: avg(x => x.gi),
      avgGl: avg(x => x.gl),
      ms: avg(x => x.ms),
      reproducible: n ? rs.filter(x => x.reproducible === true).length / n : NaN,
    };
  }

  const pct = (v) => (isFinite(v) ? (v * 100).toFixed(1) + "%" : "n/a");
  const num = (v, d) => (isFinite(v) ? v.toFixed(d === undefined ? 2 : d) : "n/a");

  const header = ["指标"].concat(Object.keys(groups).map(g => agg[g].name));
  const rowsDef = [
    ["营养达标率（行级，5项宏量+纤维）", (a) => pct(a.rowPassRate)],
    ["整例全达标率", (a) => pct(a.allPassRate)],
    ["低GI合格率（加权GI ≤55）", (a) => pct(a.giPassRate)],
    ["硬约束违反率（含被排除食物）", (a) => (a.cases ? pct(a.violationRate) : "n/a")],
    ["违反条目总数", (a) => (a.cases ? String(a.violationItems) : "n/a")],
    ["食物多样性（跨5日去重/条目）", (a) => num(a.coverage)],
    ["日均不同食物数", (a) => num(a.uniqueFoods, 1)],
    ["平均加权GI", (a) => num(a.avgGi, 1)],
    ["平均全天GL", (a) => num(a.avgGl, 1)],
    ["平均生成耗时 (ms)", (a) => num(a.ms, 2)],
    ["可复现性（同输入一致率）", (a) => (isFinite(a.reproducible) ? pct(a.reproducible) : "n/a（非确定性）")],
  ];

  const md = [];
  md.push("# A2 · 生成层消融对比实验结果");
  md.push("");
  md.push("- 病例数：" + cases.length + "（合成病例，覆盖低/中/高风险、BMI 18~34、性别与合并症）");
  md.push("- 评估口径：全部由同一个 `ComplianceChecker` 重算，四组共用，不因生成方式而变");
  md.push("- 运行时间：" + new Date().toISOString());
  if (!endpoint) {
    md.push("- **D 组未运行**：未配置 `DIADIET_LLM_ENDPOINT`。A 组是「无约束」行为的**代理基线**，不是大模型输出；");
    md.push("  配好 endpoint 后重跑本脚本，D 列会自动补上真实模型数据。");
  }
  md.push("");
  md.push("| " + header.join(" | ") + " |");
  md.push("|" + header.map(() => "---").join("|") + "|");
  for (const [label, f] of rowsDef) {
    md.push("| " + label + " | " + Object.keys(groups).map(g => f(agg[g])).join(" | ") + " |");
  }
  md.push("");
  md.push("## 逐例明细");
  md.push("");
  md.push("| # | 病例 | 风险 | 目标kcal | " + Object.keys(groups).map(g => g + " 达标率").join(" | ") + " |");
  md.push("|---|---|---" + "|---".repeat(Object.keys(groups).length + 1) + "|");
  for (const r of perCase) {
    const cells = Object.keys(groups).map(g => {
      const x = r.groups[g];
      if (!x || x.failed) return "n/a";
      return x.rowsPass + "/" + x.rowsTotal + (x.violations ? "（违反" + x.violations + "）" : "");
    });
    md.push("| " + r.id + " | " + r.tag + " | " + r.risk + " | " + r.kcal + " | " + cells.join(" | ") + " |");
  }
  md.push("");

  fs.writeFileSync(path.join(outDir, "ablation.md"), md.join("\n"), "utf8");
  fs.writeFileSync(path.join(outDir, "ablation.json"), JSON.stringify({ generatedAt: new Date().toISOString(), llmConfigured: !!endpoint, aggregate: agg, perCase }, null, 2), "utf8");

  /* 控制台输出 */
  console.log("\n=== A2 消融实验（" + cases.length + " 例）===");
  const w = [30].concat(Object.keys(groups).map(() => 22));
  const line = (cells) => cells.map((s, i) => String(s).padEnd(w[i] || 22)).join("");
  console.log(line(header));
  for (const [label, f] of rowsDef) console.log(line([label].concat(Object.keys(groups).map(g => f(agg[g])))));
  if (!endpoint) console.log("\n注：D 组（LLM）未运行——未配置 DIADIET_LLM_ENDPOINT；A 组为无约束代理基线。");
  console.log("\n写出：" + path.join(outDir, "ablation.md") + " / ablation.json");
}

main().catch(e => { console.error(e); process.exit(1); });
