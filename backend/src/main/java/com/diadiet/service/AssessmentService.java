package com.diadiet.service;

import com.diadiet.engine.ComplianceChecker;
import com.diadiet.engine.DiabetesRiskEvaluator;
import com.diadiet.engine.FoodDatabase;
import com.diadiet.engine.HardRuleFilter;
import com.diadiet.engine.MealOptimizer;
import com.diadiet.engine.MealPlanner;
import com.diadiet.engine.NutritionGoalsCalculator;
import com.diadiet.model.ComplianceReport;
import com.diadiet.model.Food;
import com.diadiet.model.FilterResult;
import com.diadiet.model.LabMetrics;
import com.diadiet.model.MealPlan;
import com.diadiet.model.NutritionGoals;
import com.diadiet.model.PatientInput;
import com.diadiet.model.RiskReport;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

import static com.diadiet.engine.MathUtil.pynum;
import static com.diadiet.engine.MathUtil.round1;

/**
 * 业务编排：输入规整 → 风险评估 → 营养目标 → 白名单 → 初解 → 优化 → 用盐重算 → 核验。
 * <p>
 * 顺序不能随便调：
 * <ul>
 *   <li>白名单必须在配餐之前（违反约束的食物根本不进候选集）；</li>
 *   <li>用盐量必须在优化之后（食物定稿了才知道自带多少钠）；</li>
 *   <li>对外核验必须在最后（用最终食谱算一次，不和中间过程混口径）。</li>
 * </ul>
 */
@Service
public class AssessmentService {

    /** 无身高体重时用的默认身高（cm），保证营养目标可计算。 */
    private static final double DEFAULT_HEIGHT_MALE = 170.0;
    private static final double DEFAULT_HEIGHT_FEMALE = 158.0;

    private final FoodDatabase db;
    private final DiabetesRiskEvaluator evaluator;
    private final NutritionGoalsCalculator goalsCalculator;
    private final HardRuleFilter hardRuleFilter;
    private final MealPlanner planner;
    private final MealOptimizer optimizer;
    private final ComplianceChecker checker;

    public AssessmentService(FoodDatabase db,
                             DiabetesRiskEvaluator evaluator,
                             NutritionGoalsCalculator goalsCalculator,
                             HardRuleFilter hardRuleFilter,
                             MealPlanner planner,
                             MealOptimizer optimizer,
                             ComplianceChecker checker) {
        this.db = db;
        this.evaluator = evaluator;
        this.goalsCalculator = goalsCalculator;
        this.hardRuleFilter = hardRuleFilter;
        this.planner = planner;
        this.optimizer = optimizer;
        this.checker = checker;
    }

    /** 评估结果（对外 JSON 结构，字段名经 Jackson 转成 snake_case 与前端对齐）。 */
    public record AssessmentResult(
            ProfileResult profile,
            RiskReport report,
            NutritionGoals nutritionGoals,
            List<FilterResult.ExcludedFood> excludedFoods,
            MealPlan mealPlan,
            ComplianceReport compliance,
            EngineInfo engine
    ) {
    }

    public record ProfileResult(
            Integer age,
            String sex,
            double heightCm,
            double weightKg,
            Double bmi,
            String activity,
            List<String> derivedNotes
    ) {
    }

    public record EngineInfo(
            String riskEngine,
            String mealPlanner,
            String generationChannel,
            int seed,
            MealOptimizer.Meta optimizer,
            double elapsedMs,
            boolean llmMode
    ) {
    }

