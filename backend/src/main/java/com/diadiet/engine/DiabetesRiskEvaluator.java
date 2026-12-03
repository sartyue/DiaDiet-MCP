package com.diadiet.engine;

import com.diadiet.model.LabMetrics;
import com.diadiet.model.RiskReport;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

import static com.diadiet.engine.MathUtil.pynum;
import static com.diadiet.engine.Thresholds.*;

/**
 * 糖尿病风险规则引擎（可解释版）。
 * <p>
 * 设计要点：<b>规则集中注册、顺序无关、取最高等级</b>。
 * 这样新增一条规则不会影响已有规则的判定结果，也让"为什么判成高风险"能逐条追溯
 * （{@code triggeredRules} 与 {@code reasons} 一一对应）。
 * <p>
 * 相比"训练一个分类模型"，规则引擎的优势就是可解释、可审计、与指南逐条对应；
 * 代价是阈值硬编码、对人群差异不敏感。项目的双引擎对照实验（a3）就是为了量化这个取舍。
 */
@Component
public class DiabetesRiskEvaluator {

    /** 风险等级排序：字符串即等级，rank 用于取最高。 */
    public static final Map<String, Integer> LEVEL_RANK = new LinkedHashMap<>();

    static {
        LEVEL_RANK.put("低风险", 0);
        LEVEL_RANK.put("中风险", 1);
        LEVEL_RANK.put("高风险", 2);
    }

    /**
     * 一条规则。
     *
     * @param id     规则编号（出现在报告里，便于追溯）
     * @param level  触发后的风险等级；{@code null} 表示"仅提示、不改变分级"
     * @param when   触发条件
     * @param why    解释文案
     */
    private record Rule(String id, String level, Predicate<LabMetrics> when, Function<LabMetrics, String> why) {
    }

    private static final List<Rule> RULES = buildRules();

