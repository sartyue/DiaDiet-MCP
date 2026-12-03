/**
 * S11 · 规则引擎与配餐链路的边界用例测试
 * ---------------------------------------------------------------------------
 * 跑法：node --test tests/
 * 依赖：只用 node:test + node:assert，无第三方包；逻辑层从 deploy_full/index.html 抽取，
 *       测的就是页面上跑的那份代码（见 lib/load-logic.js）。
 *
 * 覆盖重点（都是"差一点点就判错"的地方）：
 *   · 随机血糖 11.1 必须伴典型症状（DM-04 / RG-01）
 *   · 空腹血糖只在确认空腹≥8h 时才成立（DM-01 / FG-01）
 *   · HbA1c 6.0 / 6.5、OGTT 7.8 / 11.1 的切点两侧
 *   · BMI 23.9 / 24 / 28、腰围 男 89.5/90、女 84.5/85
 *   · 血糖与代谢两个维度取较高者决定饮食限制
 *   · 白名单过滤（GI / 嘌呤）、输入范围校验、银行家舍入
 *   · 配餐：烹调用油口径、五项达标、目标函数下降、可复现性
 */
"use strict";

const { test, describe } = require("node:test");
const assert = require("node:assert/strict");
const { loadLogic } = require("../lib/load-logic");

const M = loadLogic();

/* 统一构造受试输入：只给要测的字段，其余留空，避免互相干扰 */
const BASE = {
  age: 45, sex: "male", height_cm: 170, weight_kg: 70, activity: "light",
  fpg: null, ogtt_2h: null, hba1c: null, random_glucose: null, waist: null,
  symptoms: false, fasting_confirmed: true, limit_purine: false,
};

function assess(overrides) {
  const data = Object.assign({}, BASE, overrides);
  const m = new M.LabMetrics(data);
  return new M.DiabetesRiskEvaluator().evaluate(m);
}
const has = (r, id) => r.triggered_rules.indexOf(id) >= 0;

/* =========================================================================
 * 1. 随机血糖：11.1 必须伴典型症状
 * ========================================================================= */
describe("随机血糖 11.1 的判定（DM-04 需伴症状，RG-01 只提示）", () => {
  test("11.0 mmol/L + 有症状 → 不触发任何切点规则", () => {
    const r = assess({ random_glucose: 11.0, symptoms: true });
    assert.equal(has(r, "DM-04"), false, "11.0 未达 11.1，不应触发 DM-04");
    assert.equal(has(r, "RG-01"), false, "未达切点不应触发 RG-01");
    assert.equal(r.glycemic_risk, "低风险");
  });

  test("11.1 mmol/L + 有症状 → 高风险 DM-04", () => {
    const r = assess({ random_glucose: 11.1, symptoms: true });
    assert.equal(has(r, "DM-04"), true);
    assert.equal(r.glycemic_risk, "高风险");
  });

  test("11.1 mmol/L + 无症状 → 只提示 RG-01，不判高风险", () => {
    const r = assess({ random_glucose: 11.1, symptoms: false });
    assert.equal(has(r, "RG-01"), true);
    assert.equal(has(r, "DM-04"), false, "无症状不能据此诊断");
    assert.equal(r.glycemic_risk, "低风险");
    /* 提示必须有可执行内容，而不是一句空话 */
    const line = r.reasons.find(x => x.indexOf("RG-01") >= 0);
    assert.match(line, /复查/);
  });

  test("11.0 mmol/L + 无症状 → 不提示 RG-01", () => {
    const r = assess({ random_glucose: 11.0, symptoms: false });
    assert.equal(has(r, "RG-01"), false);
  });
});

/* =========================================================================
 * 2. 空腹血糖：切点两侧 + 空腹条件门控
 * ========================================================================= */
describe("空腹血糖切点与空腹采血条件（S7）", () => {
  const cases = [
    { fpg: 6.0, level: "低风险", expect: null },
    { fpg: 6.1, level: "中风险", expect: "PRE-01" },
    { fpg: 6.9, level: "中风险", expect: "PRE-01" },
    { fpg: 7.0, level: "高风险", expect: "DM-01" },
  ];
  for (const c of cases) {
    test("FPG " + c.fpg + "（空腹已确认）→ " + c.level, () => {
      const r = assess({ fpg: c.fpg, fasting_confirmed: true });
      assert.equal(r.glycemic_risk, c.level);
      if (c.expect) assert.equal(has(r, c.expect), true, "应触发 " + c.expect);
      else {
        assert.equal(has(r, "PRE-01"), false);
        assert.equal(has(r, "DM-01"), false);
      }
    });
  }

  test("FPG 7.0 但未确认空腹 → 降级为 FG-01，不判高风险", () => {
    const r = assess({ fpg: 7.0, fasting_confirmed: false });
    assert.equal(has(r, "DM-01"), false, "非空腹状态不能套空腹切点");
    assert.equal(has(r, "FG-01"), true);
    assert.equal(r.glycemic_risk, "低风险");
  });

  test("FPG 6.5 但未确认空腹 → FG-02，不判糖尿病前期", () => {
    const r = assess({ fpg: 6.5, fasting_confirmed: false });
    assert.equal(has(r, "PRE-01"), false);
    assert.equal(has(r, "FG-02"), true);
    assert.equal(r.glycemic_risk, "低风险");
  });

  test("缺省 fasting_confirmed 视为已确认（兼容旧记录）", () => {
    const data = Object.assign({}, BASE, { fpg: 7.2 });
    delete data.fasting_confirmed;
    const r = new M.DiabetesRiskEvaluator().evaluate(new M.LabMetrics(data));
    assert.equal(has(r, "DM-01"), true);
  });
});

