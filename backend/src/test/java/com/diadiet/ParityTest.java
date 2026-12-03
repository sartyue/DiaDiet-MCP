package com.diadiet;

import com.diadiet.model.ComplianceReport;
import com.diadiet.model.ComplianceReport.Row;
import com.diadiet.model.Food;
import com.diadiet.model.MealPlan;
import com.diadiet.model.MealPlan.MealItem;
import com.diadiet.model.NutritionGoals;
import com.diadiet.model.PatientInput;
import com.diadiet.service.AssessmentService;
import com.diadiet.service.AssessmentService.AssessmentResult;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 前后端一致性（对拍）测试。
 * <p>
 * 这是整个后端移植里<b>唯一真正重要</b>的测试：
 * 只要 Java 版和前端版对同一份输入给出不同结果，用户就会看到两套数字，
 * 那时候"哪个对"已经不重要了——项目失去可信度。
 * <p>
 * 期望值来自 {@code experiments/export-parity.js}（跑的是前端 index.html 里那份代码），
 * 前端算法改动后必须重新导出，否则这个测试会保护一个已经过时的结果。
 * <p>
 * 比对的字段刻意包含"食物选择与份量克数"，而不只是汇总数字：
 * 两份食谱可能总能量相同但内容完全不同，只比总量等于没比。
 */
@SpringBootTest
class ParityTest {

    @Autowired
    private AssessmentService service;

    @Autowired
    private ObjectMapper mapper;

    private static JsonNode parity;

    /** 浮点比较容差：双精度在不同 JVM / 不同累加顺序下可能出现末位差异。 */
    private static final double EPS = 1e-6;

    @BeforeAll
    static void loadFixture() throws Exception {
        try (InputStream in = new ClassPathResource("parity.json").getInputStream()) {
            parity = new ObjectMapper().readTree(in);
        }
        assertThat(parity.get("cases")).isNotEmpty();
    }

    @Test
    @DisplayName("食物库规模与前端一致")
    void foodCountMatches() {
        assertThat(service.database().size()).isEqualTo(parity.get("food_count").asInt());
    }