    private static List<Rule> buildRules() {
        List<Rule> rules = new ArrayList<>();

        // ---------- 高风险：满足任一糖尿病诊断切点 ----------
        rules.add(new Rule("DM-01", "高风险",
                m -> m.fpg() != null && m.fpg() >= FPG_DM && m.fastingConfirmed(),
                m -> "空腹血糖 " + pynum(m.fpg()) + " mmol/L，达到糖尿病诊断切点 " + pynum(FPG_DM)
                        + " mmol/L（正常参考 <" + pynum(FPG_NORMAL_MAX) + "）"));

        rules.add(new Rule("FG-01", null,
                m -> m.fpg() != null && m.fpg() >= FPG_DM && !m.fastingConfirmed(),
                m -> "空腹血糖 " + pynum(m.fpg()) + " mmol/L 已达糖尿病切点，但未确认「空腹≥8小时」。"
                        + "非空腹状态下的血糖值不能作为判断依据，请空腹（8~10 小时，可饮白水）复查后重新评估"));

        rules.add(new Rule("DM-02", "高风险",
                m -> m.ogtt2h() != null && m.ogtt2h() >= PG2H_DM,
                m -> "餐后(OGTT)2小时血糖 " + pynum(m.ogtt2h()) + " mmol/L，达到糖尿病诊断切点 "
                        + pynum(PG2H_DM) + " mmol/L（正常参考 <" + pynum(PG2H_NORMAL_MAX) + "）"));

        rules.add(new Rule("DM-03", "高风险",
                m -> m.hba1c() != null && m.hba1c() >= HBA1C_DM,
                m -> "糖化血红蛋白 HbA1c " + pynum(m.hba1c()) + "%，达到糖尿病诊断切点 "
                        + pynum(HBA1C_DM) + "%（正常参考 <" + pynum(HBA1C_NORMAL_MAX) + "%）"));

        // 2024 版指南：随机血糖 ≥11.1 且伴典型症状方可诊断；无症状不能据此诊断
        rules.add(new Rule("DM-04", "高风险",
                m -> m.randomGlucose() != null && m.randomGlucose() >= RANDOM_GLUCOSE_DM && m.symptoms(),
                m -> "随机血糖 " + pynum(m.randomGlucose()) + " mmol/L ≥ " + pynum(RANDOM_GLUCOSE_DM)
                        + " mmol/L，且伴典型高血糖症状（多饮/多尿/多食/体重下降），达到糖尿病诊断切点，"
                        + "建议尽快到医疗机构确认"));

        rules.add(new Rule("RG-01", null,
                m -> m.randomGlucose() != null && m.randomGlucose() >= RANDOM_GLUCOSE_DM && !m.symptoms(),
                m -> "随机血糖 " + pynum(m.randomGlucose()) + " mmol/L ≥ " + pynum(RANDOM_GLUCOSE_DM)
                        + " mmol/L，但未报告典型高血糖症状。按《中国糖尿病防治指南（2024版）》，"
                        + "无症状者不能依据随机血糖诊断，需改日复查空腹血糖、HbA1c 或 OGTT 确认"));

        // ---------- 中风险：糖尿病前期 ----------
        rules.add(new Rule("PRE-01", "中风险",
                m -> m.fpg() != null && m.fpg() >= FPG_NORMAL_MAX && m.fpg() < FPG_DM && m.fastingConfirmed(),
                m -> "空腹血糖 " + pynum(m.fpg()) + " mmol/L，超过正常值 " + pynum(FPG_NORMAL_MAX)
                        + " 但未达糖尿病切点，属于空腹血糖受损（糖尿病前期）"));

        rules.add(new Rule("FG-02", null,
                m -> m.fpg() != null && m.fpg() >= FPG_NORMAL_MAX && m.fpg() < FPG_DM && !m.fastingConfirmed(),
                m -> "血糖 " + pynum(m.fpg()) + " mmol/L 超过空腹正常上限，但未确认空腹条件；"
                        + "建议空腹复查空腹血糖或加测 HbA1c/OGTT 后再判断"));

        rules.add(new Rule("PRE-02", "中风险",
                m -> m.ogtt2h() != null && m.ogtt2h() >= PG2H_NORMAL_MAX && m.ogtt2h() < PG2H_DM,
                m -> "餐后(OGTT)2小时血糖 " + pynum(m.ogtt2h()) + " mmol/L，超过正常值 "
                        + pynum(PG2H_NORMAL_MAX) + " 但未达糖尿病切点，属于糖耐量异常（糖尿病前期）"));

        rules.add(new Rule("PRE-03", "中风险",
                m -> m.hba1c() != null && m.hba1c() >= HBA1C_NORMAL_MAX && m.hba1c() < HBA1C_DM,
                m -> "糖化血红蛋白 HbA1c " + pynum(m.hba1c()) + "%，处于 " + pynum(HBA1C_NORMAL_MAX)
                        + "%~" + pynum(HBA1C_DM) + "% 之间，提示血糖控制边缘状态（糖尿病前期）"));

        // ---------- 代谢风险提示：不改变血糖分级，只追加原因 ----------
        rules.add(new Rule("BMI-01", null,
                m -> m.bmi() != null && m.bmi() >= BMI_NORMAL_MAX,
                m -> "BMI " + pynum(m.bmi()) + " 超过中国超重标准 " + pynum(BMI_NORMAL_MAX)
                        + (m.bmi() >= BMI_OBESE ? "，已达肥胖标准 " + pynum(BMI_OBESE) : "")
                        + "，是胰岛素抵抗与2型糖尿病的重要危险因素"));

        rules.add(new Rule("BMI-02", null,
                m -> m.bmi() != null && m.bmi() < BMI_NORMAL_MIN,
                m -> "BMI " + pynum(m.bmi()) + " 低于正常下限 " + pynum(BMI_NORMAL_MIN)
                        + "，需警惕营养不良或其他消耗性疾病"));

        rules.add(new Rule("WC-01", null,
                m -> (m.waist() != null && "male".equals(m.sex()) && m.waist() >= WAIST_MALE_ABDOMINAL)
                        || (m.waist() != null && "female".equals(m.sex()) && m.waist() >= WAIST_FEMALE_ABDOMINAL),
                m -> "腰围 " + pynum(m.waist()) + " cm，达到腹型肥胖标准（男 ≥"
                        + MathUtil.toFixed0(WAIST_MALE_ABDOMINAL) + " / 女 ≥"
                        + MathUtil.toFixed0(WAIST_FEMALE_ABDOMINAL) + " cm），"
                        + "内脏脂肪堆积与糖代谢异常密切相关"));

        return List.copyOf(rules);
    }

    /** 核心检验项：缺哪一项都要显式告诉用户"这次判断缺了什么"，不能静默当成正常。 */
    private static final Map<String, String> CORE_FIELDS = new LinkedHashMap<>();

    static {
        CORE_FIELDS.put("fpg", "空腹血糖");
        CORE_FIELDS.put("ogtt2h", "OGTT 2小时血糖");
        CORE_FIELDS.put("hba1c", "糖化血红蛋白");
        CORE_FIELDS.put("randomGlucose", "随机血糖");
    }

