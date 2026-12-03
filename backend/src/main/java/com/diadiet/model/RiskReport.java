package com.diadiet.model;

import java.util.List;

/**
 * 风险评估结果。
 * <p>
 * 刻意给出<b>两个独立维度</b>：
 * <ul>
 *   <li>{@code glycemicRisk} —— 血糖是否达到糖尿病或前期切点</li>
 *   <li>{@code metabolicRisk} —— 体重/腰围反映的胰岛素抵抗负荷</li>
 * </ul>
 * 这样避免"血糖正常但重度肥胖"被一张绿色卡片误判为健康。
 * {@code dietRiskLevel} 取两者较高者，供饮食硬规则过滤使用。
 */
public record RiskReport(
        String riskLevel,
        String glycemicRisk,
        String metabolicRisk,
        String dietRiskLevel,
        List<String> metabolicReasons,
        String summaryNote,
        List<String> reasons,
        List<String> triggeredRules,
        List<String> missingFields,
        String guideline,
        String disclaimer
) {
}
