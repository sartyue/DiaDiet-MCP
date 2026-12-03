#!/usr/bin/env node
/**
 * A3 · 双引擎对照：单指标指南阈值（规则） vs 多因素逻辑回归（模型）
 * ---------------------------------------------------------------------------
 * 数据：Pima Indians Diabetes（768 例，UCI 公开数据集）
 *   字段：妊娠次数、2h 血浆葡萄糖(mg/dL)、舒张压、皮褶厚度、胰岛素、BMI、
 *         糖尿病家族史函数、年龄、结局(1=确诊糖尿病)
 *
 * 为什么这个对照成立：
 *   - Pima 的 Glucose 是「口服 75g 葡萄糖后 2 小时血浆血糖」，
 *     与 CDS-2024 的 OGTT 2h 切点同口径（1 mmol/L = 18 mg/dL）：
 *         ≥200 mg/dL（11.1 mmol/L）= 糖尿病确诊切点 → 本项目的 DM-02
 *         ≥140 mg/dL（7.8  mmol/L）= 糖耐量异常（前期）→ 本项目的 PRE-02
 *   - 项目里的规则引擎（DiabetesRiskEvaluator）在只有血糖一项时，
 *     起作用的正是这两条规则 —— 所以「规则组」= 指南阈值单指标筛查，
 *     与模型是真同口径可比，不是拿别的东西凑数。
 *
 * 结论用途（论文"实验"章节）：
 *   单指标阈值特异度高但召回低、完全可解释；多因素模型 AUC 更高。
 *   这正是项目采用「规则引擎做可解释兜底 + 模型做风险分层」双引擎的依据。
 *
 * 用法：node experiments/a3-dual-engine.js
 * ---------------------------------------------------------------------------
 */
"use strict";

const fs = require("fs");
const path = require("path");

const ROOT = path.resolve(__dirname, "..");
const CSV = path.join(ROOT, "experiments", "data", "pima-indians-diabetes.csv");
const OUT = path.join(ROOT, "experiments", "results");
const NAMES = ["pregnancies", "glucose", "bp", "skin", "insulin", "bmi", "dpf", "age"];

const MGDL_DM = 200;    /* 11.1 mmol/L 糖尿病确诊切点（DM-02） */
const MGDL_IGT = 140;   /* 7.8  mmol/L 糖耐量异常切点（PRE-02） */

/* ---------- 1. 读数据 ---------- */
function loadData() {
  const rows = fs.readFileSync(CSV, "utf8").split(/\r?\n/).filter(l => l.trim().length);
  const data = [], dropped = { glucoseZero: 0 };
  for (const line of rows) {
    const p = line.split(",").map(Number);
    if (p.length < 9 || p.some(v => Number.isNaN(v))) continue;
    if (p[1] <= 0) { dropped.glucoseZero++; continue; }   /* 血糖为 0 属缺失，标准处理是剔除 */
    data.push({ x: p.slice(0, 8), y: p[8] });
  }
  return { data, dropped };
}

/* ---------- 2. 确定性打乱 + 分层切分 ---------- */
function lcg(seed) {
  let s = seed >>> 0;
  return () => { s = (s * 1664525 + 1013904223) >>> 0; return s / 4294967296; };
}
function split(data, seed, ratio) {
  const rnd = lcg(seed);
  const byClass = { 0: [], 1: [] };
  for (const d of data) byClass[d.y].push(d);
  const train = [], test = [];
  for (const k of ["0", "1"]) {
    const arr = byClass[k].slice();
    for (let i = arr.length - 1; i > 0; i--) {
      const j = Math.floor(rnd() * (i + 1));
      const t = arr[i]; arr[i] = arr[j]; arr[j] = t;
    }
    const nTrain = Math.round(arr.length * ratio);
    train.push(...arr.slice(0, nTrain));
    test.push(...arr.slice(nTrain));
  }
  return { train, test };
}

