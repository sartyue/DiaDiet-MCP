package com.diadiet.engine;

import com.diadiet.model.ComplianceReport;
import com.diadiet.model.ComplianceReport.EnergyBreakdown;
import com.diadiet.model.ComplianceReport.Row;
import com.diadiet.model.ComplianceReport.Totals;
import com.diadiet.model.Food;
import com.diadiet.model.MealPlan;
import com.diadiet.model.MealPlan.Meal;
import com.diadiet.model.MealPlan.MealItem;
import com.diadiet.model.NutritionGoals;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.diadiet.engine.MathUtil.pyround;
import static com.diadiet.engine.MathUtil.round1;

/**
 * 营养达标率核验（确定性核算，独立于生成过程）。
 * <p>
 * 判据分三类，混在一起会出问题：
 * <ul>
 *   <li><b>区间型</b>（能量、碳水、蛋白、脂肪、纤维）：落在容差带内即达标。
 *       容差只反映"份量按 10 g 量化"的合理误差，<b>不用于掩盖食谱偏差</b>。</li>
 *   <li><b>上限型</b>（钠、饱和脂肪）：越低越好，超了才算偏差。</li>
 *   <li><b>参考型</b>（胆固醇）：只展示不判定。
 *       膳食胆固醇对血脂的影响弱于饱和脂肪，硬套达标线会让"一个鸡蛋"被判超标，反而误导用户。</li>
 * </ul>
 */
@Component
public class ComplianceChecker {

    /**
     * 各营养素判定容差（实测/目标 的允许区间）。
     * <p>
     * 脂肪 ±10% 而不是早期的 [0.55, 1.35]：那个宽区间是为了掩盖"食物库未计烹调用油"，
     * 属于"为了让结果通过而放宽判据"。现在油已显式计入食谱，不需要放水了。
     */
    private static final Map<String, double[]> TOLERANCE = new LinkedHashMap<>();

    static {
        TOLERANCE.put("kcal", new double[]{0.90, 1.10});
        TOLERANCE.put("carbs", new double[]{0.90, 1.20});
        TOLERANCE.put("protein", new double[]{0.85, 1.25});
        TOLERANCE.put("fat", new double[]{0.90, 1.10});
        // 纤维"宜多不宜少"，上限放到 2 倍
        TOLERANCE.put("fiber", new double[]{0.85, 2.00});
    }

    private static final double GL_DAILY_TARGET = 80.0;
    private static final double GL_DAILY_HIGH = 120.0;
    private static final Map<String, String> MEAL_CN = Map.of(
            "breakfast", "早餐", "lunch", "午餐", "dinner", "晚餐");

    public ComplianceReport check(MealPlan plan, NutritionGoals goals, FoodDatabase db) {
        double kcal = 0, carbs = 0, protein = 0, fat = 0, fiber = 0, sodium = 0, sfa = 0, chol = 0;
        double giNum = 0, giDen = 0;
        Map<String, Double> mealGl = new LinkedHashMap<>();

        for (Map.Entry<String, Meal> e : plan.getMeals().entrySet()) {
            double gl = 0;
            for (MealItem item : e.getValue().getItems()) {
                Food f = db.get(item.getName());
                if (f == null) {
                    continue;
                }
                double r = item.getPortionG() / 100.0;
                kcal += f.kcal() * r;
                carbs += f.carbs() * r;
                protein += f.protein() * r;
                fat += f.fat() * r;
                fiber += f.fiber() * r;
                sodium += f.sodium() * r;
                sfa += f.sfa() * r;
                chol += f.chol() * r;
                if (f.carbs() > 0 && f.gi() > 0) {
                    giNum += f.gi() * f.carbs() * r;
                    giDen += f.carbs() * r;
                    // GL = GI × 该份可消化碳水(g) / 100
                    gl += f.gi() * f.carbs() * r / 100.0;
                }
            }
            mealGl.put(e.getKey(), round1(gl));
        }

        double weightedGi = giDen > 0 ? round1(giNum / giDen) : 0.0;
        double dailyGl = round1(mealGl.values().stream().mapToDouble(Double::doubleValue).sum());

        List<Row> rows = new ArrayList<>();
        rows.add(bandRow("kcal", "总热量", goals.targetKcal(), kcal, "kcal"));
        rows.add(bandRow("carbs", "碳水化合物", goals.carbsG(), carbs, "g"));
        rows.add(bandRow("protein", "蛋白质", goals.proteinG(), protein, "g"));
        rows.add(bandRow("fat", "脂肪", goals.fatG(), fat, "g"));
        rows.add(bandRow("fiber", "膳食纤维", goals.fiberG(), fiber, "g"));
        rows.add(maxRow("钠", goals.sodiumMg(), sodium, "mg"));
        rows.add(maxRow("饱和脂肪", goals.sfaG(), sfa, "g"));
        rows.add(infoRow("胆固醇", goals.cholMg(), chol, "mg"));

        // 加权 GI 独立判定，目标为"低 GI 食谱 ≤55"。
        // giDen=0 表示没有任何含碳水的食物（如空食谱），此时不能报"达标"，
        // 否则"什么都没吃"会被显示成低 GI 合格 —— 这里判为无法评估。
        String giVerdict;
        boolean giOk;
        if (giDen <= 0) {
            giVerdict = "无含碳水食物，无法计算加权GI";
            giOk = false;
        } else if (weightedGi <= 55) {
            giVerdict = "低GI食谱（≤55）";
            giOk = true;
        } else if (weightedGi <= 70) {
            giVerdict = "中GI食谱（56~70），建议减少中GI主食份量";
            giOk = false;
        } else {
            giVerdict = "高GI食谱（>70），建议替换主食";
            giOk = false;
        }
        rows.add(new Row("加权GI", 55, weightedGi, "", null, giOk ? "达标" : "偏差", null));

        // 血糖负荷 GL：与能量强相关，不给固定"达标线"（那又会变成凑阈值），
        // 只按公认分级给出负荷等级，高负荷时给一条可执行建议。
        String glGrade;
        boolean glHigh;
        if (dailyGl < GL_DAILY_TARGET) {
            glGrade = "低负荷";
            glHigh = false;
        } else if (dailyGl <= GL_DAILY_HIGH) {
            glGrade = "中负荷";
            glHigh = false;
        } else {
            glGrade = "高负荷";
            glHigh = true;
        }
        String glVerdict = "全天 GL " + dailyGl + "（" + glGrade + "；<80 低 / 80~120 中 / >120 高）";
        rows.add(new Row("全天血糖负荷 GL", GL_DAILY_TARGET, dailyGl, "", null, glGrade, glHigh));

        List<String> flags = buildFlags(goals, kcal, protein, fat, fiber, sodium, sfa, dailyGl, glHigh, mealGl);

        return new ComplianceReport(
                List.copyOf(rows), weightedGi, giVerdict,
                Collections.unmodifiableMap(new LinkedHashMap<>(mealGl)), dailyGl, glVerdict,
                List.copyOf(flags),
                new Totals(round1(kcal), round1(carbs), round1(protein), round1(fat), round1(fiber),
                        Math.round(sodium), round1(sfa), Math.round(chol)),
                new EnergyBreakdown(pyround(carbs * 4), pyround(protein * 4), pyround(fat * 9))
        );
    }

