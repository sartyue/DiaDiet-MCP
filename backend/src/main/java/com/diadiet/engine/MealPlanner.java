package com.diadiet.engine;

import com.diadiet.model.Food;
import com.diadiet.model.MealPlan;
import com.diadiet.model.MealPlan.Meal;
import com.diadiet.model.MealPlan.MealItem;
import com.diadiet.model.NutritionGoals;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.diadiet.engine.MathUtil.pyround;
import static com.diadiet.engine.MathUtil.round1;
import static com.diadiet.engine.MathUtil.toFixed0;

/**
 * 确定性规则选餐（三餐结构模板 + 热量反推份量）。
 * <p>
 * 它只负责给出<b>一个合理的初解</b>，不是最终答案：真正的份量微调交给 {@link MealOptimizer}。
 * 这样拆分的好处是初解可解释（"早餐 55% 能量给主食"），优化器可替换（换求解器不影响结构）。
 * <p>
 * 两个必须显式建模的"固定组成"：
 * <ul>
 *   <li><b>烹调用油</b>：先按能量折算全天用量，再<b>从热量预算里扣掉油的能量</b>，
 *       最后才按剩余能量配食物份量。否则油会变成"账外加成"，脂肪核算天然偏低。</li>
 *   <li><b>食盐</b>：钠主要来自烹调盐。不把它计入，"钠达标"就是假达标。
 *       用盐量是<b>后置计算</b>的：先定食物 → 量出食物自带钠 → 反推还能用多少盐。</li>
 * </ul>
 */
@Component
public class MealPlanner {

    private static final Map<String, Integer> CATEGORY_CAPS = new LinkedHashMap<>();

    static {
        CATEGORY_CAPS.put("staple", 400);
        // 蔬菜取 250 而不是 400：优化器为凑纤维会把蔬菜顶到类别上限，
        // 400×3 = 1.2 kg/天远超《中国居民膳食指南》300~500 g/天
        CATEGORY_CAPS.put("vegetable", 250);
        CATEGORY_CAPS.put("fruit", 250);
        CATEGORY_CAPS.put("dairy", 300);
        CATEGORY_CAPS.put("protein", 250);
        CATEGORY_CAPS.put("nut", 20);
        CATEGORY_CAPS.put("oil", 30);
    }

    private static final int DEFAULT_CAP = 300;

    public static final String COOKING_OIL_NAME = "植物油";
    public static final String SALT_NAME = "食盐";
    private static final double OIL_KCAL_PER_G = 9.0;

    private record Segment(String category, double share) {
    }

    private static final Map<String, List<Segment>> STRUCTURE = new LinkedHashMap<>();

    static {
        // 早=主食+奶+水果；午/晚=主食+蛋白+蔬菜
        STRUCTURE.put("breakfast", List.of(
                new Segment("staple", 0.55), new Segment("dairy", 0.30), new Segment("fruit", 0.15)));
        STRUCTURE.put("lunch", List.of(
                new Segment("staple", 0.56), new Segment("protein", 0.24), new Segment("vegetable", 0.20)));
        STRUCTURE.put("dinner", List.of(
                new Segment("staple", 0.52), new Segment("protein", 0.24), new Segment("vegetable", 0.24)));
    }

    /** 单品份量上限：类别上限 ∩ 食物自身的合理单次量（如鸡蛋一次 1~2 个）。 */
    public static double foodCapG(Food food) {
        double catCap = CATEGORY_CAPS.getOrDefault(food.category(), DEFAULT_CAP);
        double own = food.maxG() == null ? Double.POSITIVE_INFINITY : food.maxG();
        return Math.min(catCap, own);
    }

    /** 全天烹调用油克数：每 1000 kcal 约 15 g，夹在 [20, 30] 之间。 */
    public int oilTotalG(int targetKcal) {
        return Math.min(30, Math.max(20, (int) Math.round(targetKcal / 1000.0 * 15)));
    }

    /** 每餐烹调用油克数（三餐均分，取整克）。 */
    public int oilPerMeal(NutritionGoals goals) {
        return Math.max(5, (int) Math.round(oilTotalG(goals.targetKcal()) / (double) STRUCTURE.size()));
    }