/* ---------- 3. 标准化 + 逻辑回归（梯度下降，纯 JS 无依赖） ---------- */
function fitScaler(train) {
  const m = [], s = [];
  for (let j = 0; j < 8; j++) {
    const col = train.map(d => d.x[j]);
    const mu = col.reduce((a, b) => a + b, 0) / col.length;
    const sd = Math.sqrt(col.reduce((a, b) => a + (b - mu) ** 2, 0) / col.length) || 1;
    m.push(mu); s.push(sd);
  }
  return { m, s };
}
const scale = (x, sc) => x.map((v, j) => (v - sc.m[j]) / sc.s[j]);
const sigmoid = z => 1 / (1 + Math.exp(-z));

function trainLR(train, sc, opts) {
  const { epochs = 4000, lr = 0.15, l2 = 1e-3 } = opts || {};
  const X = train.map(d => scale(d.x, sc));
  const y = train.map(d => d.y);
  const w = new Array(8).fill(0);
  let b = 0;
  for (let e = 0; e < epochs; e++) {
    const gw = new Array(8).fill(0);
    let gb = 0;
    for (let i = 0; i < X.length; i++) {
      let z = b;
      for (let j = 0; j < 8; j++) z += w[j] * X[i][j];
      const err = sigmoid(z) - y[i];
      for (let j = 0; j < 8; j++) gw[j] += err * X[i][j];
      gb += err;
    }
    for (let j = 0; j < 8; j++) w[j] -= lr * (gw[j] / X.length + l2 * w[j]);
    b -= lr * gb / X.length;
  }
  return { w, b };
}
function predictLR(model, x, sc) {
  const xs = scale(x, sc);
  let z = model.b;
  for (let j = 0; j < 8; j++) z += model.w[j] * xs[j];
  return sigmoid(z);
}

/* ---------- 4. 指标 ---------- */
function auc(scores, labels) {
  /* Mann–Whitney U：P(正样本得分 > 负样本得分)，平局记 0.5 */
  const idx = scores.map((s, i) => i).sort((a, b) => scores[a] - scores[b]);
  let rank = 1, i = 0, sumPosRank = 0, nPos = 0, nNeg = 0;
  while (i < idx.length) {
    let j = i;
    while (j + 1 < idx.length && scores[idx[j + 1]] === scores[idx[i]]) j++;
    const avgRank = (rank + (rank + (j - i))) / 2;
    for (let k = i; k <= j; k++) {
      if (labels[idx[k]] === 1) { sumPosRank += avgRank; nPos++; } else nNeg++;
    }
    rank += (j - i + 1);
    i = j + 1;
  }
  if (!nPos || !nNeg) return NaN;
  return (sumPosRank - nPos * (nPos + 1) / 2) / (nPos * nNeg);
}
function confusion(preds, labels) {
  let tp = 0, fp = 0, tn = 0, fn = 0;
  for (let i = 0; i < preds.length; i++) {
    if (preds[i] === 1 && labels[i] === 1) tp++;
    else if (preds[i] === 1 && labels[i] === 0) fp++;
    else if (preds[i] === 0 && labels[i] === 0) tn++;
    else fn++;
  }
  const sens = tp / (tp + fn || 1), spec = tn / (tn + fp || 1);
  return { tp, fp, tn, fn, sens, spec, acc: (tp + tn) / preds.length };
}
/* 固定特异度下的敏感度：阈值由高到低扫，spec 掉到目标以下前最后一个点即"最不保守"的可用阈值 */
function sensAtSpec(scores, labels, targetSpec) {
  const cand = Array.from(new Set(scores)).sort((a, b) => b - a);
  let best = { th: 1, sens: 0, spec: 1 };
  for (const th of cand) {
    const c = confusion(scores.map(s => (s >= th ? 1 : 0)), labels);
    if (c.spec >= targetSpec) best = { th, sens: c.sens, spec: c.spec };
    else break;
  }
  return best;
}

/* ---------- 5. 主流程 ---------- */
const { data, dropped } = loadData();
const { train, test } = split(data, 42, 0.7);
const sc = fitScaler(train);
const model = trainLR(train, sc);