/* =========================================================================
 * 3. HbA1c / OGTT 切点
 * ========================================================================= */
describe("HbA1c 与 OGTT 切点两侧", () => {
  const a1c = [
    { v: 5.9, level: "低风险", rule: null },
    { v: 6.0, level: "中风险", rule: "PRE-03" },
    { v: 6.4, level: "中风险", rule: "PRE-03" },
    { v: 6.5, level: "高风险", rule: "DM-03" },
  ];
  for (const c of a1c) {
    test("HbA1c " + c.v + "% → " + c.level, () => {
      const r = assess({ hba1c: c.v });
      assert.equal(r.glycemic_risk, c.level);
      if (c.rule) assert.equal(has(r, c.rule), true);
    });
  }

  const ogtt = [
    { v: 7.7, level: "低风险", rule: null },
    { v: 7.8, level: "中风险", rule: "PRE-02" },
    { v: 11.0, level: "中风险", rule: "PRE-02" },
    { v: 11.1, level: "高风险", rule: "DM-02" },
  ];
  for (const c of ogtt) {
    test("OGTT 2h " + c.v + " → " + c.level, () => {
      const r = assess({ ogtt_2h: c.v });
      assert.equal(r.glycemic_risk, c.level);
      if (c.rule) assert.equal(has(r, c.rule), true);
    });
  }
});

/* =========================================================================
 * 4. 代谢维度：BMI 与腰围（中国成人标准）
 * ========================================================================= */
describe("BMI 切点（18.5 / 24 / 28）", () => {
  const cases = [
    { bmi: 18.4, met: "低风险", low: true },
    { bmi: 18.5, met: "低风险", low: false },
    { bmi: 23.9, met: "低风险", low: false },
    { bmi: 24.0, met: "中风险", low: false },
    { bmi: 27.9, met: "中风险", low: false },
    { bmi: 28.0, met: "高风险", low: false },
  ];
  for (const c of cases) {
    test("BMI " + c.bmi + " → 代谢" + c.met, () => {
      const r = assess({ bmi: c.bmi });
      assert.equal(r.metabolic_risk, c.met);
      assert.equal(has(r, "BMI-02"), c.low, "低体重提示只应在 BMI<18.5 出现");
    });
  }
});

describe("腰围切点（男 90 / 女 85）与组合分级", () => {
  test("男 89.5 → 不触发腹型肥胖", () => {
    const r = assess({ sex: "male", waist: 89.5 });
    assert.equal(has(r, "WC-01"), false);
    assert.equal(r.metabolic_risk, "低风险");
  });
  test("男 90 → 腹型肥胖，代谢中风险", () => {
    const r = assess({ sex: "male", waist: 90 });
    assert.equal(has(r, "WC-01"), true);
    assert.equal(r.metabolic_risk, "中风险");
  });
  test("女 84.5 → 不触发；女 85 → 触发", () => {
    const a = assess({ sex: "female", waist: 84.5 });
    const b = assess({ sex: "female", waist: 85 });
    assert.equal(has(a, "WC-01"), false);
    assert.equal(has(b, "WC-01"), true);
    assert.equal(b.metabolic_risk, "中风险");
  });
  test("腹型肥胖 + 超重 → 代谢高风险（两者叠加才升级）", () => {
    const r = assess({ sex: "female", bmi: 24.0, waist: 85 });
    assert.equal(r.metabolic_risk, "高风险");
  });
  test("仅腹型肥胖（BMI 正常）→ 中风险，不升级", () => {
    const r = assess({ sex: "male", bmi: 23.0, waist: 95 });
    assert.equal(r.metabolic_risk, "中风险");
  });
});

/* =========================================================================
 * 5. 两个维度不一致时的处理
 * ========================================================================= */
describe("血糖 / 代谢 双维度", () => {
  test("血糖全正常但重度肥胖 → 血糖低、代谢高、饮食限制取高", () => {
    const r = assess({ fpg: 5.0, hba1c: 5.4, bmi: 34.0, waist: 100 });
    assert.equal(r.glycemic_risk, "低风险");
    assert.equal(r.metabolic_risk, "高风险");
    assert.equal(r.diet_risk_level, "高风险", "饮食限制应取两者中较高者");
    assert.ok(r.summary_note.length > 0, "两维度不一致必须给出显式提示");
  });

  test("体重正常但血糖高 → 饮食限制跟随血糖", () => {
    const r = assess({ fpg: 7.5, bmi: 22.0, waist: 78 });
    assert.equal(r.glycemic_risk, "高风险");
    assert.equal(r.metabolic_risk, "低风险");
    assert.equal(r.diet_risk_level, "高风险");
  });

  test("缺失指标会被显式列出，不静默当作正常", () => {
    const r = assess({ waist: 90, bmi: 26 });
    assert.ok(r.missing_fields.indexOf("空腹血糖") >= 0);
    assert.ok(r.missing_fields.indexOf("糖化血红蛋白") >= 0);
  });
});