    /**
     * 对外唯一评估入口。
     */
    public RiskReport evaluate(LabMetrics m) {
        List<String> reasons = new ArrayList<>();
        List<String> triggeredIds = new ArrayList<>();
        List<String> levels = new ArrayList<>();

        for (Rule rule : RULES) {
            if (rule.when().test(m)) {
                reasons.add("[" + rule.id() + "] " + rule.why().apply(m));
                triggeredIds.add(rule.id());
                if (rule.level() != null) {
                    levels.add(rule.level());
                }
            }
        }

        String finalLevel = "低风险";
        for (String lv : levels) {
            if (LEVEL_RANK.get(lv) > LEVEL_RANK.get(finalLevel)) {
                finalLevel = lv;
            }
        }

        // ---------- 代谢风险维度（中国成人标准） ----------
        // BMI：<18.5 低体重 / 18.5~23.9 正常 / 24~27.9 超重 / ≥28 肥胖
        // 腰围：男 ≥90cm、女 ≥85cm 为腹型肥胖
        // 分级：肥胖，或「腹型肥胖 + 超重」→ 高；超重或腹型肥胖 → 中；其余 → 低
        double waistCut = "female".equals(m.sex()) ? WAIST_FEMALE_ABDOMINAL : WAIST_MALE_ABDOMINAL;
        boolean obese = m.bmi() != null && m.bmi() >= BMI_OBESE;
        boolean overweight = m.bmi() != null && m.bmi() >= BMI_NORMAL_MAX;
        boolean abdominal = m.waist() != null && m.waist() >= waistCut;

        String metabolicLevel = "低风险";
        if (obese || (abdominal && overweight)) {
            metabolicLevel = "高风险";
        } else if (overweight || abdominal) {
            metabolicLevel = "中风险";
        }

        List<String> metabolicReasons = new ArrayList<>();
        if (obese) {
            metabolicReasons.add("BMI " + pynum(m.bmi()) + " ≥ " + pynum(BMI_OBESE) + "（肥胖）");
        } else if (overweight) {
            metabolicReasons.add("BMI " + pynum(m.bmi()) + " ≥ " + pynum(BMI_NORMAL_MAX) + "（超重）");
        }
        if (abdominal) {
            metabolicReasons.add("腰围 " + pynum(m.waist()) + " cm ≥ " + pynum(waistCut)
                    + " cm（腹型肥胖，男 90 / 女 85）");
        }
        if (m.bmi() != null && m.bmi() < BMI_NORMAL_MIN) {
            metabolicReasons.add("BMI " + pynum(m.bmi()) + " < " + pynum(BMI_NORMAL_MIN) + "（低体重）");
        }

        // 饮食限制等级取两个维度中较高者：血糖正常但代谢风险高的人，同样应限制高 GI 食物
        String dietLevel = LEVEL_RANK.get(metabolicLevel) > LEVEL_RANK.get(finalLevel)
                ? metabolicLevel : finalLevel;

        // 两个维度不一致时给出显式提示，避免用户只看颜色不看数字
        String summaryNote = "";
        if ("低风险".equals(finalLevel) && !"低风险".equals(metabolicLevel)) {
            summaryNote = "血糖指标正常，但代谢风险为「" + metabolicLevel + "」。体重/腰围异常本身即是"
                    + "胰岛素抵抗与 2 型糖尿病的重要危险因素，建议同步进行体重管理与代谢筛查，"
                    + "不要因为「血糖正常」而忽视。";
        } else if (!"低风险".equals(finalLevel) && "低风险".equals(metabolicLevel)) {
            summaryNote = "体重与腰围处于正常范围，主要问题集中在血糖维度，请按血糖风险等级处理。";
        }

        List<String> missing = new ArrayList<>();
        collectMissing(m, missing);

        return new RiskReport(finalLevel, finalLevel, metabolicLevel, dietLevel,
                List.copyOf(metabolicReasons), summaryNote, List.copyOf(reasons),
                List.copyOf(triggeredIds), List.copyOf(missing),
                GUIDELINE_VERSION, REPORT_DISCLAIMER);
    }

    private void collectMissing(LabMetrics m, List<String> out) {
        if (m.fpg() == null) {
            out.add(CORE_FIELDS.get("fpg"));
        }
        if (m.ogtt2h() == null) {
            out.add(CORE_FIELDS.get("ogtt2h"));
        }
        if (m.hba1c() == null) {
            out.add(CORE_FIELDS.get("hba1c"));
        }
        if (m.randomGlucose() == null) {
            out.add(CORE_FIELDS.get("randomGlucose"));
        }
    }
}
