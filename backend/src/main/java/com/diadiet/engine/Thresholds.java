package com.diadiet.engine;

/**
 * 《中国糖尿病防治指南（2024 版）》核心切点。
 * <p>
 * 全项目唯一事实来源：规则引擎、前端提示、测试用例都引用这里，
 * 不允许在别处再写一遍魔法数字——否则"改了一处忘了另一处"是迟早的事。
 * <p>
 * 2024 版由中华医学会糖尿病学分会（CDS）于 2024-12-31 发布，替代 2020 版。
 */
public final class Thresholds {

    private Thresholds() {
    }

    public static final String GUIDELINE_VERSION = "CDS-2024";

    /** 空腹血糖正常上限（mmol/L） */
    public static final double FPG_NORMAL_MAX = 6.1;
    /** 空腹血糖糖尿病切点（mmol/L） */
    public static final double FPG_DM = 7.0;
    /** OGTT 2h 血糖正常上限（mmol/L） */
    public static final double PG2H_NORMAL_MAX = 7.8;
    /** OGTT 2h 血糖糖尿病切点（mmol/L） */
    public static final double PG2H_DM = 11.1;
    /** 随机血糖糖尿病切点（mmol/L），需伴典型症状 */
    public static final double RANDOM_GLUCOSE_DM = 11.1;
    /** HbA1c 正常上限（%） */
    public static final double HBA1C_NORMAL_MAX = 6.0;
    /** HbA1c 糖尿病切点（%） */
    public static final double HBA1C_DM = 6.5;
    /** BMI 正常下限（中国标准） */
    public static final double BMI_NORMAL_MIN = 18.5;
    /** BMI 超重下限（中国标准） */
    public static final double BMI_NORMAL_MAX = 24.0;
    /** BMI 肥胖下限（中国标准） */
    public static final double BMI_OBESE = 28.0;
    /** 男性腹型肥胖腰围（cm） */
    public static final double WAIST_MALE_ABDOMINAL = 90.0;
    /** 女性腹型肥胖腰围（cm） */
    public static final double WAIST_FEMALE_ABDOMINAL = 85.0;

    public static final String REPORT_DISCLAIMER =
            "本结果为课程项目的教育性风险评估，不构成医学诊断。依据《中国糖尿病防治指南（2024版）》，"
            + "无典型高血糖症状者需改日复查确认，随机血糖不用于无症状者的诊断确认。";
}