/* =========================================================================
 * 6. 硬规则过滤（白名单）
 * ========================================================================= */
describe("食物白名单（GI / 嘌呤）", () => {
  const filter = (level, extra) => new M.HardRuleFilter().filter(M.SERVICE.db.all(), level, extra || {});
  const names = f => f.allowed.map(a => a.food.name);

  test("高风险：GI>70 的一律剔除，GI=70 保留", () => {
    const f = filter("高风险", {});
    const n = names(f);
    ["白米饭", "白馒头", "红薯", "油条", "西瓜"].forEach(x => {
      assert.equal(n.indexOf(x), -1, x + " 应被剔除");
    });
    assert.ok(n.indexOf("糙米") >= 0, "糙米 GI=70 处在边界，应保留");
  });

  test("低风险：不设 GI 上限", () => {
    const n = names(filter("低风险", {}));
    assert.ok(n.indexOf("白米饭") >= 0);
  });

  test("限嘌呤：>150 mg/100g 剔除，=150 保留", () => {
    const n = names(filter("高风险", { limit_purine: true }));
    assert.equal(n.indexOf("猪肝"), -1);
    assert.equal(n.indexOf("带鱼"), -1);
    assert.ok(n.indexOf("鸡胸肉") >= 0, "鸡胸 140 mg 应保留");
  });

  test("剔除项必须带可读理由", () => {
    const f = filter("高风险", { limit_purine: true });
    assert.ok(f.excluded.length > 0);
    for (const e of f.excluded) {
      assert.equal(typeof e.name, "string");
      assert.ok(e.reason && e.reason.length > 6, e.name + " 缺少理由");
    }
  });
});

/* =========================================================================
 * 7. 输入范围校验（防单位填错）
 * ========================================================================= */
describe("输入范围校验", () => {
  test("血糖 100（疑似 mg/dL 误填）→ 抛错", () => {
    assert.throws(() => new M.LabMetrics(Object.assign({}, BASE, { fpg: 100 })), /超出合理范围/);
  });
  test("HbA1c 25% → 抛错", () => {
    assert.throws(() => new M.LabMetrics(Object.assign({}, BASE, { hba1c: 25 })), /超出合理范围/);
  });
  test("BMI 5 → 抛错", () => {
    assert.throws(() => new M.LabMetrics(Object.assign({}, BASE, { bmi: 5 })), /超出合理范围/);
  });
  test("腰围 300 cm → 抛错", () => {
    assert.throws(() => new M.LabMetrics(Object.assign({}, BASE, { waist: 300 })), /超出合理范围/);
  });
  test("非数字字符串 → 抛错而不是变成 NaN 混进计算", () => {
    assert.throws(() => M.toFloat("abc"), /无法解析/);
    assert.throws(() => M.toInt("x"), /无法解析/);
  });
});

/* =========================================================================
 * 8. 数值函数：银行家舍入（与 Python 对齐）
 * ========================================================================= */
describe("舍入规则（正好 .5 时向偶数取整）", () => {
  test("pyround", () => {
    assert.equal(M.pyround(0.5), 0);
    assert.equal(M.pyround(1.5), 2);
    assert.equal(M.pyround(2.5), 2);
    assert.equal(M.pyround(3.5), 4);
  });
  test("round1（仅用二进制可精确表示的平局值，避免浮点表示干扰）", () => {
    assert.equal(M.round1(2.25), 2.2);
    assert.equal(M.round1(2.75), 2.8);
    assert.equal(M.round1(1.04), 1.0);
  });
});

/* =========================================================================
 * 9. 营养目标
 * ========================================================================= */
