/**
 * A5 · CGM 血糖监测的边界用例
 * ---------------------------------------------------------------------------
 * 跑法：node --test tests/*.test.js
 *
 * 这一组重点钉住四件事：
 *   1. 区间切点的闭开关系（3.9 和 10.0 算在目标内，这一点最容易写错）
 *   2. TIR 是"时间占比"而不是"点数占比"（漏读/采样不均时二者不同）
 *   3. 解析层的容错不能变成静默吞数据（跳过的行必须报出来）
 *   4. 三条临床解读规则各自在什么条件下触发
 */
"use strict";

const { test, describe } = require("node:test");
const assert = require("node:assert/strict");
const { loadLogic } = require("../lib/load-logic");

const M = loadLogic();
const A = new M.CgmAnalyzer();

/* 构造等间隔序列 */
function series(vals, startISO, stepMin) {
  const t0 = Date.parse(startISO || "2026-03-01T00:00:00");
  const step = (stepMin || 15) * 60000;
  return vals.map((v, i) => ({ t: t0 + i * step, v: v }));
}

describe("血糖区间切点（闭区间最容易写错的地方）", () => {
  test("3.9 与 10.0 都算在目标范围内", () => {
    const r = A.analyze(series([3.9, 10.0, 3.9, 10.0]));
    assert.equal(r.tir, 100);
    assert.equal(r.tbr, 0);
    assert.equal(r.tar, 0);
  });

  test("3.89 归入低血糖，10.01 归入高血糖", () => {
    assert.equal(A.analyze(series([3.89, 3.89])).tbr, 100);
    assert.equal(A.analyze(series([10.01, 10.01])).tar, 100);
  });

  test("3.0 属于低血糖但不算严重低血糖，2.99 才算", () => {
    const at3 = A.analyze(series([3.0, 3.0]));
    assert.equal(at3.tbr, 100);
    assert.equal(at3.very_low, 0, "3.0 是低血糖的下界，不应计入 <3.0");

    const below = A.analyze(series([2.99, 2.99]));
    assert.equal(below.very_low, 100);
    assert.equal(below.tbr, 100, "严重低血糖要同时计入 TBR 总量");
  });

  test("13.9 不算显著高血糖，13.91 才算", () => {
    assert.equal(A.analyze(series([13.9, 13.9])).very_high, 0);
    assert.equal(A.analyze(series([13.91, 13.91])).very_high, 100);
  });

  test("五段占比加起来是 100%", () => {
    const r = A.analyze(series([2.5, 3.5, 6.0, 12.0, 15.0, 7.0]));
    const sum = r.very_low + r.low + r.in_range + r.high + r.very_high;
    assert.ok(Math.abs(sum - 100) < 0.5, "合计 " + sum);
  });
});

describe("TIR 是时间占比，不是点数占比", () => {
  /* 低血糖段跨度 11.5 小时但只有 24 个点（30 min 一个），
     高血糖段跨度 5 小时却有 100 个点（3 min 一个）。
     按点数算低血糖只占 19.4%，按时间算应该接近 70%。 */
  const sparseLow = series(new Array(24).fill(3.5), "2026-03-01T00:00:00", 30);
  const denseHigh = series(new Array(100).fill(12.0), "2026-03-01T12:00:00", 3);
  const mixed = sparseLow.concat(denseHigh);

  test("按时间加权后，稀疏但持续更久的低血糖被正确计入", () => {
    const r = A.analyze(mixed);
    assert.ok(r.tbr > 60, "按时间算 TBR 应接近 70%，实际 " + r.tbr);
    assert.ok(Math.abs(r.tbr - 70.6) < 3, "期望约 70.6%，实际 " + r.tbr);
    assert.ok(r.tar < 35, "按点数算 TAR 会是 80%，按时间应低于 35%，实际 " + r.tar);
  });

  test("等间隔采样时，时间加权退化为点数占比", () => {
    const r = A.analyze(series([6.0, 6.0, 12.0, 12.0], "2026-03-01T00:00:00", 15));
    assert.equal(r.tir, 50);
    assert.equal(r.tar, 50);
  });
});