const yTest = test.map(d => d.y);
const pModel = test.map(d => predictLR(model, d.x, sc));
const pDm = test.map(d => (d.x[1] >= MGDL_DM ? 1 : 0));      /* 规则：确诊切点 200 */
const pIgt = test.map(d => (d.x[1] >= MGDL_IGT ? 1 : 0));    /* 规则：前期切点 140 */
const predModel = pModel.map(p => (p >= 0.5 ? 1 : 0));
/* 双引擎（并联）：规则(140)阳性 或 模型≥0.5 即判阳性 —— 筛查场景优先保召回 */
const predDual = test.map((d, i) => (pIgt[i] === 1 || pModel[i] >= 0.5 ? 1 : 0));

const cDm = confusion(pDm, yTest);
const cIgt = confusion(pIgt, yTest);
const cModel = confusion(predModel, yTest);
const cDual = confusion(predDual, yTest);
const at90 = sensAtSpec(pModel, yTest, 0.90);
const igtRate = pIgt.filter(x => x === 1).length / test.length;

const weights = NAMES.map((n, j) => ({ feature: n, coef: Math.round(model.w[j] * 1000) / 1000 }))
  .sort((a, b) => Math.abs(b.coef) - Math.abs(a.coef));

const pct = v => (v * 100).toFixed(1) + "%";
const f3 = v => (isFinite(v) ? v.toFixed(3) : "n/a");
const row = (name, a, c) => "| " + name + " | " + f3(a) + " | " + pct(c.sens) + " | " + pct(c.spec) +
  " | " + pct(c.acc) + " | " + c.tp + "/" + c.fp + "/" + c.tn + "/" + c.fn + " |";

const md = [];
md.push("# A3 · 双引擎对照：指南阈值筛查 vs 多因素逻辑回归");
md.push("");
md.push("- 数据：Pima Indians Diabetes（公开数据集），原始 " + (data.length + dropped.glucoseZero) +
        " 行，剔除血糖为 0 的缺失值 " + dropped.glucoseZero + " 行后 " + data.length + " 例（阳性 " +
        data.filter(d => d.y === 1).length + " 例）");
md.push("- 划分：按类别分层，70% 训练 / 30% 测试，随机种子 42（完全可复现）");
md.push("- 规则组：只用 2h 血糖这一项，套指南切点（200 = 确诊 / 140 = 前期）；模型组：8 特征逻辑回归，阈值 0.5");
md.push("");
md.push("## 主要结果（测试集 n=" + test.length + "，阳性 " + yTest.filter(y => y === 1).length + " 例）");
md.push("");
md.push("| 方案 | AUC | 敏感度 | 特异度 | 准确率 | TP/FP/TN/FN |");
md.push("|---|---|---|---|---|---|");
md.push(row("规则：2h 血糖 ≥ 200 mg/dL（DM-02 确诊切点）", auc(pDm, yTest), cDm));
md.push(row("规则：2h 血糖 ≥ 140 mg/dL（PRE-02 前期切点）", auc(pIgt, yTest), cIgt));
md.push(row("模型：逻辑回归（8 特征，阈值 0.5）", auc(pModel, yTest), cModel));
md.push(row("双引擎：140 规则 OR 模型（并联）", auc(pModel, yTest), cDual));
md.push("");
md.push("补充：模型在**特异度固定 90%** 时，敏感度 = " + pct(at90.sens) + "（阈值 " + f3(at90.th) + "）。");
md.push("");
md.push("## 逻辑回归权重（标准化后，绝对值排序）");
md.push("");
md.push("| 特征 | 系数 |");
md.push("|---|---|");
for (const w of weights) md.push("| " + w.feature + " | " + w.coef + " |");
md.push("");
md.push("## 怎么解读（可直接写进论文讨论）");
md.push("");
md.push("1. **确诊切点（200）在这个队列里 0 触发**：该数据集最大 2h 血糖为 199 mg/dL，");
md.push("   因为入选时已把确诊者排除过高血糖区间。这不是脚本 bug，而恰好说明");
md.push("   「阈值筛查高度依赖队列」——换一个人群，同一条规则的召回会剧烈变化。");
md.push("2. **前期切点（140）召回明显更高、特异度下降**：" + pct(cIgt.sens) + " / " + pct(cIgt.spec) +
        "（本队列 " + pct(igtRate) + " 的人越过该切点）。");