describe("营养目标计算", () => {
  const goalsOf = (profile) => new M.NutritionGoalsCalculator().calc(profile);
  const P = (over) => Object.assign(
    { age: 45, sex: "male", height_cm: 170, weight_kg: 70, bmi: 24.2, activity: "light" }, over);

  test("三大宏量供能之和 = 目标能量（52/18/30）", () => {
    const g = goalsOf(P({}));
    const kcal = g.carbs_g * 4 + g.protein_g * 4 + g.fat_g * 9;
    assert.ok(Math.abs(kcal - g.target_kcal) / g.target_kcal < 0.02,
      "宏量换算回能量应≈目标，实际 " + kcal + " vs " + g.target_kcal);
  });

  test("膳食纤维目标 = max(20, 14 g/1000 kcal)", () => {
    for (const kcal of [1200, 1500, 1827, 2400]) {
      const g = goalsOf(P({ weight_kg: 70 }));
      const expect = Math.max(20, 14 * g.target_kcal / 1000);
      assert.equal(g.fiber_g, M.pyround(expect), "kcal=" + g.target_kcal);
    }
  });

  test("BMI≥24 含 500 kcal 减重缺口", () => {
    const g = goalsOf(P({ bmi: 28 }));
    assert.equal(g.weight_loss_goal, true);
    assert.ok(Math.abs(g.target_kcal - (g.tdee - 500)) <= 1, "目标应≈TDEE-500");
  });

  test("BMI<24 不减重", () => {
    const g = goalsOf(P({ bmi: 21 }));
    assert.equal(g.weight_loss_goal, false);
    assert.equal(g.target_kcal, g.tdee);
  });

  test("安全下限：不会给出低于 1200（女）/1500（男）的目标", () => {
    const lowMale = goalsOf(P({ sex: "male", weight_kg: 45, height_cm: 160, bmi: 17.6, activity: "sedentary" }));
    assert.ok(lowMale.target_kcal >= 1500);
    const lowFemale = goalsOf(P({ sex: "female", weight_kg: 45, height_cm: 150, bmi: 20, activity: "sedentary" }));
    assert.ok(lowFemale.target_kcal >= 1200);
  });
});

/* =========================================================================
 * 10. 配餐 + 优化器
 * ========================================================================= */
describe("配餐与份量优化", () => {
  const build = (over) => {
    const data = Object.assign({}, BASE, { fpg: 6.4, hba1c: 6.2, waist: 92, bmi: 26.5 }, over);
    const bp = M.AssessmentService.buildProfile(data);
    const goals = new M.NutritionGoalsCalculator().calc(bp.profile);
    const report = new M.DiabetesRiskEvaluator().evaluate(
      new M.LabMetrics(Object.assign({}, data, { bmi: bp.profile.bmi })));
    const flt = new M.HardRuleFilter().filter(M.SERVICE.db.all(),
      report.diet_risk_level || report.risk_level, { limit_purine: !!data.limit_purine });
    return {
      goals, report, allowed: flt.allowed.map(a => a.food), flt,
      checker: new M.ComplianceChecker(), planner: new M.RuleBasedMealPlanner(),
      optimizer: new M.MealOptimizer(), db: M.SERVICE.db, seed: bp.profile.age % 9,
    };
  };

  test("烹调用油：每餐相同，全天 20~30 g，且计入食谱条目", () => {
    const c = build({});
    const plan = c.planner.generate(c.goals, c.allowed, c.seed);
    const oils = [];
    for (const k in plan.meals) {
      const oil = plan.meals[k].items.filter(i => i.name === "植物油");
      assert.equal(oil.length, 1, k + " 应有且只有一条烹调用油");
      oils.push(oil[0].portion_g);
    }
    assert.equal(new Set(oils).size, 1, "三餐用油量应一致");
    const total = oils.reduce((a, b) => a + b, 0);
    assert.ok(total >= 20 && total <= 30, "全天用油应落在 20~30 g，实际 " + total);
  });

  test("优化后五项宏量指标全部达标", () => {
    for (const over of [{}, { sex: "female", age: 58, height_cm: 155, weight_kg: 70, bmi: 29.1 },
                        { age: 35, height_cm: 175, weight_kg: 92, bmi: 30.0, activity: "moderate" }]) {
      const c = build(over);
      const base = c.planner.generate(c.goals, c.allowed, c.seed);
      const out = c.optimizer.refine(base, c.goals, c.db, c.checker, c.allowed, c.seed);
      const comp = c.checker.check(out.plan, c.goals, c.db);
      const macroRows = comp.rows.filter(r => ["总热量", "碳水化合物", "蛋白质", "脂肪", "膳食纤维"].indexOf(r.label) >= 0);
      const bad = macroRows.filter(r => r.status !== "达标").map(r => r.label + "=" + r.ratio_pct + "%");
      assert.deepEqual(bad, [], "未达标项：" + bad.join(", "));
    }
  });

  test("目标函数确实下降", () => {
    const c = build({});
    const base = c.planner.generate(c.goals, c.allowed, c.seed);
    const out = c.optimizer.refine(base, c.goals, c.db, c.checker, c.allowed, c.seed);
    assert.ok(out.meta.objective_after < out.meta.objective_before,
      "目标函数应下降：" + out.meta.objective_before + " → " + out.meta.objective_after);
  });

  test("同 seed 结果可复现（同输入两次完全一致）", () => {
    const c = build({});
    const a = c.optimizer.refine(c.planner.generate(c.goals, c.allowed, c.seed), c.goals, c.db, c.checker, c.allowed, c.seed);
    const b = c.optimizer.refine(c.planner.generate(c.goals, c.allowed, c.seed), c.goals, c.db, c.checker, c.allowed, c.seed);
    assert.equal(JSON.stringify(a.plan.meals), JSON.stringify(b.plan.meals));
  });

  test("不同 seed 能产生不同食谱（不是每天都一样）", () => {
    const c = build({});
    const a = c.planner.generate(c.goals, c.allowed, 0);
    const b = c.planner.generate(c.goals, c.allowed, 4);
    assert.notEqual(JSON.stringify(a.meals), JSON.stringify(b.meals));
  });

  test("食谱不含被白名单剔除的食物", () => {
    const c = build({ fpg: 7.6, limit_purine: true });
    const out = c.optimizer.refine(c.planner.generate(c.goals, c.allowed, c.seed),
      c.goals, c.db, c.checker, c.allowed, c.seed);
    const banned = new Set(c.flt.excluded.map(e => e.name));
    for (const k in out.plan.meals) {
      for (const it of out.plan.meals[k].items) {
        assert.equal(banned.has(it.name), false, it.name + " 不该出现在食谱里");
      }
    }
  });

  test("单品份量不超过自身上限（鸡蛋 ≤100 g）", () => {
    const c = build({});
    const out = c.optimizer.refine(c.planner.generate(c.goals, c.allowed, c.seed),
      c.goals, c.db, c.checker, c.allowed, c.seed);
    for (const k in out.plan.meals) {
      for (const it of out.plan.meals[k].items) {
        const f = c.db.get(it.name);
        if (!f) continue;
        assert.ok(it.portion_g <= M.foodCapG(f), it.name + " " + it.portion_g + "g 超过上限 " + M.foodCapG(f) + "g");
        /* 固定组成（烹调油 7~10 g、食盐 0.3~1.5 g）不适用"单份 ≥30 g"的份量下限 */
        if (!f.seasoning) {
          assert.ok(it.portion_g >= 30, it.name + " 份量过小：" + it.portion_g);
        }
      }
    }
  });
});