    private Row bandRow(String key, String label, double target, double actual, String unit) {
        double ratio = target > 0 ? actual / target : 0;
        double[] band = TOLERANCE.get(key);
        boolean ok = ratio >= band[0] && ratio <= band[1];
        return new Row(label, pyround(target), pyround(actual), unit, round1(ratio * 100),
                ok ? "达标" : "偏差", null);
    }

    private Row maxRow(String label, double target, double actual, String unit) {
        double ratio = target > 0 ? actual / target : 0;
        return new Row(label, pyround(target), pyround(actual), unit, round1(ratio * 100),
                actual <= target ? "达标" : "偏差", null);
    }

    private Row infoRow(String label, double target, double actual, String unit) {
        double ratio = target > 0 ? actual / target : 0;
        return new Row(label, pyround(target), pyround(actual), unit, round1(ratio * 100), "参考", null);
    }

    private List<String> buildFlags(NutritionGoals goals, double kcal, double protein, double fat,
                                    double fiber, double sodium, double sfa,
                                    double dailyGl, boolean glHigh, Map<String, Double> mealGl) {
        List<String> flags = new ArrayList<>();

        double kcalRatio = goals.targetKcal() > 0 ? kcal / goals.targetKcal() : 1;
        if (kcalRatio > 1.10) {
            flags.add("食谱总热量超出目标 10% 以上，建议适当减少主食份量");
        } else if (kcalRatio < 0.90) {
            flags.add("食谱总热量低于目标 10% 以上，可通过加餐（如黄瓜/番茄）补足");
        }

        double fatRatio = goals.fatG() > 0 ? fat / goals.fatG() : 1;
        if (fatRatio > 1.15) {
            flags.add("脂肪高于目标 15% 以上：烹调用油按每餐用量已含在食谱内，"
                    + "若另加油炸食品或坚果需相应减少");
        } else if (fatRatio < 0.90) {
            flags.add("脂肪低于目标 10%：可增加一小把坚果（10~15 g）或每周 2 次深海鱼");
        }

        double proteinRatio = goals.proteinG() > 0 ? protein / goals.proteinG() : 1;
        if (proteinRatio > 1.25) {
            flags.add("蛋白质高于目标：优质蛋白略充裕对一般人群无碍，合并肾功能异常者应咨询医生后调整");
        }

        double fiberRatio = goals.fiberG() > 0 ? fiber / goals.fiberG() : 1;
        if (fiberRatio < 0.85) {
            flags.add("膳食纤维低于目标 15%：建议每日增加 100 g 绿叶菜或 30 g 燕麦，也可加餐一份豆制品；"
                    + "纤维有助于延缓餐后血糖上升");
        } else if (fiberRatio > 1.8) {
            flags.add("膳食纤维接近目标的两倍：注意同步增加饮水，胃肠敏感者分次摄入");
        }

        // 单餐 GL 只展示不报警：实测中式主餐单餐 GL 常在 30~50，逐餐报警会变成噪音
        if (glHigh) {
            String worst = mealGl.entrySet().stream()
                    .max(Map.Entry.comparingByValue())
                    .map(Map.Entry::getKey).orElse("");
            flags.add("全天血糖负荷偏高（GL " + dailyGl + " > 120）：建议整体下调主食份量约 15%，"
                    + "并把 " + MEAL_CN.getOrDefault(worst, worst) + "（GL " + mealGl.get(worst)
                    + "）的部分主食改到加餐或换成蔬菜");
        }

        if (sodium > goals.sodiumMg()) {
            long overMg = Math.round(sodium - goals.sodiumMg());
            flags.add("钠超出目标 " + overMg + " mg（≈" + String.format("%.1f", overMg / 393.0) + " g 食盐）："
                    + "先把烹调盐下调 1/4，再减少酱油/腌制品等调味；外食一餐就可能含 3~4 g 盐");
        }
        if (sfa > goals.sfaG()) {
            flags.add("饱和脂肪超出目标 " + Math.round(sfa - goals.sfaG()) + " g："
                    + "优先把肥肉/加工肉换成鱼、鸡胸或豆制品，烹调油用量保持不变");
        }
        return flags;
    }
}
