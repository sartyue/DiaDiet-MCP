package com.diadiet.web;

import com.diadiet.engine.Thresholds;
import com.diadiet.model.Food;
import com.diadiet.model.PatientInput;
import com.diadiet.service.AssessmentService;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 评估接口。
 * <p>
 * 接口刻意做成<b>无状态</b>的：入参自带完整档案，服务端不存用户数据。
 * 课程项目阶段这样最省事，也避免了"半吊子的账号体系"带来的合规风险
 * （健康数据一旦落库，就要考虑加密、留存、删除权，这些不是一个选修课项目该扛的）。
 */
@RestController
@RequestMapping("/api")
@CrossOrigin(origins = "*")
public class AssessmentController {

    private final AssessmentService service;

    public AssessmentController(AssessmentService service) {
        this.service = service;
    }

    /** 健康检查 + 元信息：前端用它判断"当前是本地算法还是后端服务"。 */
    @GetMapping("/status")
    public Map<String, Object> status() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("service", "diadiet-backend");
        m.put("guideline", Thresholds.GUIDELINE_VERSION);
        m.put("food_count", service.database().size());
        m.put("risk_engine", "rule-based (CDS-2024 guideline)");
        m.put("meal_planner", "rule init + coordinate-descent optimizer");
        return m;
    }

    /** 食物库（供前端展示"为什么不能吃"或做数据核对）。 */
    @GetMapping("/foods")
    public List<Food> foods() {
        return service.database().all();
    }

    /** 核心：风险评估 + 营养目标 + 食谱 + 达标率核验，一次返回。 */
    @PostMapping("/assess")
    public AssessmentService.AssessmentResult assess(@RequestBody PatientInput input) {
        return service.run(input);
    }
}