/* =========================================================================
 * 11. 核验器本身
 * ========================================================================= */
describe("程度核验器", () => {
  const checker = new M.ComplianceChecker();
  const goals = {
    target_kcal: 2000, carbs_g: 260, protein_g: 90, fat_g: 67, fiber_g: 20,
    sodium_mg: 2000, sfa_g: 22, chol_mg: 300,
    meal_kcal: { breakfast: 600, lunch: 800, dinner: 600 },
  };
  const plan = (items) => ({ meals: { breakfast: { items: items[0] }, lunch: { items: items[1] }, dinner: { items: items[2] } } });

  test("膳食纤维超标不判偏差（25 g vs 目标 20 g）", () => {
    /* 回归用例：纤维只该有下限，曾经 125% 被误判为"偏差" */
    const p = plan([
      [{ name: "燕麦片", portion_g: 300 }],
      [{ name: "西兰花", portion_g: 400 }],
      [{ name: "菠菜", portion_g: 300 }],
    ]);
    const c = checker.check(p, goals, M.SERVICE.db);
    const row = c.rows.find(r => r.label === "膳食纤维");
    assert.ok(row.actual >= 24, "构造的食谱应含 ≥24 g 纤维，实际 " + row.actual);
    assert.equal(row.status, "达标");
  });

  test("血糖负荷给的是负荷等级，不是「达标/偏差」", () => {
    const c = checker.check(plan([[{ name: "白米饭", portion_g: 300 }], [], []]), goals, M.SERVICE.db);
    const row = c.rows.find(r => r.label === "全天血糖负荷 GL");
    assert.ok(["低负荷", "中负荷", "高负荷"].indexOf(row.status) >= 0, "实际：" + row.status);
  });

  test("空食谱不崩，各项为 0 且不能报 GI 达标", () => {
    const c = checker.check({ meals: {} }, goals, M.SERVICE.db);
    assert.equal(c.totals.kcal, 0);
    /* 空食谱时"钠 0 ≤ 2000"在数学上成立，这里只钉住真正会误导的两处：
       热量必然为 0、加权 GI 不得报达标 */
    assert.equal(c.rows.find(r => r.label === "总热量").status, "偏差");
    assert.equal(c.rows.find(r => r.label === "加权GI").status, "偏差");
    assert.match(c.gi_verdict, /无法计算/);
  });
});

/* =========================================================================
 * 12. 合并症约束（S6）：钠 / 饱和脂肪 / 蛋白 / 食物库完整性
 * ========================================================================= */
describe("食物库完整性（90 种，含钠/饱和脂肪/胆固醇）", () => {
  const foods = M.FOODS_RAW;

  test("数量与类别齐全", () => {
    assert.ok(foods.length >= 80 && foods.length <= 100, "食物数应在 80~100，实际 " + foods.length);
    const cats = {};
    for (const f of foods) cats[f.category] = (cats[f.category] || 0) + 1;
    for (const need of ["staple", "vegetable", "fruit", "protein", "dairy", "nut", "oil"]) {
      assert.ok((cats[need] || 0) >= 4, need + " 类别过少：" + (cats[need] || 0));
    }
  });

  test("每个字段都是数字且范围合理", () => {
    for (const f of foods) {
      for (const k of ["kcal", "carbs", "protein", "fat", "fiber", "gi", "gl", "purine_mg", "sodium", "sfa", "chol"]) {
        assert.equal(typeof f[k], "number", f.name + " 缺字段 " + k);
        assert.ok(isFinite(f[k]) && f[k] >= 0, f.name + "." + k + " 非法：" + f[k]);
      }
      assert.ok(f.sfa <= f.fat + 0.01, f.name + " 饱和脂肪不能超过总脂肪");
      assert.ok(f.sodium <= 40000, f.name + " 钠超过食盐上限，肯定录错了");
      if (["staple", "vegetable", "fruit", "nut"].indexOf(f.category) >= 0) {
        assert.equal(f.chol, 0, f.name + " 是植物性食物，不该有胆固醇");
      }
    }
  });

  test("高钠 / 高饱和脂肪的样本值符合常识", () => {
    const byName = {};
    for (const f of foods) byName[f.name] = f;
    assert.ok(byName["食盐"].sodium > 30000, "食盐钠含量应在 39000 左右");
    assert.ok(byName["酱油"].sodium > 5000);
    assert.ok(byName["榨菜"].sodium > 3000);
    assert.ok(byName["五花肉"].sfa > 20);
    assert.ok(byName["鸡蛋"].chol > 500);
    assert.ok(byName["西兰花"].sodium < 50);
  });
});

