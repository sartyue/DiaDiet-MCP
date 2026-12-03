package com.diadiet.model;

import java.util.Map;

/**
 * 每日营养目标。
 * <p>
 * 数值口径说明：
 * <ul>
 *   <li>脂肪固定 30% 供能，蛋白按合并症确定，<b>碳水用"剩余能量"补齐</b> ——
 *       这样三项换算回能量必定等于目标，不会因为各自取整而对不上</li>
 *   <li>钠、饱和脂肪是<b>上限型</b>目标（越低越好）；胆固醇只作参考值</li>
 * </ul>
 *
 * @param bmr            基础代谢率（kcal）
 * @param tdee           总能量消耗（kcal）
 * @param targetKcal     目标能量（kcal，已含减重缺口与安全下限）
 * @param carbsG         碳水目标（g）
 * @param proteinG       蛋白目标（g）
 * @param fatG           脂肪目标（g）
 * @param proteinNote    蛋白目标的特殊说明（如 CKD 限蛋白），无则为空串
 * @param carbPct        碳水供能比（%）
 * @param proteinPct     蛋白供能比（%）
 * @param fatPct         脂肪供能比（%）
 * @param sodiumMg       钠上限（mg）
 * @param sfaG           饱和脂肪上限（g）
 * @param cholMg         胆固醇参考上限（mg）
 * @param fiberG         膳食纤维目标（g）
 * @param weightLossGoal 是否含减重缺口
 * @param mealKcal       三餐能量分配
 */
public record NutritionGoals(
        int bmr,
        int tdee,
        int targetKcal,
        int carbsG,
        int proteinG,
        int fatG,
        String proteinNote,
        int carbPct,
        int proteinPct,
        int fatPct,
        int sodiumMg,
        int sfaG,
        int cholMg,
        int fiberG,
        boolean weightLossGoal,
        Map<String, Integer> mealKcal
) {
}
