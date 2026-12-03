package com.diadiet.model;

/**
 * 评估入参（人口学 + 检验指标 + 合并症开关）。
 * <p>
 * 单独抽出来是为了让 engine / service 不依赖 Web 层的 DTO：
 * Controller 把 JSON 转成这个对象，之后整条链路都用它，换传输协议时引擎不用动。
 * <p>
 * 所有数值字段用包装类型，因为"没填"和"填了 0"在医学上是两件事：
 * 没填的指标不参与判定，也不能被当成正常值。
 *
 * @param age              年龄（岁）
 * @param sex              male / female
 * @param heightCm         身高（cm）
 * @param weightKg         体重（kg）
 * @param bmi              BMI（可由身高体重派生；两者都有时以现算值为准）
 * @param waist            腰围（cm）
 * @param activity         体力活动水平：sedentary / light / moderate / active
 * @param fpg              空腹血糖（mmol/L）
 * @param ogtt2h           OGTT 2 小时血糖（mmol/L）
 * @param hba1c            糖化血红蛋白（%）
 * @param randomGlucose    随机血糖（mmol/L）
 * @param symptoms         是否伴典型高血糖症状
 * @param fastingConfirmed 是否已确认空腹 ≥8 小时
 * @param limitPurine      合并高尿酸/痛风：限嘌呤
 * @param htn              合并高血压：限钠
 * @param hyperlipid       合并高血脂：限饱和脂肪
 * @param ckd              合并慢性肾病：限蛋白
 */
public record PatientInput(
        Integer age,
        String sex,
        Double heightCm,
        Double weightKg,
        Double bmi,
        Double waist,
        String activity,
        Double fpg,
        // snake_case 策略会把 ogtt2h 原样保留（数字不触发下划线），而前端传的是 ogtt_2h
        @com.fasterxml.jackson.annotation.JsonProperty("ogtt_2h") Double ogtt2h,
        Double hba1c,
        Double randomGlucose,
        Boolean symptoms,
        Boolean fastingConfirmed,
        Boolean limitPurine,
        Boolean htn,
        Boolean hyperlipid,
        Boolean ckd
) {

    public boolean hasSymptom() {
        return Boolean.TRUE.equals(symptoms);
    }

    /** 缺省视为"已确认空腹"，保证历史记录（无此字段）的行为不变；用户主动选"否"才降级。 */
    public boolean isFastingConfirmedOrDefault() {
        return fastingConfirmed == null || fastingConfirmed;
    }

    public boolean withPurineLimit() {
        return Boolean.TRUE.equals(limitPurine);
    }

    public boolean withHtn() {
        return Boolean.TRUE.equals(htn);
    }

    public boolean withHyperlipid() {
        return Boolean.TRUE.equals(hyperlipid);
    }

    public boolean withCkd() {
        return Boolean.TRUE.equals(ckd);
    }
}