describe("合并症：白名单与目标调整", () => {
  const filterOf = (level, extra) => new M.HardRuleFilter().filter(M.SERVICE.db.all(), level, extra || {});
  const names = f => f.allowed.map(a => a.food.name);

  test("高血压：钠 ≥600 mg/100g 的一律剔除", () => {
    const n = names(filterOf("高风险", { limit_sodium: true }));
    ["榨菜", "酱油", "方便面", "火腿肠", "培根", "苏打饼干", "奶酪"].forEach(x => {
      assert.equal(n.indexOf(x), -1, x + " 应被限钠剔除");
    });
    assert.ok(n.indexOf("海带(水发)") >= 0, "海带 107 mg 未超高钠阈值，应保留");
  });

  test("固定组成不参与整项剔除", () => {
    const n = names(filterOf("高风险", { limit_sodium: true, limit_purine: true }));
    assert.ok(n.indexOf("植物油") >= 0, "烹调油靠用量控制，不能被限钠/限脂剔掉");
    assert.ok(n.indexOf("食盐") >= 0, "食盐本身就是钠来源，靠用量控制");
  });

  test("加工食品始终不进配餐，并在剔除理由里说明", () => {
    const f = filterOf("低风险", {});
    assert.equal(names(f).indexOf("方便面"), -1);
    const item = f.excluded.find(e => e.name === "方便面");
    assert.ok(item && /不纳入自动配餐/.test(item.reason));
  });

  test("慢性肾病：蛋白降到 0.8 g/kg，碳水补足剩余能量", () => {
    const p = { age: 45, sex: "male", height_cm: 170, weight_kg: 85, bmi: 29.4, activity: "light" };
    const g = new M.NutritionGoalsCalculator().calc(p, { ckd: true });
    assert.equal(g.protein_g, M.pyround(0.8 * 85));
    assert.equal(g.protein_note, "慢性肾病限蛋白 0.8 g/kg");
    const kcal = g.carbs_g * 4 + g.protein_g * 4 + g.fat_g * 9;
    assert.ok(Math.abs(kcal - g.target_kcal) / g.target_kcal < 0.02, "三项换算回能量应≈目标");
  });

  test("高血压 / 高血脂 只改目标、不改能量", () => {
    const p = { age: 45, sex: "male", height_cm: 170, weight_kg: 85, bmi: 29.4, activity: "light" };
    const base = new M.NutritionGoalsCalculator().calc(p, {});
    const htn = new M.NutritionGoalsCalculator().calc(p, { htn: true });
    const lip = new M.NutritionGoalsCalculator().calc(p, { hyperlipid: true });
    assert.equal(base.sodium_mg, 2000);
    assert.equal(htn.sodium_mg, 1500);
    assert.equal(base.sfa_g, M.pyround(base.target_kcal * 0.10 / 9));
    assert.equal(lip.sfa_g, M.pyround(lip.target_kcal * 0.07 / 9));
    assert.equal(base.target_kcal, htn.target_kcal);
    assert.equal(base.chol_mg, 300);
    assert.equal(lip.chol_mg, 200);
  });

  test("钠 / 饱和脂肪是上限型判据，胆固醇只做参考", () => {
    const checker = new M.ComplianceChecker();
    const goals = {
      target_kcal: 1800, carbs_g: 230, protein_g: 80, fat_g: 60, fiber_g: 25,
      sodium_mg: 1500, sfa_g: 14, chol_mg: 300,
      meal_kcal: { breakfast: 540, lunch: 720, dinner: 540 },
    };
    /* 300 g 白米饭 + 每餐 1.2 g 盐 ≈ 食物钠 6 mg + 盐 1415 mg，未超 1500 */
    const plan = { meals: {
      breakfast: { items: [{ name: "白米饭", portion_g: 200 }, { name: "食盐", portion_g: 1.2 }] },
      lunch: { items: [{ name: "白米饭", portion_g: 200 }, { name: "食盐", portion_g: 1.2 }] },
      dinner: { items: [{ name: "白米饭", portion_g: 200 }, { name: "食盐", portion_g: 1.2 }] },
    } };
    const c = checker.check(plan, goals, M.SERVICE.db);
    const na = c.rows.find(r => r.label === "钠");
    assert.equal(na.status, "达标", "钠 " + na.actual + "/" + na.target + " 应达标");
    assert.equal(c.rows.find(r => r.label === "胆固醇").status, "参考");

    /* 把钠目标压到 500，同一份食谱必须判偏差 */
    const tight = Object.assign({}, goals, { sodium_mg: 500 });
    const c2 = checker.check(plan, tight, M.SERVICE.db);
    assert.equal(c2.rows.find(r => r.label === "钠").status, "偏差");
  });
});