    /** 每餐食盐克数的兜底估算（给 LLM 通路拼 prompt 用）。 */
    public double saltPerMealG(NutritionGoals goals) {
        return saltPerMealFor(goals, 500);
    }

    /**
     * 按「食物自带钠」反推每餐用盐量。
     * <p>
     * 钠目标先留 15% 余量给外食与调味料，剩下减去食物本身的钠，才是可用的盐。
     * 1 g 食盐 = 393 mg 钠。向下取整到 0.1 g —— 向上取整会出现
     * 「1507 / 1500 差 7 mg 判超标」这种刀刃式结果，看着像 bug。
     */
    public double saltPerMealFor(NutritionGoals goals, double foodSodiumMg) {
        int n = STRUCTURE.size();
        double budget = goals.sodiumMg() * 0.85 - foodSodiumMg;
        double per = budget / 393.0 / n;
        return Math.max(0.3, Math.min(1.5, Math.floor(per * 10) / 10.0));
    }

    /**
     * 统计食谱里各食物自带的钠（mg），用于反推可用盐量。
     * <p>
     * 必须排除固定组成：食盐正是"要反推的那一项"，把它算进"食物自带钠"会自我循环 ——
     * 第一轮算出的盐量推高下一轮基数，盐越算越少（实测 0.8 g → 0.3 g 触底）。
     */
    public double sodiumOf(MealPlan plan, List<Food> allowedFoods) {
        Map<String, Food> byName = new LinkedHashMap<>();
        for (Food f : allowedFoods) {
            byName.put(f.name(), f);
        }
        double sum = 0;
        for (Meal meal : plan.getMeals().values()) {
            for (MealItem it : meal.getItems()) {
                Food f = byName.get(it.getName());
                if (f == null || f.seasoning()) {
                    continue;
                }
                sum += f.sodium() * it.getPortionG() / 100.0;
            }
        }
        return sum;
    }

    /**
     * 优化器改过份量后，食物自带钠会变，可用盐量必须跟着重算。
     * <p>
     * 盐是"固定组成"，优化器不会动它，所以只能在食物定稿之后补这一步 ——
     * 否则会出现"份量缩了，盐量还按旧食谱给"的系统偏差。
     */
    public double refreshSalt(MealPlan plan, NutritionGoals goals, List<Food> allowedFoods) {
        double foodNa = sodiumOf(plan, allowedFoods);
        double saltG = saltPerMealFor(goals, foodNa);
        int mealCount = plan.getMeals().size();
        for (Meal meal : plan.getMeals().values()) {
            for (MealItem it : meal.getItems()) {
                if (!SALT_NAME.equals(it.getName())) {
                    continue;
                }
                it.setPortionG(saltG);
                it.setReason("烹调与调味用盐，全天约 " + round1(saltG * mealCount)
                        + " g（钠目标 " + goals.sodiumMg() + " mg，已扣除食物自身的钠）；已计入钠核算");
            }
        }
        return saltG;
    }

