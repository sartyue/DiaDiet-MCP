/**
 * 从单文件应用里抽取纯逻辑层，供 Node 侧测试与实验复用
 * ---------------------------------------------------------------------------
 * 项目是"无构建工具的单文件前端"，算法都写在 deploy_full/index.html 的 <script> 里。
 * 为了不给测试再造一份算法副本（两份实现必然漂移），这里在运行时把逻辑段切出来求值，
 * 对外暴露与服务端同一套类：测试改的、跑的就是页面上跑的那份代码。
 *
 * 切分边界：从 `"use strict";` 开始，到「本地存储层」注释块之前。
 * 之后的代码依赖 DOM / localStorage，不参与 Node 测试。
 */
"use strict";

const fs = require("fs");
const path = require("path");

const ROOT = path.resolve(__dirname, "..");
const HTML = path.join(ROOT, "deploy_full", "index.html");

const EXPORTS = `return {
  SERVICE, T, FOODS_RAW, FoodDatabase, LabMetrics, DiabetesRiskEvaluator,
  NutritionGoalsCalculator, HardRuleFilter, RuleBasedMealPlanner, CATEGORY_CAPS, foodCapG,
  ComplianceChecker, MealOptimizer, LLMGenerator, validateLLMPlan,
  buildLLMUserPrompt, LLM_SYSTEM_PROMPT, AssessmentService, LEVEL_RANK,
  WeeklyMealPlanner, refreshSalt, CgmAnalyzer, CgmSimulator, CGM_CUT, CgmAnalyzer, CgmSimulator, CGM_CUT,
  pyround, round1, pynum, toFloat, toInt
};`;

function loadLogic(htmlPath) {
  const file = htmlPath || HTML;
  const src = fs.readFileSync(file, "utf8");
  const startMark = '"use strict";';
  const endMark = "本地存储层";
  const si = src.indexOf(startMark);
  const ei = src.lastIndexOf("/*", src.indexOf(endMark));
  if (si < 0 || ei < 0 || ei <= si) {
    throw new Error("未在 " + file + " 中找到逻辑层标记（\"use strict\"; … 本地存储层）");
  }
  const logic = src.slice(si, ei);
  return new Function(logic + "\n" + EXPORTS)();
}

module.exports = { loadLogic, ROOT, HTML };
