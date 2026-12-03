package com.diadiet.engine;

import com.diadiet.model.ComplianceReport;
import com.diadiet.model.ComplianceReport.Totals;
import com.diadiet.model.Food;
import com.diadiet.model.MealPlan;
import com.diadiet.model.MealPlan.Meal;
import com.diadiet.model.MealPlan.MealItem;
import com.diadiet.model.NutritionGoals;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.diadiet.engine.MathUtil.toFixed0;

/**
 * 份量优化器：把"生成"从轮换升级为约束求解。
 * <p>
 * 初解由 {@link MealPlanner} 给出（结构模板 + 热量反推），这里做坐标下降：
 * 逐个"餐次 × 位置"尝试更换同类食物、调整份量，谁让目标函数更小就留下。
 * <p>
 * <b>关键设计：目标函数直接调用 {@link ComplianceChecker}。</b>
 * 优化器认为"变好"就等于对外展示的达标率变好，不存在两套算法自说自话。
 * 这是这个模块最容易被做错的地方——很多实现会另写一套"评分函数"，
 * 结果优化器一直在优化一个用户看不见的指标。
 */
@Component
public class MealOptimizer {

    // 能量与宏量营养是主线；纤维/GL 次之；重复扣分避免"三餐同款"；
    // meal 项保证"总量对了、三餐配比也别乱"；钠/脂肪/胆固醇只罚超限
    private static final double W_KCAL = 3.0;
    private static final double W_MACRO = 1.6;
    private static final double W_FIBER = 2.0;
    private static final double W_GI = 1.2;
    private static final double W_GL = 0.6;
    private static final double W_REP = 1.0;
    private static final double W_MEAL = 0.8;
    private static final double W_SODIUM = 1.0;
    private static final double W_SFA = 0.8;
    private static final double W_CHOL = 0.15;

    private static final double STEP_G = 5;
    private static final double MIN_G = 30;
    private static final int MAX_PASSES = 6;
    private static final int CANDIDATES = 4;
    private static final double[] DELTAS = {-40, -20, -10, 10, 20, 40};

    private static final String OIL = MealPlanner.COOKING_OIL_NAME;

    public record RefineResult(MealPlan plan, Meta meta) {
    }

    public record Meta(int passes, int evals, double objectiveBefore, double objectiveAfter) {
    }

    /**
     * 目标函数（越小越好）。全部基于相对偏差，量纲无关。
     */
    public double objective(MealPlan plan, NutritionGoals goals, FoodDatabase db, ComplianceChecker checker) {
        ComplianceReport c = checker.check(plan, goals, db);
        Totals t = c.totals();

        double j = 0;
        j += W_KCAL * dev(t.kcal(), goals.targetKcal());
        j += W_MACRO * (dev(t.carbs(), goals.carbsG())
                + dev(t.protein(), goals.proteinG())
                + dev(t.fat(), goals.fatG()));
        j += W_FIBER * Math.max(0, 1 - (goals.fiberG() > 0 ? t.fiber() / goals.fiberG() : 1));
        j += W_GI * Math.max(0, (c.weightedGi() - 55) / 55);
        j += W_GL * Math.max(0, (c.dailyGl() - 80) / 80);

        if (goals.sodiumMg() > 0) {
            j += W_SODIUM * Math.max(0, (t.sodium() - goals.sodiumMg()) / (double) goals.sodiumMg());
        }
        if (goals.sfaG() > 0) {
            j += W_SFA * Math.max(0, (t.sfa() - goals.sfaG()) / goals.sfaG());
        }
        if (goals.cholMg() > 0) {
            j += W_CHOL * Math.max(0, (t.chol() - goals.cholMg()) / (double) goals.cholMg());
        }

        // 三餐能量配比：单盯全日总量会出现"早 +12%、晚 -9%"这种配比漂移
        double mealDev = 0;
        for (Map.Entry<String, Meal> e : plan.getMeals().entrySet()) {
            double mk = 0;
            for (MealItem it : e.getValue().getItems()) {
                Food f = db.get(it.getName());
                if (f != null) {
                    mk += f.kcal() * it.getPortionG() / 100.0;
                }
            }
            Integer tk = goals.mealKcal().get(e.getKey());
            if (tk != null && tk > 0) {
                mealDev += Math.abs(mk - tk) / tk;
            }
        }
        j += W_MEAL * mealDev;

        // 多样性：同一食物在多处出现要扣分；固定组成按设计每餐都有，不计入重复
        List<String> names = new ArrayList<>();
        for (Meal meal : plan.getMeals().values()) {
            for (MealItem it : meal.getItems()) {
                Food f = db.get(it.getName());
                if (OIL.equals(it.getName()) || (f != null && f.seasoning())) {
                    continue;
                }
                names.add(it.getName());
            }
        }
        if (!names.isEmpty()) {
            j += W_REP * (1 - (double) new HashSet<>(names).size() / names.size());
        }
        return j;
    }

