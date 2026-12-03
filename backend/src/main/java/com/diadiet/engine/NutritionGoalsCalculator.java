package com.diadiet.engine;

import com.diadiet.model.NutritionGoals;
import com.diadiet.model.PatientInput;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

import static com.diadiet.engine.MathUtil.pyround;

/**
 * 每日营养目标计算（Mifflin-St Jeor 公式）。
 * <p>
 * 与"按体重乘系数"的粗糙做法相比，这里做了三件必要的事：
 * <ol>
 *   <li>用 BMR × 活动系数得到 TDEE，超重者再减 500 kcal 缺口；</li>
 *   <li>设<b>安全下限</b>（男 1500 / 女 1200 kcal），防止极端节食；</li>
 *   <li>合并症直接改变目标值：高血压限钠、高血脂限饱和脂肪、CKD 限蛋白。</li>
 * </ol>
 */
@Component
public class NutritionGoalsCalculator {

    public static final Map<String, Double> ACTIVITY_FACTORS = new LinkedHashMap<>();

    static {
        ACTIVITY_FACTORS.put("sedentary", 1.2);
        ACTIVITY_FACTORS.put("light", 1.375);
        ACTIVITY_FACTORS.put("moderate", 1.55);
        ACTIVITY_FACTORS.put("active", 1.725);
    }

    public static final Map<String, Double> MEAL_SPLIT = new LinkedHashMap<>();

    static {
        MEAL_SPLIT.put("breakfast", 0.30);
        MEAL_SPLIT.put("lunch", 0.40);
        MEAL_SPLIT.put("dinner", 0.30);
    }

    /**
     * @param profile 已规整的档案（含 age/sex/height/weight/bmi/activity）
     * @param in      原始入参，用于读取合并症开关
     */
    public NutritionGoals calc(Profile profile, PatientInput in) {
        String sex = profile.sex() == null ? "male" : profile.sex();
        int age = profile.age();
        double height = profile.heightCm();
        double weight = profile.weightKg();
        String activity = profile.activity() == null ? "light" : profile.activity();

        // BMR：男 = 10W + 6.25H - 5A + 5；女 = 10W + 6.25H - 5A - 161
        double bmr = "male".equals(sex)
                ? 10 * weight + 6.25 * height - 5 * age + 5
                : 10 * weight + 6.25 * height - 5 * age - 161;
        double tdee = bmr * ACTIVITY_FACTORS.getOrDefault(activity, 1.375);

        // 减重调整：BMI ≥24 超重者每日缺口 500 kcal
        double bmi = profile.bmi() != null ? profile.bmi() : weight / Math.pow(height / 100.0, 2);
        boolean weightLossGoal = bmi >= 24.0;
        double targetKcalRaw = tdee - (weightLossGoal ? 500 : 0);
        int floor = "male".equals(sex) ? 1500 : 1200;
        int targetKcal = Math.max(pyround(targetKcalRaw), floor);

        Map<String, Integer> mealKcal = new LinkedHashMap<>();
        for (Map.Entry<String, Double> e : MEAL_SPLIT.entrySet()) {
            mealKcal.put(e.getKey(), pyround(targetKcal * e.getValue()));
        }

        int fatG = pyround(targetKcal * 0.30 / 9);
        int proteinG;
        String proteinNote = "";
        if (in.withCkd()) {
            proteinG = pyround(0.8 * weight);              // KDOQI：非透析 CKD 0.8 g/kg/d
            proteinNote = "慢性肾病限蛋白 0.8 g/kg";
        } else {
            proteinG = pyround(targetKcal * 0.18 / 4);     // 18% 供能
        }
        int carbsG = pyround(Math.max(0, (targetKcal - proteinG * 4.0 - fatG * 9.0) / 4));

        double sfaPct = in.withHyperlipid() ? 0.07 : 0.10;

        return new NutritionGoals(
                pyround(bmr),
                pyround(tdee),
                targetKcal,
                carbsG,
                proteinG,
                fatG,
                proteinNote,
                pyround(carbsG * 4.0 / targetKcal * 100),
                pyround(proteinG * 4.0 / targetKcal * 100),
                pyround(fatG * 9.0 / targetKcal * 100),
                in.withHtn() ? 1500 : 2000,
                pyround(targetKcal * sfaPct / 9),
                in.withHyperlipid() ? 200 : 300,
                // 膳食纤维按 ADA「14 g / 1000 kcal」折算，低能量方案取 20 g 下限
                pyround(Math.max(20.0, 14.0 * targetKcal / 1000.0)),
                weightLossGoal,
                Map.copyOf(mealKcal)
        );
    }

    /**
     * 规整后的档案。
     * <p>
     * 注意 {@code bmi} 一定存在：身高体重/ BMI 三者互补的规则在 {@code AssessmentService} 里，
     * 到这里已经补全，所以计算目标时不需要再判空。
     */
    public record Profile(Integer age, String sex, double heightCm, double weightKg,
                          Double bmi, String activity) {
    }
}