    @Test
    @DisplayName("12 个病例的风险等级、营养目标、食谱与达标率逐字段一致")
    void allCasesMatch() throws Exception {
        List<String> problems = new ArrayList<>();

        for (JsonNode c : parity.get("cases")) {
            String name = c.get("name").asText();
            PatientInput input = mapper.treeToValue(c.get("input"), PatientInput.class);
            AssessmentResult r = service.run(input);
            JsonNode e = c.get("expected");

            // ---------- 风险等级 ----------
            compare(problems, name, "report.risk_level",
                    e.at("/report/risk_level").asText(), r.report().riskLevel());
            compare(problems, name, "report.glycemic_risk",
                    e.at("/report/glycemic_risk").asText(), r.report().glycemicRisk());
            compare(problems, name, "report.metabolic_risk",
                    e.at("/report/metabolic_risk").asText(), r.report().metabolicRisk());
            compare(problems, name, "report.diet_risk_level",
                    e.at("/report/diet_risk_level").asText(), r.report().dietRiskLevel());

            List<String> expRules = new ArrayList<>();
            e.at("/report/triggered_rules").forEach(n -> expRules.add(n.asText()));
            compare(problems, name, "report.triggered_rules", expRules, r.report().triggeredRules());

            // ---------- 档案派生 ----------
            compareNum(problems, name, "profile.bmi",
                    e.at("/profile/bmi").asDouble(), r.profile().bmi());
            compareNum(problems, name, "profile.weight_kg",
                    e.at("/profile/weight_kg").asDouble(), r.profile().weightKg());

            // ---------- 营养目标 ----------
            NutritionGoals g = r.nutritionGoals();
            JsonNode eg = e.get("goals");
            compareNum(problems, name, "goals.bmr", eg.get("bmr").asDouble(), g.bmr());
            compareNum(problems, name, "goals.tdee", eg.get("tdee").asDouble(), g.tdee());
            compareNum(problems, name, "goals.target_kcal", eg.get("target_kcal").asDouble(), g.targetKcal());
            compareNum(problems, name, "goals.carbs_g", eg.get("carbs_g").asDouble(), g.carbsG());
            compareNum(problems, name, "goals.protein_g", eg.get("protein_g").asDouble(), g.proteinG());
            compareNum(problems, name, "goals.fat_g", eg.get("fat_g").asDouble(), g.fatG());
            compareNum(problems, name, "goals.fiber_g", eg.get("fiber_g").asDouble(), g.fiberG());
            compareNum(problems, name, "goals.sodium_mg", eg.get("sodium_mg").asDouble(), g.sodiumMg());
            compareNum(problems, name, "goals.sfa_g", eg.get("sfa_g").asDouble(), g.sfaG());
            compareNum(problems, name, "goals.chol_mg", eg.get("chol_mg").asDouble(), g.cholMg());
            for (String meal : List.of("breakfast", "lunch", "dinner")) {
                compareNum(problems, name, "goals.meal_kcal." + meal,
                        eg.at("/meal_kcal/" + meal).asDouble(), g.mealKcal().get(meal));
            }

            // ---------- 白名单剔除数量 ----------
            compareNum(problems, name, "excluded_foods.size",
                    e.get("excluded_count").asDouble(), r.excludedFoods().size());

            // ---------- 核算总量 ----------
            ComplianceReport cr = r.compliance();
            JsonNode et = e.get("totals");
            compareNum(problems, name, "totals.kcal", et.get("kcal").asDouble(), cr.totals().kcal());
            compareNum(problems, name, "totals.carbs", et.get("carbs").asDouble(), cr.totals().carbs());
            compareNum(problems, name, "totals.protein", et.get("protein").asDouble(), cr.totals().protein());
            compareNum(problems, name, "totals.fat", et.get("fat").asDouble(), cr.totals().fat());
            compareNum(problems, name, "totals.fiber", et.get("fiber").asDouble(), cr.totals().fiber());
            compareNum(problems, name, "totals.sodium", et.get("sodium").asDouble(), cr.totals().sodium());
            compareNum(problems, name, "totals.sfa", et.get("sfa").asDouble(), cr.totals().sfa());
            compareNum(problems, name, "totals.chol", et.get("chol").asDouble(), cr.totals().chol());
            compareNum(problems, name, "weighted_gi", e.get("weighted_gi").asDouble(), cr.weightedGi());
            compareNum(problems, name, "daily_gl", e.get("daily_gl").asDouble(), cr.dailyGl());

            // ---------- 逐行判定 ----------
            JsonNode expRows = e.get("rows");
            assertThat(cr.rows()).hasSameSizeAs(expRows);
            for (int i = 0; i < expRows.size(); i++) {
                Row actual = cr.rows().get(i);
                JsonNode exp = expRows.get(i);
                compare(problems, name, "rows[" + i + "].label", exp.get("label").asText(), actual.label());
                compare(problems, name, "rows[" + i + "].status", exp.get("status").asText(), actual.status());
                compareNum(problems, name, "rows[" + i + "].actual",
                        exp.get("actual").asDouble(), actual.actual());
            }

            // ---------- 食谱内容（食物与份量） ----------
            MealPlan plan = r.mealPlan();
            for (String mealKey : List.of("breakfast", "lunch", "dinner")) {
                JsonNode expItems = e.at("/meals/" + mealKey);
                List<MealItem> actItems = plan.getMeals().get(mealKey).getItems();
                if (expItems.size() != actItems.size()) {
                    problems.add(name + " · meals." + mealKey + " 条目数不一致：期望 "
                            + expItems.size() + "，实际 " + actItems.size());
                    continue;
                }
                for (int i = 0; i < expItems.size(); i++) {
                    String expName = expItems.get(i).get("name").asText();
                    double expPortion = expItems.get(i).get("portion_g").asDouble();
                    MealItem act = actItems.get(i);
                    if (!expName.equals(act.getName())) {
                        problems.add(name + " · meals." + mealKey + "[" + i + "] 食物不一致：期望 "
                                + expName + "，实际 " + act.getName());
                    }
                    if (Math.abs(expPortion - act.getPortionG()) > EPS) {
                        problems.add(name + " · meals." + mealKey + "[" + i + "].portion_g(" + expName
                                + ") 不一致：期望 " + expPortion + "，实际 " + act.getPortionG());
                    }
                }
            }
        }

        assertThat(problems)
                .as("前后端算法不一致的字段（%d 处）", problems.size())
                .isEmpty();
    }

    private static void compare(List<String> problems, String caseName, String field, Object exp, Object act) {
        if (!String.valueOf(exp).equals(String.valueOf(act))) {
            problems.add(caseName + " · " + field + "：期望 " + exp + "，实际 " + act);
        }
    }

    private static void compareNum(List<String> problems, String caseName, String field,
                                   double exp, double act) {
        if (Math.abs(exp - act) > EPS) {
            problems.add(caseName + " · " + field + "：期望 " + exp + "，实际 " + act);
        }
    }

    @Test
    @DisplayName("食物库必备字段完好（钠/饱和脂肪/胆固醇不能缺失）")
    void foodFieldsPresent() {
        for (Food f : service.database().all()) {
            assertThat(f.name()).isNotBlank();
            assertThat(f.category()).isNotBlank();
            assertThat(f.kcal()).isGreaterThanOrEqualTo(0);
            assertThat(f.sodium()).isGreaterThanOrEqualTo(0);
            assertThat(f.sfa()).isGreaterThanOrEqualTo(0);
            assertThat(f.chol()).isGreaterThanOrEqualTo(0);
        }
    }
}
