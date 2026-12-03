package com.diadiet.model;

import java.util.List;

/**
 * 白名单过滤结果。
 * <p>
 * {@code excluded} 不是"日志"，而是给用户看的<b>解释</b>：
 * 每个被剔除的食物都要说清"为什么不能吃"，否则用户只会觉得系统少给了东西。
 */
public record FilterResult(List<AllowedFood> allowed, List<ExcludedFood> excluded) {

    /** 允许食用的食物 + 软提示（不剔除但需要提醒的，如中 GI、坚果热量高）。 */
    public record AllowedFood(Food food, List<String> warnings) {
    }

    /** 被硬规则剔除的食物。 */
    public record ExcludedFood(String name, String reason) {
    }
}
