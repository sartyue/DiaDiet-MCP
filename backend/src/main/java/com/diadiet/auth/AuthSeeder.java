package com.diadiet.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 首次启动建管理员；之后每次启动只校正"演示可见"开关。
 * <p>
 * 口令优先级：环境变量 {@code ADMIN_INIT_PASSWORD} → 否则开发默认值并<b>大声警告</b>。
 * 演示开关：{@code ADMIN_DEMO_CODE=0/false} 关掉，否则开着（登录页直接显示动态码）。
 */
@Component
public class AuthSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AuthSeeder.class);
    /* 仓库里不放任何口令：没设 ADMIN_INIT_PASSWORD 就随机生成一把，
       只在启动日志里打印一次。课程演示要固定口令就设环境变量。 */
    private static final int GENERATED_LEN = 12;
    private static final java.security.SecureRandom RND = new java.security.SecureRandom();

    private final AppUserRepository users;
    private final AuthService service;

    public AuthSeeder(AppUserRepository users, AuthService service) {
        this.users = users;
        this.service = service;
    }

    /** 12 位随机口令（大小写+数字，去掉了容易看错的 0/O/1/l/I）。 */
    private static String randomPassword() {
        final String alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
        StringBuilder sb = new StringBuilder(GENERATED_LEN);
        for (int i = 0; i < GENERATED_LEN; i++) {
            sb.append(alphabet.charAt(RND.nextInt(alphabet.length())));
        }
        return sb.toString();
    }

    @Override
    public void run(ApplicationArguments args) {
        boolean demoVisible = !"0".equals(System.getenv("ADMIN_DEMO_CODE"))
                && !"false".equalsIgnoreCase(String.valueOf(System.getenv("ADMIN_DEMO_CODE")));

        AppUser admin = users.findByAccount("admin").orElse(null);
        if (admin == null) {
            String raw = System.getenv("ADMIN_INIT_PASSWORD");
            boolean generated = raw == null || raw.isBlank();
            if (generated) {
                raw = randomPassword();
            }
            admin = new AppUser("admin", "系统管理员", "ADMIN", service.encode(raw));
            admin.setDemoVisible(demoVisible);
            /* 演示开关开着时先把密钥建好：这样新部署的机器一打开登录页就能看到
               动态码，而不是先走一次"绑定验证器"的 428。关掉开关则保持"首次登录再绑"。 */
            if (demoVisible) {
                admin.setTotpSecret(Totp.randomSecret());
            }
            users.save(admin);
            if (generated) {
                log.warn("未设置 ADMIN_INIT_PASSWORD：已为 admin 随机生成口令【{}】（仅此一次显示，请立即记录或改掉）", raw);
            } else {
                log.info("已创建管理员 admin，口令取自 ADMIN_INIT_PASSWORD（不回显）。");
            }
        } else {
            boolean changed = false;
            if (admin.isDemoVisible() != demoVisible) {
                /* 库已经存在时，用环境变量校正开关，不用手动删库 */
                admin.setDemoVisible(demoVisible);
                changed = true;
            }
            /* 显式给了 ADMIN_INIT_PASSWORD 就以它为准：口令改了就立刻生效，
               不用删库、也不用临时改代码。没给就一动不动。 */
            String raw = System.getenv("ADMIN_INIT_PASSWORD");
            if (raw != null && !raw.isBlank() && !service.matches(raw, admin.getPasswordHash())) {
                admin.setPasswordHash(service.encode(raw));
                changed = true;
                log.info("管理员口令已按 ADMIN_INIT_PASSWORD 更新（不回显）。");
            }
            if (changed) {
                users.save(admin);
            }
        }

        if (demoVisible) {
            log.warn("演示开关已开：/api/auth/totp/code 会把动态口令交给页面显示。生产环境请设 ADMIN_DEMO_CODE=0。");
        }
    }
}