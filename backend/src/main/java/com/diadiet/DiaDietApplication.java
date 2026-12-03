package com.diadiet;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * DiaDiet AI 后端入口。
 * <p>
 * 这个后端不是"把前端算法抄一遍"：它的存在意义有两个，
 * 一是把算法从浏览器搬到可部署的服务端（前端 localStorage 撑不起真实多用户），
 * 二是用 Java 的强类型 + 单元测试把医学判据钉住（前端只有一个 HTML，改错没人拦得住）。
 * <p>
 * 与前端保持一致的唯一办法是<b>对拍测试</b>：同一份输入同时跑两边，逐字段比对
 * （见 {@code ParityTest}）。不一致就是 bug，不允许"大概是浮点误差"。
 */
@SpringBootApplication
public class DiaDietApplication {

    public static void main(String[] args) {
        normalizeSandboxPort(args);
        SpringApplication.run(DiaDietApplication.class, args);
    }

    /**
     * 兼容"沙箱/容器把端口设成 0（随机分配）"的运行环境。
     * <p>
     * 踩过的坑：某些托管环境会注入 {@code SERVER__PORT=0}，
     * Spring Boot 的宽松绑定会把它识别成 {@code server.port}，
     * 而<b>环境变量优先级高于 application.yml</b> —— 结果配置文件里写的 8080 被悄悄覆盖，
     * 日志只显示 "Tomcat started on port 57708"，前端按 8080 连根本连不上。
     * <p>
     * 处理方式：只有在"环境变量要求随机端口、且用户没显式指定端口"时才回落到 8080。
     * 想用别的端口仍然可以 {@code -Dserver.port=9000} 或 {@code --server.port=9000}（两者优先级更高）。
     */
    private static void normalizeSandboxPort(String[] args) {
        boolean explicit = System.getProperty("server.port") != null;
        for (String a : args) {
            if (a.startsWith("--server.port=")) {
                explicit = true;
                break;
            }
        }
        if (explicit) {
            return;
        }
        String injected = System.getenv("SERVER__PORT");
        if ("0".equals(injected)) {
            System.setProperty("server.port", "8080");
        }
    }

    /**
     * 启动自检：把"实际生效的配置"打出来。
     * <p>
     * 存在的理由很实际：开发时遇到过 Tomcat 起了随机端口（server.port 没读到），
     * 但从日志上只看到 "Tomcat started on port 57708"，排查方向完全是懵的。
     * 把配置来源和生效值一起打出来，这类问题 3 秒定位。
     */
    @org.springframework.context.annotation.Bean
    org.springframework.boot.ApplicationRunner startupReport(
            org.springframework.core.env.Environment env,
            com.diadiet.engine.FoodDatabase db) {
        return args -> System.out.println(String.format(
                "[DiaDiet] 启动自检 · 指南=%s · 食物库=%d 种 · 配置端口=%s · 实际端口=%s",
                com.diadiet.engine.Thresholds.GUIDELINE_VERSION,
                db.size(),
                env.getProperty("server.port"),
                env.getProperty("local.server.port")));
    }
}