    /**
     * 生成初解。
     *
     * @param exclude 本周已用过的食物名（周计划用）。注意是"优先跳过"而不是"禁止"：
     *                某一类候选全被用过时必须回退，否则第七天会没有主食可选。
     */
    public MealPlan generate(NutritionGoals goals, List<Food> allowedFoods, int seed, List<String> exclude) {
        List<String> skip = exclude == null ? List.of() : exclude;
        MealPlan plan = new MealPlan();

        int oilG = oilPerMeal(goals);
        double oilKcal = oilG * OIL_KCAL_PER_G;
        int mealIdx = 0;

        for (Map.Entry<String, List<Segment>> entry : STRUCTURE.entrySet()) {
            String mealKey = entry.getKey();
            int mealKcal = goals.mealKcal().get(mealKey);
            // 预留烹调用油后，可供食物分配的能量
            double foodKcal = Math.max(mealKcal - oilKcal, mealKcal * 0.5);

            Meal meal = new Meal();
            for (Segment seg : entry.getValue()) {
                Food f = pick(allowedFoods, seg.category(), mealIdx + seed, skip);
                if (f == null) {
                    continue;
                }
                double portion = pyround(foodKcal * seg.share() / f.kcal() * 100 / 10) * 10.0;
                portion = Math.max(30, Math.min(portion, foodCapG(f)));
                meal.getItems().add(new MealItem(f.name(), portion,
                        "GI " + f.gi() + "，每100g约 " + toFixed0(f.kcal()) + " kcal；" + f.note()));
            }

            // 烹调用油作为固定组成进入食谱，参与能量/脂肪/达标率核算
            meal.getItems().add(new MealItem(COOKING_OIL_NAME, oilG,
                    "烹调用油（建议蒸煮炖），全天约 " + (oilG * STRUCTURE.size())
                            + " g，控制在每日 20~30 g 内；已计入热量与脂肪核算"));
            meal.setNotes("本餐目标约 " + mealKcal + " kcal（含烹调用油 " + toFixed0(oilKcal) + " kcal）");
            plan.getMeals().put(mealKey, meal);
            mealIdx++;
        }

        // 用盐量后置计算：先把食物定下来，量出它们自带的钠，再决定还能用多少盐
        double foodNa = sodiumOf(plan, allowedFoods);
        double saltG = saltPerMealFor(goals, foodNa);
        for (Meal meal : plan.getMeals().values()) {
            meal.getItems().add(new MealItem(SALT_NAME, saltG,
                    "烹调与调味用盐，全天约 " + round1(saltG * STRUCTURE.size())
                            + " g（钠目标 " + goals.sodiumMg() + " mg，已扣除食物自身的钠）；已计入钠核算"));
        }

        plan.setGeneralAdvice(List.of(
                "主食粗细搭配，优先选择低GI（GI≤55）的全谷物",
                "先吃蔬菜再吃主食，有助于平缓餐后血糖上升",
                "定时定量进餐，避免饥一顿饱一顿",
                "烹调以蒸煮炖为主，避免油炸和高糖调味"
        ));
        plan.setDisclaimer("本食谱由算法生成，仅供教育参考，不构成医疗建议；具体饮食方案请咨询医生或注册营养师。");
        return plan;
    }

    /**
     * 在某一类候选里按 seed 轮换取一个。
     * <p>
     * 排序先按 GI 升序、再按纤维降序：同等 GI 下优先高纤维，
     * 这样"轮换"不会退化成"随便换一个"，而是在同等优劣的候选之间换。
     */
    private Food pick(List<Food> allowed, String category, int offset, List<String> skip) {
        List<Food> cands = new ArrayList<>();
        for (Food f : allowed) {
            if (category.equals(f.category())) {
                cands.add(f);
            }
        }
        if (cands.isEmpty()) {
            return null;
        }

        // 主食：仅在 GI≤60 的候选中轮换，把整餐加权 GI 控制在低 GI 区间
        if ("staple".equals(category)) {
            List<Food> lowGi = new ArrayList<>();
            for (Food f : cands) {
                if (f.gi() <= 60) {
                    lowGi.add(f);
                }
            }
            if (!lowGi.isEmpty()) {
                cands = lowGi;
            }
        }

        // 蛋白类：默认排除高嘌呤（>150 mg/100g，如猪肝/带鱼）候选
        if ("protein".equals(category)) {
            List<Food> lowPurine = new ArrayList<>();
            for (Food f : cands) {
                if (f.purineMg() <= 150) {
                    lowPurine.add(f);
                }
            }
            if (!lowPurine.isEmpty()) {
                cands = lowPurine;
            }
        }

        // 周内去重：只在候选还剩下可选的时候才生效
        if (!skip.isEmpty()) {
            List<Food> fresh = new ArrayList<>();
            for (Food f : cands) {
                if (!skip.contains(f.name())) {
                    fresh.add(f);
                }
            }
            if (!fresh.isEmpty()) {
                cands = fresh;
            }
        }

        cands.sort(Comparator
                .comparingInt((Food f) -> f.gi() > 0 ? f.gi() : 99)
                .thenComparing(Comparator.comparingDouble(Food::fiber).reversed()));

        return cands.get(Math.floorMod(offset, cands.size()));
    }

    public Map<String, List<Segment>> structure() {
        return STRUCTURE;
    }
}
