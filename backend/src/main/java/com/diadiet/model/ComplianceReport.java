package com.diadiet.model;

import java.util.List;
import java.util.Map;

/**
 * 营养达标率核验结果。
 * <p>
 * 这是整个系统里唯一"对外口径"的核算：页面表格、打印机报告、优化器的目标函数，
 * 全部读这一份结果。不允许再写第二套算法，否则必然出现"界面说达标、优化器说没达标"。
 */
public record ComplianceReport(
        List<Row> rows,
        double weightedGi,
        String giVerdict,
        Map<String, Double> mealGl,
        double dailyGl,
        String glVerdict,
        List<String> flags,
        Totals totals,
        EnergyBreakdown energyBreakdown
) {

    /**
     * 表格里的一行。
     *
     * @param status "达标" / "偏差" / "参考" / "低负荷" / "中负荷" / "高负荷"
     * @param high   仅 GL 行使用：是否高负荷
     */
    public record Row(
            String label,
            double target,
            double actual,
            String unit,
            Double ratioPct,
            String status,
            Boolean high
    ) {
    }

    /** 原始核算值（未四舍五入前的口径）：供优化器求目标函数、供论文列数据。 */
    public record Totals(
            double kcal,
            double carbs,
            double protein,
            double fat,
            double fiber,
            long sodium,
            double sfa,
            long chol
    ) {
    }

    public record EnergyBreakdown(int carbsKcal, int proteinKcal, int fatKcal) {
    }
}