describe("CSV 解析容错", () => {
  test("标准两列 + 表头", () => {
    const p = A.parse("时间,血糖(mmol/L)\n2026-03-01 08:00,6.2\n2026-03-01 08:15,6.8");
    assert.equal(p.series.length, 2);
    assert.equal(p.skipped.length, 0);
    assert.equal(p.series[0].v, 6.2);
  });

  test("斜杠日期与制表符分隔", () => {
    const p = A.parse("2026/03/01 08:00\t6.2\n2026/03/01 08:15\t6.8");
    assert.equal(p.series.length, 2);
  });

  test("只有时刻时补今天的日期", () => {
    const p = A.parse("08:00,6.2\n08:15,6.8");
    assert.equal(p.series.length, 2);
    const d = new Date(p.series[0].t);
    assert.equal(d.getHours(), 8);
  });

  test("无法解析的行被跳过并计数，而不是静默丢弃", () => {
    const p = A.parse("2026-03-01 08:00,6.2\n坏行\n2026-03-01 08:15,abc\n2026-03-01 08:30,6.9");
    assert.equal(p.series.length, 2);
    assert.equal(p.skipped.length, 2, "两行脏数据都要报出来");
  });

  test("识别 mg/dL 并换算为 mmol/L", () => {
    const p = A.parse("2026-03-01 08:00,112\n2026-03-01 08:15,126");
    assert.equal(p.unit_fixed, true);
    assert.ok(Math.abs(p.series[0].v - 112 / 18.016) < 0.01);
  });

  test("超出 0.5~40 的读数被剔除", () => {
    const p = A.parse("2026-03-01 08:00,6.2\n2026-03-01 08:15,99\n2026-03-01 08:30,6.9");
    assert.equal(p.series.length, 2);
  });

  test("完全没有有效数据时抛错，而不是返回空结果", () => {
    assert.throws(() => A.parse("这不是数据\n随便写点"), /没有解析到有效读数/);
  });

  test("乱序时间戳会被排序", () => {
    const p = A.parse("2026-03-01 09:00,7.0\n2026-03-01 08:00,6.0");
    assert.ok(p.series[0].t < p.series[1].t);
  });
});

describe("衍生指标", () => {
  test("GMI 按公式 3.31 + 0.02392 × 平均血糖(mg/dL) 计算", () => {
    const r = A.analyze(series(new Array(20).fill(7.0)));
    const expect = Math.round((3.31 + 0.02392 * 7.0 * 18.016) * 10) / 10;
    assert.equal(r.gmi, expect);
  });

  test("CV = SD / 均值，恒定血糖时 CV 为 0", () => {
    const r = A.analyze(series(new Array(20).fill(6.0)));
    assert.equal(r.cv, 0);
    assert.equal(r.sd, 0);
  });

  test("数据完整率：等间隔无缺失时为 100%", () => {
    const vals = new Array(24 * 4).fill(6.0);      /* 24h，15min 间隔 */
    const r = A.analyze(series(vals, "2026-03-01T00:00:00", 15));
    assert.equal(r.completeness, 100);
    assert.equal(r.interval_min, 15);
  });

  test("读数少于 2 条直接抛错", () => {
    assert.throws(() => A.analyze([]), /读数太少/);
    assert.throws(() => A.analyze(series([6.0])), /读数太少/);
  });
});

describe("分时段归属", () => {
  test("05:59 归夜间，06:00 归早餐前后", () => {
    const t0 = Date.parse("2026-03-01T00:00:00");
    const s = [
      { t: t0 + 5 * 3600000 + 59 * 60000, v: 3.5 },   /* 05:59 夜间，低于 3.9 */
      { t: t0 + 6 * 3600000, v: 12.0 },               /* 06:00 早餐前后，高于 10 */
    ];
    const r = A.analyze(s);
    const night = r.buckets.find(b => b.key === "night");
    const morning = r.buckets.find(b => b.key === "morning");
    assert.equal(night.tir, 0, "夜间的 3.5 低于目标下限，TIR 应为 0");
    assert.equal(morning.tir, 0, "早餐时段的 12.0 高于目标上限，TIR 应为 0");
    assert.equal(night.mean, M.round1(3.5));
    assert.equal(morning.mean, M.round1(12.0));
    /* 同一个 3.5 必须同时算进全天的 TBR，不能只在分时段里出现 */
    assert.ok(r.tbr > 0, "分时段判定的低血糖也要进全天 TBR");
  });

  test("没有读数的时段返回 null 而不是 0（0 会被误读成「全都不达标」）", () => {
    const r = A.analyze(series(new Array(12).fill(6.0), "2026-03-01T00:00:00", 15));
    const evening = r.buckets.find(b => b.key === "evening");
    assert.equal(evening.tir, null);
    assert.equal(evening.n, 0);
  });
});

describe("AGP 分位带", () => {
  test("同一小时的读数按 p5/p25/p50/p75/p95 排序取值", () => {
    /* 8 点这一小时放 5 个值，验证中位数取中间那个 */
    const t0 = Date.parse("2026-03-01T08:00:00");
    const s = [5.0, 6.0, 7.0, 8.0, 9.0].map((v, i) => ({ t: t0 + i * 60000, v: v }));
    const r = A.analyze(s);
    const h8 = r.agp[8];
    assert.equal(h8.n, 5);
    assert.equal(h8.p50, 7.0);
    assert.equal(h8.p5, 5.2);
    assert.equal(h8.p95, 8.8);
  });

  test("无数据的小时分位值为 null", () => {
    const r = A.analyze(series(new Array(4).fill(6.0), "2026-03-01T00:00:00", 15));
    assert.equal(r.agp[12].p50, null);
    assert.equal(r.agp[12].n, 0);
  });
});