describe("含合并症的完整链路（SERVICE.run）", () => {
  const base = {
    age: 45, sex: "male", height_cm: 170, weight_kg: 85, activity: "light",
    fpg: 7.4, ogtt_2h: 12.0, hba1c: 7.1, waist: 96, symptoms: false, limit_purine: false,
  };
  const isPass = (r, label) => {
    const row = r.compliance.rows.find(x => x.label === label);
    return row && row.status === "达标";
  };

  test("无合并症：五项宏量 + 钠 + 饱和脂肪全部达标", async () => {
    const r = await M.SERVICE.run(base);
    for (const label of ["总热量", "碳水化合物", "蛋白质", "脂肪", "膳食纤维", "钠", "饱和脂肪"]) {
      assert.ok(isPass(r, label), label + " 未达标：" + JSON.stringify(r.compliance.rows.find(x => x.label === label)));
    }
  });

  test("高血压：食盐自动下调，钠达标", async () => {
    const plain = await M.SERVICE.run(base);
    const htn = await M.SERVICE.run(Object.assign({}, base, { htn: true }));
    const saltOf = p => p.meal_plan.meals.breakfast.items.find(i => i.name === "食盐").portion_g;
    assert.ok(saltOf(htn) <= saltOf(plain), "高血压者的用盐量不应高于普通人");
    assert.ok(isPass(htn, "钠"), "钠 " + JSON.stringify(htn.compliance.rows.find(x => x.label === "钠")));
    assert.equal(htn.nutrition_goals.sodium_mg, 1500);
  });

  test("慢性肾病：蛋白目标随体重下降，且仍能配出达标的食谱", async () => {
    const r = await M.SERVICE.run(Object.assign({}, base, { ckd: true }));
    assert.equal(r.nutrition_goals.protein_g, M.pyround(0.8 * base.weight_kg));
    assert.ok(isPass(r, "蛋白质"));
    assert.ok(isPass(r, "总热量"));
  });

  test("四种合并症叠加：仍然不崩、钠与饱和脂肪都达标", async () => {
    const r = await M.SERVICE.run(Object.assign({}, base,
      { htn: true, hyperlipid: true, ckd: true, limit_purine: true }));
    assert.ok(isPass(r, "钠"), "钠未达标");
    assert.ok(isPass(r, "饱和脂肪"), "饱和脂肪未达标");
    assert.ok(r.excluded_foods.length > 10, "叠加约束后剔除项应更多");
  });
});

/* =========================================================================
 * 13. 一周食谱与采购清单（A4）
 * ========================================================================= */
