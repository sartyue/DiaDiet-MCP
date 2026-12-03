/**
 * 导出前后端对拍数据
 * ---------------------------------------------------------------------------
 * 跑法：node experiments/export-parity.js
 * 产物：backend/src/test/resources/parity.json
 *
 * 用途：Java 移植版必须和前端算法算出同一个数字。
 * 这里用前端那份代码（lib/load-logic.js 从 index.html 切出来）跑一批病例，
 * 把关键输出固化成"期望值"，Java 的 ParityTest 再跑同样输入逐字段比对。
 *
 * 刻意不比对文案：中文描述里的数字格式化方式（toFixed vs String.format）不影响医学结论，
 * 但**数值、状态判定、食物选择、份量克数**必须逐项一致——那才是算法的实质。
 */
"use strict";

const fs = require("fs");
const path = require("path");
const { loadLogic } = require("../lib/load-logic");

const M = loadLogic();

const CASES = [
  {
    name: "正常年轻男性",
    input: { age: 28, sex: "male", height_cm: 175, weight_kg: 68, activity: "moderate",
             fpg: 5.2, hba1c: 5.4, waist: 80 },
  },
  {
    name: "空腹血糖受损（前期）",
    input: { age: 52, sex: "male", height_cm: 172, weight_kg: 78, activity: "light",
             fpg: 6.4, hba1c: 5.9, waist: 92 },
  },
  {
    name: "新诊断（FPG 达切点）",
    input: { age: 45, sex: "male", height_cm: 170, weight_kg: 85, activity: "light",
             fpg: 7.4, ogtt_2h: 12.0, hba1c: 7.1, waist: 96 },
  },
  {
    name: "OGTT 11.1 精确切点",
    input: { age: 50, sex: "female", height_cm: 160, weight_kg: 62, activity: "light",
             ogtt_2h: 11.1, waist: 84 },
  },
  {
    name: "HbA1c 6.5 精确切点",
    input: { age: 58, sex: "female", height_cm: 158, weight_kg: 66, activity: "sedentary",
             hba1c: 6.5, waist: 88 },
  },
  {
    name: "随机血糖 11.1 有症状",
    input: { age: 40, sex: "male", height_cm: 168, weight_kg: 70, activity: "light",
             random_glucose: 11.1, symptoms: true, waist: 86 },
  },
  {
    name: "随机血糖 11.1 无症状（只提示）",
    input: { age: 40, sex: "male", height_cm: 168, weight_kg: 70, activity: "light",
             random_glucose: 11.1, symptoms: false, waist: 86 },
  },
  {
    name: "血糖正常但肥胖（代谢维度拉高饮食限制）",
    input: { age: 33, sex: "male", height_cm: 175, weight_kg: 98, activity: "sedentary",
             fpg: 5.3, hba1c: 5.5, waist: 104 },
  },
  {
    name: "空腹血糖 7.4 但未确认空腹",
    input: { age: 47, sex: "male", height_cm: 170, weight_kg: 76, activity: "light",
             fpg: 7.4, fasting_confirmed: false, waist: 90 },
  },
  {
    name: "高血压合并（限钠）",
    input: { age: 62, sex: "female", height_cm: 158, weight_kg: 68, activity: "light",
             fpg: 6.8, hba1c: 6.2, waist: 90, htn: true },
  },
  {
    name: "三合并症叠加 + 限嘌呤",
    input: { age: 68, sex: "male", height_cm: 168, weight_kg: 72, activity: "sedentary",
             fpg: 8.2, hba1c: 8.0, waist: 95, htn: true, hyperlipid: true, ckd: true, limit_purine: true },
  },
  {
    name: "低能量方案（女性久坐减重）",
    input: { age: 30, sex: "female", height_cm: 155, weight_kg: 72, activity: "sedentary",
             fpg: 5.6, waist: 88 },
  },
];

(async () => {
  const cases = [];
  for (const c of CASES) {
    const r = await M.SERVICE.run(c.input);
    const meals = {};
    for (const k of Object.keys(r.meal_plan.meals)) {
      meals[k] = r.meal_plan.meals[k].items.map(it => ({ name: it.name, portion_g: it.portion_g }));
    }
    cases.push({
      name: c.name,
      input: c.input,
      expected: {
        profile: { bmi: r.profile.bmi, height_cm: r.profile.height_cm, weight_kg: r.profile.weight_kg },
        report: {
          risk_level: r.report.risk_level,
          glycemic_risk: r.report.glycemic_risk,
          metabolic_risk: r.report.metabolic_risk,
          diet_risk_level: r.report.diet_risk_level,
          triggered_rules: r.report.triggered_rules,
        },
        goals: {
          bmr: r.nutrition_goals.bmr,
          tdee: r.nutrition_goals.tdee,
          target_kcal: r.nutrition_goals.target_kcal,
          carbs_g: r.nutrition_goals.carbs_g,
          protein_g: r.nutrition_goals.protein_g,
          fat_g: r.nutrition_goals.fat_g,
          fiber_g: r.nutrition_goals.fiber_g,
          sodium_mg: r.nutrition_goals.sodium_mg,
          sfa_g: r.nutrition_goals.sfa_g,
          chol_mg: r.nutrition_goals.chol_mg,
          meal_kcal: r.nutrition_goals.meal_kcal,
        },
        excluded_count: r.excluded_foods.length,
        totals: r.compliance.totals,
        weighted_gi: r.compliance.weighted_gi,
        daily_gl: r.compliance.daily_gl,
        rows: r.compliance.rows.map(x => ({ label: x.label, status: x.status, actual: x.actual })),
        meals,
      },
    });
    console.log(`  ✓ ${c.name}  能量 ${r.compliance.totals.kcal}/${r.nutrition_goals.target_kcal}  ` +
      `${r.report.risk_level}  达标 ${r.compliance.rows.filter(x => x.status === "达标").length}/${r.compliance.rows.length}`);
  }

  const out = {
    generated_at: new Date().toISOString(),
    note: "由 experiments/export-parity.js 从前端算法导出，供 Java 后端对拍使用",
    guide: M.T.GUIDELINE_VERSION,
    food_count: M.FOODS_RAW.length,
    cases,
  };
  const dest = path.join(__dirname, "..", "backend", "src", "test", "resources", "parity.json");
  fs.mkdirSync(path.dirname(dest), { recursive: true });
  fs.writeFileSync(dest, JSON.stringify(out, null, 1), "utf8");
  console.log(`\n已写出 ${cases.length} 个病例 → ${dest}`);
})().catch(e => { console.error(e); process.exit(1); });
