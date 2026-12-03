#!/usr/bin/env node
/**
 * LLM 通道契约测试（离线，不联网）
 * ---------------------------------------------------------------------------
 * 用 replay 模式把"模型可能给出的各种输出"直接喂给 LLMGenerator，
 * 验证三层防线确实生效：
 *   ① 白名单：白名单外的食物必须被拒绝
 *   ② 结构校验：缺主食 / 份量非法必须被拒绝
 *   ③ 核验+修复：结构合法但营养不达标的，必须被本地修复后才返回
 *
 * 运行：node experiments/test-llm-path.js
 * 用途：论文"LLM 通路的安全边界"一节的证据；改代码后回归用。
 */
"use strict";

const fs = require("fs");
const path = require("path");

const ROOT = path.resolve(__dirname, "..");
const { loadLogic } = require("../lib/load-logic");

const mod = loadLogic();
const CASE = { age: 45, sex: "male", height_cm: 170, weight_kg: 85, activity: "light",
  fpg: 7.4, ogtt_2h: 12.0, hba1c: 7.1, waist: 96, symptoms: false, limit_purine: true };

const bp = mod.AssessmentService.buildProfile(CASE);
const goals = new mod.NutritionGoalsCalculator().calc(bp.profile);
const report = new mod.DiabetesRiskEvaluator().evaluate(new mod.LabMetrics(CASE));
const flt = mod.HardRuleFilter.prototype && new mod.HardRuleFilter().filter(
  mod.SERVICE.db.all(), report.diet_risk_level, { limit_purine: true });
const allowed = flt.allowed.map(a => a.food);
const planner = new mod.RuleBasedMealPlanner();
const checker = new mod.ComplianceChecker();
const optimizer = new mod.MealOptimizer();

const ctx = {
  goals, db: mod.SERVICE.db, checker, optimizer,
  allowedFoods: allowed, structure: planner.STRUCTURE,
  profile: bp.profile, report,
  oil_g: planner.oilPerMeal(goals),
  salt_g: planner.saltPerMealG(goals),
};

/* 一份"合格"的基准输出：先让求解器算出一份确定达标的方案，
   再把它转成"模型应当给出的 JSON 结构"——保证场景⑤真的是合规输入 */
const SEED = bp.profile.age % 9;
const solverPlan = optimizer.refine(
  planner.generate(goals, allowed, SEED), goals, mod.SERVICE.db, checker, allowed, SEED).plan;
const GOOD = { meals: {}, advice: ["先吃蔬菜再吃主食"] };
for (const k in solverPlan.meals) {
  GOOD.meals[k] = solverPlan.meals[k].items.map(it => ({
    name: it.name, portion_g: it.portion_g, reason: "少油少盐",
  }));
}

function badFood() {
  const p = JSON.parse(JSON.stringify(GOOD));
  p.meals.lunch[0] = { name: "白米饭", portion_g: 200, reason: "精白米" };   /* 高风险下 GI 超限，被白名单剔除 */
  return p;
}
function noStaple() {
  const p = JSON.parse(JSON.stringify(GOOD));
  /* 动态删掉晚餐里真正的主食条目（不同 seed 主食不同，不能写死名字） */
  p.meals.dinner = p.meals.dinner.filter(x => {
    const f = mod.SERVICE.db.get(x.name);
    return !(f && f.category === "staple");
  });
  return p;
}
function badPortion() {
  const p = JSON.parse(JSON.stringify(GOOD));
  p.meals.breakfast[0].portion_g = 99999;
  return p;
}
function validButUnbalanced() {
  const p = JSON.parse(JSON.stringify(GOOD));
  /* 结构合法、全部在白名单内，但份量严重偏小 → 营养必然不达标，
     用于验证第③层"先修复再返回"，而不是把不合格结果直接给用户 */
  p.meals.breakfast.forEach(x => { x.portion_g = 30; });
  p.meals.lunch.forEach(x => { x.portion_g = 30; });
  p.meals.dinner.forEach(x => { x.portion_g = 30; });
  return p;
}
function wrongOil() {
  /* 回归用例：模型自作主张给"植物油 30 g"（会把脂肪顶到目标的 170%）。
     烹调用油必须由系统归一，不能被模型的数字带偏。 */
  const p = JSON.parse(JSON.stringify(GOOD));
  p.meals.breakfast.push({ name: "植物油", portion_g: 30, reason: "炒菜用油" });
  p.meals.lunch.push({ name: "植物油", portion_g: 30, reason: "炒菜用油" });
  p.meals.dinner.push({ name: "植物油", portion_g: 30, reason: "炒菜用油" });
  return p;
}