    private static double dev(double actual, double target) {
        return target > 0 ? Math.abs(actual - target) / target : 0;
    }

    /**
     * 同类候选：按 GI 升序、纤维降序排序后按 offset 轮转切片。
     * seed 让不同用户在同等优劣的候选里选到不同食物（保证可复现的多样性）。
     */
    public List<Food> candidatesFor(String category, List<Food> allowed, int offset) {
        List<Food> list = new ArrayList<>();
        for (Food f : allowed) {
            if (category.equals(f.category())) {
                list.add(f);
            }
        }
        if (list.isEmpty()) {
            return list;
        }
        list.sort(Comparator
                .comparingInt((Food f) -> f.gi() > 0 ? f.gi() : 99)
                .thenComparing(Comparator.comparingDouble(Food::fiber).reversed()));

        if (list.size() <= CANDIDATES) {
            return list;
        }
        List<Food> out = new ArrayList<>();
        for (int i = 0; i < CANDIDATES; i++) {
            out.add(list.get(Math.floorMod(i + offset, list.size())));
        }
        return out;
    }

    /**
     * 坐标下降主循环。
     */
    public RefineResult refine(MealPlan plan, NutritionGoals goals, FoodDatabase db,
                               ComplianceChecker checker, List<Food> allowed, int seed) {
        MealPlan best = plan.copy();
        double bestJ = objective(best, goals, db, checker);
        double startJ = bestJ;
        int evals = 1;
        int passes = 0;

        // 预归一：初解可能整体偏离能量目标很远。
        // 先按 目标能量/当前能量 把所有可食物份量整体缩放，再进入坐标下降 ——
        // 否则 ±40 g 的局部步长在有限轮次内爬不回来。
        ComplianceReport c0 = checker.check(best, goals, db);
        double scale = c0.totals().kcal() > 0 ? goals.targetKcal() / c0.totals().kcal() : 1;
        if (scale > 1.15 || scale < 0.85) {
            for (Meal meal : best.getMeals().values()) {
                for (MealItem it : meal.getItems()) {
                    Food f = db.get(it.getName());
                    // 固定组成（烹调油、食盐）不参与缩放：它们按指南用量控制，不是"多吃点"
                    if (OIL.equals(it.getName()) || (f != null && f.seasoning()) || f == null) {
                        continue;
                    }
                    double p = Math.round(it.getPortionG() * scale / STEP_G) * STEP_G;
                    it.setPortionG(Math.max(MIN_G, Math.min(MealPlanner.foodCapG(f), p)));
                }
            }
            bestJ = objective(best, goals, db, checker);
            evals++;
        }

        for (int pass = 0; pass < MAX_PASSES; pass++) {
            passes = pass + 1;
            boolean improved = false;

            for (Map.Entry<String, Meal> entry : best.getMeals().entrySet()) {
                String mealKey = entry.getKey();
                List<MealItem> items = entry.getValue().getItems();
                for (int i = 0; i < items.size(); i++) {
                    MealItem cur = items.get(i);
                    Food food = db.get(cur.getName());
                    if (food == null) {
                        continue;
                    }
                    // 固定组成不作为决策变量：它们的量由指南决定，不是优化自由项
                    if (OIL.equals(cur.getName()) || food.seasoning()) {
                        continue;
                    }

                    List<Action> actions = new ArrayList<>();
                    double cap = MealPlanner.foodCapG(food);

                    // ① 换成同类近似等能量的食物
                    for (Food f : candidatesFor(food.category(), allowed, seed + pass + i)) {
                        double eq = Math.round((food.kcal() * cur.getPortionG() / f.kcal()) / STEP_G) * STEP_G;
                        actions.add(new Action(f, Math.min(MealPlanner.foodCapG(f), Math.max(MIN_G, eq))));
                    }
                    // ② 原食物增减份量
                    for (double d : DELTAS) {
                        double p = cur.getPortionG() + d;
                        if (p >= MIN_G && p <= cap) {
                            actions.add(new Action(food, p));
                        }
                    }

                    for (Action act : actions) {
                        MealPlan trial = best.copy();
                        trial.getMeals().get(mealKey).getItems().set(i, new MealItem(
                                act.food().name(), act.portion(),
                                "GI " + act.food().gi() + "，每100g约 " + toFixed0(act.food().kcal())
                                        + " kcal；" + act.food().note()));
                        double j = objective(trial, goals, db, checker);
                        evals++;
                        if (j < bestJ - 1e-9) {
                            best = trial;
                            bestJ = j;
                            improved = true;
                        }
                    }
                }
            }
            if (!improved) {
                break;   // 一整轮都没有改进 → 已收敛
            }
        }

        return new RefineResult(best, new Meta(passes, evals,
                Math.round(startJ * 1000) / 1000.0,
                Math.round(bestJ * 1000) / 1000.0));
    }

    private record Action(Food food, double portion) {
    }
}