    /** 主流程。 */
    public AssessmentResult run(PatientInput in) {
        long start = System.nanoTime();

        // ① 入参规整（含 BMI 派生）
        ProfileResult profile = buildProfile(in);

        // ② 风险评估（BMI 用档案现算值，不用入参里的旧值）
        LabMetrics metrics = new LabMetrics(in, profile.bmi());
        RiskReport report = evaluator.evaluate(metrics);

        // ③ 营养目标（合并症改变钠/饱和脂肪/蛋白目标）
        NutritionGoals goals = goalsCalculator.calc(
                new NutritionGoalsCalculator.Profile(profile.age(), profile.sex(),
                        profile.heightCm(), profile.weightKg(), profile.bmi(), profile.activity()),
                in);

        // ④ 硬规则过滤（第一道防幻觉闸：白名单）
        FilterResult filtered = filterFor(in, report);
        List<Food> allowed = new ArrayList<>();
        for (FilterResult.AllowedFood a : filtered.allowed()) {
            allowed.add(a.food());
        }

        // ⑤ 生成初解（seed 由年龄派生：同用户可复现，异用户有差异）
        int seed = profile.age() % 9;
        MealPlan basePlan = planner.generate(goals, allowed, seed, List.of());

        // ⑥ 份量优化（坐标下降，目标函数直接用核验口径）
        MealPlan plan = optimizer.refine(basePlan, goals, db, checker, allowed, seed).plan();

        // ⑦ 用盐量重算（食物已定稿）+ ⑧ 对外核验
        planner.refreshSalt(plan, goals, allowed);
        ComplianceReport compliance = checker.check(plan, goals, db);

        double elapsedMs = Math.round((System.nanoTime() - start) / 100_000.0) / 10.0;

        return new AssessmentResult(profile, report, goals, filtered.excluded(), plan, compliance,
                new EngineInfo(
                        "rule-based (CDS-2024 guideline)",
                        "rule init + coordinate-descent optimizer (seed=" + seed + ")",
                        "solver",
                        seed,
                        null,
                        elapsedMs,
                        false));
    }

    /**
     * 白名单过滤的唯一入口：一日食谱与后续可能的周计划都走这里。
     * 否则会出现"一日食谱能吃的食物，另一处被剔除"的自相矛盾。
     */
    public FilterResult filterFor(PatientInput in, RiskReport report) {
        String level = report.dietRiskLevel() != null ? report.dietRiskLevel() : report.riskLevel();
        return hardRuleFilter.filter(db.all(), level, in.withPurineLimit(), in.withHtn());
    }

    /**
     * 入参规整：身高 / 体重 / BMI 三者互补。
     * <p>
     * 只填 BMI 时按默认身高反推体重，只填空缺字段——目的是"能算就尽量算"，
     * 同时把"我替你补了什么"写进 derived_notes，不让用户以为这些是实测值。
     */
    public ProfileResult buildProfile(PatientInput in) {
        List<String> notes = new ArrayList<>();

        String sex = in.sex() == null ? "male" : in.sex();
        if (!"male".equals(sex) && !"female".equals(sex)) {
            throw new IllegalArgumentException("性别(sex)只能是 male 或 female");
        }
        if (in.age() == null) {
            throw new IllegalArgumentException("年龄(age)为必填项");
        }
        int age = in.age();
        if (age < 1 || age > 120) {
            throw new IllegalArgumentException("年龄 " + age + " 超出合理范围 [1, 120]");
        }

        Double height = in.heightCm();
        Double weight = in.weightKg();
        Double bmi = in.bmi();

        if (height != null && weight != null) {
            if (bmi == null) {
                bmi = round1(weight / Math.pow(height / 100.0, 2));
            }
        } else if (bmi != null) {
            height = height != null ? height : ("male".equals(sex) ? DEFAULT_HEIGHT_MALE : DEFAULT_HEIGHT_FEMALE);
            weight = round1(bmi * Math.pow(height / 100.0, 2));
            notes.add("未填写身高体重，按默认身高 " + Math.round(height) + " cm 与 BMI " + pynum(bmi)
                    + " 反推体重 " + pynum(weight) + " kg");
        } else {
            height = "male".equals(sex) ? DEFAULT_HEIGHT_MALE : DEFAULT_HEIGHT_FEMALE;
            weight = "male".equals(sex) ? 65.0 : 55.0;
            notes.add("未填写身高/体重/BMI，营养目标按默认体格参数估算");
        }

        if (!(height >= 100.0 && height <= 230.0)) {
            throw new IllegalArgumentException("身高 " + pynum(height) + " cm 超出合理范围 [100, 230]");
        }
        if (!(weight >= 25.0 && weight <= 250.0)) {
            throw new IllegalArgumentException("体重 " + pynum(weight) + " kg 超出合理范围 [25, 250]");
        }

        String activity = in.activity() == null ? "light" : in.activity();
        if (!NutritionGoalsCalculator.ACTIVITY_FACTORS.containsKey(activity)) {
            activity = "light";
        }

        return new ProfileResult(age, sex, height, weight, bmi, activity, List.copyOf(notes));
    }

    public FoodDatabase database() {
        return db;
    }
}
