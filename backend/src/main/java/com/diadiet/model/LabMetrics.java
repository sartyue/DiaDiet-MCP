package com.diadiet.model;

import com.diadiet.engine.MathUtil;

/**
 * 检验指标输入模型：负责把入参规整成可判定的数值，并做范围校验。
 * <p>
 * 校验的主要目的不是"防坏数据"，而是<b>防单位填错</b>：
 * 把 mg/dL 当 mmol/L 填进来（比如空腹血糖填 126）会让规则引擎直接判成极端高血糖，
 * 用户看到的是一份"看起来很专业但完全错误"的报告。这类错误必须在入口就挡住。
 */
public final class LabMetrics {

    private final Integer age;
    private final String sex;
    private final Double fpg;
    private final Double ogtt2h;
    private final Double hba1c;
    private final Double randomGlucose;
    private final Double bmi;
    private final Double waist;
    private final boolean symptoms;
    private final boolean fastingConfirmed;

    public LabMetrics(PatientInput in) {
        this(in, null);
    }

    /**
     * @param bmiOverride 用档案现算的 BMI 覆盖入参里的 bmi。
     *                    档案里的 bmi 可能是建档时的旧值，用户改过体重后必须现算，
     *                    否则代谢风险会"冻结"在建档那天。
     */
    public LabMetrics(PatientInput in, Double bmiOverride) {
        this.age = in.age();
        this.sex = in.sex();
        this.fpg = in.fpg();
        this.ogtt2h = in.ogtt2h();
        this.hba1c = in.hba1c();
        this.randomGlucose = in.randomGlucose();
        this.bmi = bmiOverride != null ? bmiOverride : in.bmi();
        this.waist = in.waist();
        this.symptoms = in.hasSymptom();
        this.fastingConfirmed = in.isFastingConfirmedOrDefault();
        checkRange();
    }

    private void checkRange() {
        checkGlucose("空腹血糖", fpg);
        checkGlucose("OGTT 2小时血糖", ogtt2h);
        checkGlucose("随机血糖", randomGlucose);
        if (hba1c != null && !(hba1c >= 3.0 && hba1c <= 20.0)) {
            throw new IllegalArgumentException(
                    "HbA1c 数值 " + MathUtil.pynum(hba1c) + "% 超出合理范围 [3.0, 20.0]（应为百分比 %）");
        }
        if (bmi != null && !(bmi >= 10.0 && bmi <= 60.0)) {
            throw new IllegalArgumentException("BMI 数值 " + MathUtil.pynum(bmi) + " 超出合理范围 [10.0, 60.0]");
        }
        if (waist != null && !(waist >= 40.0 && waist <= 200.0)) {
            throw new IllegalArgumentException("腰围 " + MathUtil.pynum(waist) + " cm 超出合理范围 [40.0, 200.0]");
        }
    }

    private static void checkGlucose(String label, Double value) {
        if (value != null && !(value >= 1.0 && value <= 45.0)) {
            throw new IllegalArgumentException(
                    label + " " + MathUtil.pynum(value) + " mmol/L 超出合理范围 [1.0, 45.0]，请检查单位");
        }
    }

    public Integer age() {
        return age;
    }

    public String sex() {
        return sex;
    }

    public Double fpg() {
        return fpg;
    }

    public Double ogtt2h() {
        return ogtt2h;
    }

    public Double hba1c() {
        return hba1c;
    }

    public Double randomGlucose() {
        return randomGlucose;
    }

    public Double bmi() {
        return bmi;
    }

    public Double waist() {
        return waist;
    }

    public boolean symptoms() {
        return symptoms;
    }

    public boolean fastingConfirmed() {
        return fastingConfirmed;
    }
}