describe("临床解读规则", () => {
  test("TBR ≥ 4% 时低血糖优先，压过高血糖", () => {
    /* 一半低血糖一半高血糖：TIR 0，TBR 50% */
    const r = A.analyze(series([3.5, 12.0, 3.5, 12.0]));
    assert.equal(r.verdict.level, "需关注");
    assert.match(r.verdict.text, /低血糖/);
    assert.ok(r.advice[0].indexOf("低血糖优先处理") >= 0, "第一条建议必须是低血糖");
  });

  test("TIR 与 TAR 都合格时判定达标", () => {
    const r = A.analyze(series(new Array(40).fill(6.5)));
    assert.equal(r.verdict.level, "达标");
    assert.match(r.advice[0], /各项指标均在共识目标内/);
  });

  test("TIR < 70% 时给出 TIR 专项建议", () => {
    /* 40% 高血糖：TIR 60%，明确低于 70% 的目标 */
    const vals = new Array(60).fill(6.5).concat(new Array(40).fill(11.5));
    const r = A.analyze(series(vals));
    assert.ok(r.tir < 70, "TIR 应低于 70%，实际 " + r.tir);
    assert.ok(r.advice.some(a => a.indexOf("TIR") >= 0));
  });

  test("出现严重低血糖读数（<3.0）即使占比未超 1% 也要单独提示", () => {
    /* 200 点里放 1 个 2.5 → very_low ≈ 0.5% */
    const vals = new Array(199).fill(6.5);
    vals.push(2.5);
    const r = A.analyze(series(vals));
    assert.ok(r.very_low > 0 && r.very_low < 1);
    assert.ok(r.advice.some(a => a.indexOf("严重低血糖读数") >= 0),
      "有严重低血糖就必须提示，不能因为占比小就放过");
  });

  test("最差时段会被点名（读数足够的时段才参与）", () => {
    /* 早餐后全高、其余全正常，各时段都给足读数 */
    const t0 = Date.parse("2026-03-01T00:00:00");
    const s = [];
    for (let h = 0; h < 24; h++) {
      for (let k = 0; k < 4; k++) {
        const v = (h >= 6 && h < 10) ? 13.0 : 6.5;
        s.push({ t: t0 + h * 3600000 + k * 15 * 60000, v: v });
      }
    }
    const r = A.analyze(s);
    const worst = r.advice.find(a => a.indexOf("最需要干预的时段") >= 0);
    assert.ok(worst && worst.indexOf("早餐前后") >= 0, "应点名早餐时段，实际：" + worst);
  });
});

describe("仿真数据（示例必须可复现）", () => {
  test("同 seed 两次生成完全一致，不同 seed 有差异", () => {
    const a = new M.CgmSimulator(2026).generate("postprandial", 7);
    const b = new M.CgmSimulator(2026).generate("postprandial", 7);
    assert.equal(JSON.stringify(a.series), JSON.stringify(b.series), "同 seed 必须可复现");

    const c = new M.CgmSimulator(7).generate("postprandial", 7);
    assert.notEqual(JSON.stringify(a.series), JSON.stringify(c.series));
  });

  test("三种模式的临床特征各不相同", () => {
    const well = A.analyze(new M.CgmSimulator().generate("well", 7).series);
    const post = A.analyze(new M.CgmSimulator().generate("postprandial", 7).series);
    const noct = A.analyze(new M.CgmSimulator().generate("nocturnal", 7).series);

    assert.ok(well.tir > post.tir, "「控制良好」的 TIR 应高于「餐后高血糖」");
    assert.ok(post.tar > 25, "「餐后高血糖」样本的 TAR 应超标");
    assert.ok(noct.tbr >= 4, "「夜间低血糖」样本的 TBR 必须真的超标，实际 " + noct.tbr);
    assert.equal(noct.verdict.level, "需关注", "夜间低血糖样本应触发低血糖优先");
  });

  test("CSV 导出可被自己的解析器读回", () => {
    const sim = new M.CgmSimulator().generate("well", 2);
    const csv = new M.CgmSimulator().toCsv(sim);
    const p = A.parse(csv);
    assert.equal(p.series.length, sim.series.length, "导出→解析应无损");
    assert.ok(Math.abs(p.series[0].v - sim.series[0].v) < 0.05);
  });
});
