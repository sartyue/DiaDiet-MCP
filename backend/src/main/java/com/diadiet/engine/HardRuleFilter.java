package com.diadiet.engine;

import com.diadiet.model.Food;
import com.diadiet.model.FilterResult;
import com.diadiet.model.FilterResult.AllowedFood;
import com.diadiet.model.FilterResult.ExcludedFood;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 硬规则过滤：确定性决策层，配餐算法无权更改。
 * <p>
 * 这一层是"防幻觉"的第一道闸：不符合当前风险等级的食物<b>根本不会进入候选集</b>，
 * 后面无论怎么优化、换谁来生成，都不可能选到它。
 * <p>
 * 三个刻意设计：
 * <ol>
 *   <li><b>固定组成豁免</b>：烹调油、食盐按用量控制，不参与整项剔除。
 *       否则"限脂"会把烹调油本身剔掉（大豆油饱和脂肪 14 g/100g），整个配餐直接空转。</li>
 *   <li><b>加工食品单列</b>：{@code avoid} 标记的食物不进配餐，但要出现在"为什么不能吃"里。</li>
 *   <li><b>软硬分离</b>：中 GI、坚果热量高这类只给提示不剔除，避免把用户能吃的食物也砍掉。</li>
 * </ol>
 */
@Component
public class HardRuleFilter {

    /** 各风险等级的 GI 硬性上限（极大值 = 不设上限）。 */
    private static final Map<String, Integer> LEVEL_GI_LIMITS = Map.of(
            "高风险", 70,
            "中风险", 75,
            "低风险", Integer.MAX_VALUE
    );

    private static final double PURINE_CAP = 150.0;
    /** GB 28050「高钠」声称阈值：≥600 mg/100g 即属高钠。 */
    private static final double SODIUM_CAP = 600.0;
    /** GB 28050「高饱和脂肪」声称阈值：≥5 g/100g。 */
    private static final double SFA_CAP = 5.0;

    public FilterResult filter(List<Food> foods, String level, boolean limitPurine, boolean limitSodium) {
        int giLimit = LEVEL_GI_LIMITS.getOrDefault(level, Integer.MAX_VALUE);
        List<AllowedFood> allowed = new ArrayList<>();
        List<ExcludedFood> excluded = new ArrayList<>();

        for (Food f : foods) {
            List<String> warnings = new ArrayList<>();

            // 规则0：固定组成（烹调油、食盐）不参与整项剔除
            if (f.seasoning()) {
                allowed.add(new AllowedFood(f, List.of()));
                continue;
            }

            // 规则1：GI 硬性上限
            if (f.gi() > giLimit) {
                String limitText = giLimit < 1000 ? String.valueOf(giLimit) : "无";
                excluded.add(new ExcludedFood(f.name(),
                        "GI " + f.gi() + " 超过" + level + "允许上限 " + limitText
                                + (f.gi() > 70 ? "，属于高升糖指数食物" : "")));
                continue;
            }

            // 规则2：嘌呤约束（合并症：高尿酸血症/痛风）
            if (limitPurine && f.purineMg() > PURINE_CAP) {
                excluded.add(new ExcludedFood(f.name(),
                        "嘌呤 " + MathUtil.toFixed0(f.purineMg()) + " mg/100g 超过高尿酸上限 "
                                + MathUtil.toFixed0(PURINE_CAP)));
                continue;
            }

            // 规则3：钠约束（合并症：高血压）
            if (limitSodium && f.sodium() >= SODIUM_CAP) {
                excluded.add(new ExcludedFood(f.name(),
                        "钠 " + MathUtil.toFixed0(f.sodium()) + " mg/100g 属高钠食品（GB 28050 阈值 "
                                + MathUtil.toFixed0(SODIUM_CAP) + "），高血压者应避免"));
                continue;
            }

            // 规则4：加工食品不纳入自动配餐，但要解释清楚为什么
            if (f.avoid()) {
                List<String> why = new ArrayList<>();
                if (f.sodium() >= SODIUM_CAP) {
                    why.add("高钠");
                }
                if (f.sfa() >= SFA_CAP) {
                    why.add("高饱和脂肪");
                }
                if ("staple".equals(f.category()) && f.gi() > 70) {
                    why.add("高GI");
                }
                excluded.add(new ExcludedFood(f.name(),
                        "加工/高油盐食品" + (why.isEmpty() ? "" : "（" + String.join("、", why) + "）")
                                + "，不纳入自动配餐，偶尔食用需相应减少其他份量"));
                continue;
            }

            // 软标签：不剔除，仅提示
            if (f.gi() > 55 && f.gi() <= 70) {
                warnings.add("中GI(" + f.gi() + ")，建议控制单次份量并搭配高纤维蔬菜");
            }
            if ("nut".equals(f.category())) {
                warnings.add("坚果热量高，每日不超过 15~20g");
            }
            allowed.add(new AllowedFood(f, List.copyOf(warnings)));
        }

        return new FilterResult(List.copyOf(allowed), List.copyOf(excluded));
    }
}