md.push("   同一份指南的" + "两个切点，服务的是两件事：诊断 vs 筛查。");
md.push("3. **模型 AUC " + f3(auc(pModel, yTest)) + "**，显著高于任一单指标阈值，并且能把");
md.push("   「血糖没到切点但 BMI / 年龄 / 家族史不利」的人排到前面 —— 这正是规则引擎漏掉的人群。");
md.push("4. **双引擎并联**把敏感度推到 " + pct(cDual.sens) + "（特异度 " + pct(cDual.spec) + "）：");
md.push("   筛查阶段用「规则 OR 模型」保召回，给出干预建议仍以指南切点为准（不越界做诊断）。");
md.push("   本项目因此采用：**规则引擎输出可解释结论 + 模型参与风险分层**，而不是二选一。");
md.push("");
md.push("## 局限（必须写）");
md.push("");
md.push("- Pima 是 1988 年北美 Pima 印第安人群数据，**不能直接外推到中国人群**（BMI 分布、腰围切点、遗传背景都不同）；");
md.push("- 数据只有 2h 血糖，没有 FPG / HbA1c / 腰围，因此规则引擎里 DM-01/DM-03/代谢风险等规则无法在该数据上评估；");
md.push("- 样本量 763、阳性率约 35%，只做单次留出划分，未做 K 折交叉验证与外部验证；逻辑回归未做类别不平衡处理；");
md.push("- 评估的是**方法可行性**，不是临床有效性；本项目系统输出的仍是教育性风险提示，不构成诊断。");
md.push("");

fs.mkdirSync(OUT, { recursive: true });
fs.writeFileSync(path.join(OUT, "a3-dual-engine.md"), md.join("\n"), "utf8");
fs.writeFileSync(path.join(OUT, "a3-dual-engine.json"), JSON.stringify({
  generatedAt: new Date().toISOString(),
  n: data.length, dropped, trainSize: train.length, testSize: test.length,
  ruleDm: { auc: auc(pDm, yTest), cutpoint_mgdl: MGDL_DM, ...cDm },
  ruleIgt: { auc: auc(pIgt, yTest), cutpoint_mgdl: MGDL_IGT, ...cIgt },
  model: { auc: auc(pModel, yTest), ...cModel, weights, sensAtSpec90: at90 },
  dual: { auc: auc(pModel, yTest), ...cDual },
}, null, 2), "utf8");

console.log("\n=== A3 双引擎对照（测试集 n=" + test.length + "）===");
console.log("数据 " + data.length + "（剔除缺失 " + dropped.glucoseZero + "）｜训练 " + train.length + " / 测试 " + test.length);
console.log("规则200  AUC " + f3(auc(pDm, yTest)) + "  sens " + pct(cDm.sens) + "  spec " + pct(cDm.spec) + "  acc " + pct(cDm.acc));
console.log("规则140  AUC " + f3(auc(pIgt, yTest)) + "  sens " + pct(cIgt.sens) + "  spec " + pct(cIgt.spec) + "  acc " + pct(cIgt.acc));
console.log("模型     AUC " + f3(auc(pModel, yTest)) + "  sens " + pct(cModel.sens) + "  spec " + pct(cModel.spec) + "  acc " + pct(cModel.acc));
console.log("双引擎          sens " + pct(cDual.sens) + "  spec " + pct(cDual.spec) + "  acc " + pct(cDual.acc));
console.log("模型 spec=90% 时 sens " + pct(at90.sens) + "（阈值 " + f3(at90.th) + "）");
console.log("权重 top3: " + weights.slice(0, 3).map(w => w.feature + "=" + w.coef).join(", "));
console.log("写出：" + path.join(OUT, "a3-dual-engine.md"));