describe("一周食谱与采购清单（A4）", () => {
  /* 7 天 × 3 餐要跑 7 次优化，约 60 ms；整组只算一次共享 */
  const ctx = (() => {
    const data = Object.assign({}, BASE, { fpg: 7.4, ogtt_2h: 12.0, hba1c: 7.1, waist: 96, bmi: 29.4 });
    const bp = M.AssessmentService.buildProfile(data);
    const goals = new M.NutritionGoalsCalculator().calc(bp.profile);
    const report = new M.DiabetesRiskEvaluator().evaluate(
      new M.LabMetrics(Object.assign({}, data, { bmi: bp.profile.bmi })));
    const flt = new M.HardRuleFilter().filter(M.SERVICE.db.all(),
      report.diet_risk_level || report.risk_level, {});
    const allowed = flt.allowed.map(a => a.food);
    const checker = new M.ComplianceChecker();
    const planner = new M.RuleBasedMealPlanner();
    const week = new M.WeeklyMealPlanner().plan(
      goals, allowed, M.SERVICE.db, checker, new M.MealOptimizer(), planner, bp.profile.age % 9);
    return { goals, allowed, checker, planner, week, db: M.SERVICE.db, flt };
  })();

  const days = ctx.week.days;

  test("7 天 × 3 餐，结构完整且每餐都有油盐", () => {
    assert.equal(days.length, 7);
    for (const d of days) {
      assert.deepEqual(Object.keys(d.meals).sort(), ["breakfast", "dinner", "lunch"], d.label + " 餐次不全");
      for (const k of ["breakfast", "lunch", "dinner"]) {
        const names = d.meals[k].items.map(i => i.name);
        assert.ok(d.meals[k].items.length >= 5, d.label + k + " 条目过少");
        assert.ok(names.indexOf("植物油") >= 0, d.label + k + " 缺烹调用油");
        assert.ok(names.indexOf("食盐") >= 0, d.label + k + " 缺食盐");
      }
    }
  });

  test("七天共用同一套营养目标，能量不逐日漂移", () => {
    const kcal = days.map(d => d.compliance.totals.kcal);
    const target = ctx.goals.target_kcal;
    for (const k of kcal) {
      assert.ok(Math.abs(k - target) / target <= 0.10,
        "能量 " + k + " 偏离目标 " + target + " 超过 10%");
    }
    /* 日间极差应该远小于 10%，否则说明有些天是靠"凑"撞上的 */
    assert.ok(Math.max(...kcal) - Math.min(...kcal) < target * 0.06,
      "七天能量极差过大：" + Math.min(...kcal) + " ~ " + Math.max(...kcal));
  });

  test("周内去重：相邻两天的主食组合不完全相同", () => {
    const staplesOf = (d) => {
      const s = [];
      for (const k in d.meals) {
        for (const it of d.meals[k].items) {
          const f = ctx.db.get(it.name);
          if (f && f.category === "staple" && s.indexOf(it.name) < 0) s.push(it.name);
        }
      }
      return s.sort();
    };
    for (let i = 1; i < days.length; i++) {
      const a = staplesOf(days[i - 1]).join("|");
      const b = staplesOf(days[i]).join("|");
      assert.notEqual(a, b, days[i].label + " 与前一天主食完全相同");
    }
  });

  test("周食谱不含任何被白名单剔除的食物", () => {
    const banned = new Set(ctx.flt.excluded.map(e => e.name));
    for (const d of days) {
      for (const k in d.meals) {
        for (const it of d.meals[k].items) {
          assert.equal(banned.has(it.name), false, d.label + " 出现被剔除的食物：" + it.name);
        }
      }
    }
  });

  test("采购清单克数 = 21 餐实际用量之和", () => {
    const sum = {};
    for (const d of days) {
      for (const k in d.meals) {
        for (const it of d.meals[k].items) sum[it.name] = (sum[it.name] || 0) + it.portion_g;
      }
    }
    const listed = {};
    for (const g of ctx.week.shopping.groups) {
      for (const it of g.items) listed[it.name] = it.grams;
    }
    assert.deepEqual(Object.keys(listed).sort(), Object.keys(sum).sort(), "清单与食谱的食材集合不一致");
    for (const name in sum) {
      assert.ok(Math.abs(listed[name] - sum[name]) < 0.2,
        name + " 清单 " + listed[name] + " g 与食谱合计 " + sum[name] + " g 不符");
    }
  });

  test("采购量按规格 / 粒度向上取整，不给出零散数字", () => {
    for (const g of ctx.week.shopping.groups) {
      for (const it of g.items) {
        if (/^约 \d+ (个|盒|杯)/.test(it.buy)) continue;   /* 鸡蛋、牛奶这类按包装走 */
        const m = /^≈ (\d+) g$/.exec(it.buy);
        assert.ok(m || /^≈ [\d.]+ kg$/.test(it.buy), it.name + " 采购量格式异常：" + it.buy);
        if (!m) continue;
        const f = ctx.db.get(it.name);
        const step = (f.category === "oil" || f.category === "condiment") ? 5
                   : (f.category === "nut" ? 25 : 50);
        assert.equal(Number(m[1]) % step, 0, it.name + " 未按 " + step + " g 取整：" + it.buy);
        assert.ok(Number(m[1]) >= it.grams, it.name + " 采购量小于实际用量");
      }
    }
  });

  test("周汇总的达标率与逐日核算结果一致", () => {
    let rows = 0, passed = 0, full = 0;
    for (const d of days) {
      const judged = d.compliance.rows.filter(r => r.status === "达标" || r.status === "偏差");
      rows += judged.length;
      passed += judged.filter(r => r.status === "达标").length;
      if (judged.length && judged.every(r => r.status === "达标")) full++;
    }
    const s = ctx.week.summary;
    assert.equal(s.row_pass_rate, M.round1(passed / rows * 100));
    assert.equal(s.full_days, full);
    assert.equal(s.item_count, days.reduce((n, d) => n + d.used_foods.length, 0));
  });

  test("每餐用盐量一致，且按最终食物反推（refreshSalt 幂等）", () => {
    for (const d of days) {
      const salts = ["breakfast", "lunch", "dinner"].map(k =>
        d.meals[k].items.find(i => i.name === "食盐").portion_g);
      assert.equal(new Set(salts).size, 1, d.label + " 三餐用盐量不一致：" + salts.join("/"));
      assert.ok(salts[0] >= 0.3 && salts[0] <= 1.5, "单餐用盐 " + salts[0] + " g 超出 [0.3, 1.5]");
    }
    /* 再算一遍不应改变结果：否则说明盐量依赖调用次数而不是食谱本身 */
    const before = JSON.stringify(days.map(d => d.meals.breakfast.items.find(i => i.name === "食盐").portion_g));
    for (const d of days) M.refreshSalt({ meals: d.meals }, ctx.goals, ctx.allowed, ctx.planner);
    const after = JSON.stringify(days.map(d => d.meals.breakfast.items.find(i => i.name === "食盐").portion_g));
    assert.equal(before, after);
  });
});