const scenarios = [
  { name: "① 白名单外的食物（白米饭）", payload: badFood(), expect: "reject", expectWord: "白名单" },
  { name: "② 缺主食（结构不合规）", payload: noStaple(), expect: "reject", expectWord: "缺少必需" },
  { name: "③ 份量非法（99999 g）", payload: badPortion(), expect: "reject", expectWord: "份量非法" },
  { name: "④ 结构合法但营养不达标", payload: validButUnbalanced(), expect: "repair" },
  { name: "⑤ 完全合规的输出", payload: GOOD, expect: "pass" },
  { name: "⑥ 模型自带错误用油量（30 g/餐）", payload: wrongOil(), expect: "oilfix" },
];

let fail = 0;
(async () => {
  console.log("=== LLM 通道契约测试（replay 模式，无网络）===");
  for (const s of scenarios) {
    const gen = new mod.LLMGenerator({ mode: "replay", replay: s.payload, retry: 1 });
    const out = await gen.generate(ctx);
    const meta = out.meta || {};
    let verdict, ok;

    if (s.expect === "reject") {
      /* 校验失败后带错误重试 1 次，两次都失败 → 回退；这里 replay 永远返回同一份坏数据 */
      ok = !out.plan && meta.channel === "fallback" && meta.schema_ok === false;
      const words = (meta.errors || []).join("；");
      if (s.expectWord) ok = ok && words.indexOf(s.expectWord) >= 0;
      verdict = ok ? "拒绝 ✓（回退到求解器）" : "未拒绝 ✗ " + JSON.stringify(meta);
    } else if (s.expect === "repair") {
      ok = !!out.plan && meta.repaired === true && meta.violations_after <= meta.violations_before;
      verdict = ok ? "已本地修复 ✓（偏差 " + meta.violations_before + " → " + meta.violations_after + "）"
                   : "未修复 ✗ " + JSON.stringify(meta);
    } else if (s.expect === "oilfix") {
      const oils = [];
      for (const k in out.plan.meals) {
        for (const it of out.plan.meals[k].items) if (it.name === "植物油") oils.push(it.portion_g);
      }
      const allSame = oils.length === 3 && oils.every(x => x === ctx.oil_g);
      const c = checker.check(out.plan, goals, mod.SERVICE.db);
      const fat = c.rows.find(r => r.label === "脂肪");
      ok = allSame && fat && fat.status === "达标";
      verdict = ok ? "用油已归一为 " + oils.join("/") + " g，脂肪 " + fat.ratio_pct + "% 达标 ✓"
                   : "未归一 ✗ 油=" + JSON.stringify(oils);
    } else {
      const c = checker.check(out.plan, goals, mod.SERVICE.db);
      const bad = c.rows.filter(r => r.status === "偏差" && r.label !== "全天血糖负荷 GL");
      ok = !!out.plan && meta.repaired === false && bad.length === 0;
      verdict = ok ? "直接通过 ✓" : "误判 ✗ " + JSON.stringify(meta);
    }
    if (!ok) fail++;
    console.log((ok ? "  PASS  " : "  FAIL  ") + s.name + "  →  " + verdict);
  }
  console.log(fail === 0 ? "\n全部通过：" + scenarios.length + "/" + scenarios.length
                         : "\n失败 " + fail + " 项");
  process.exit(fail === 0 ? 0 : 1);
})();
