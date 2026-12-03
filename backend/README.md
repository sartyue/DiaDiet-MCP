# DiaDiet AI · Spring Boot 后端

把浏览器里的算法搬到服务端，并用 Java 的强类型 + 单元测试把医学判据钉住。

## 为什么要有这个后端

前端那套算法跑得很好，但它有个结构性弱点：**全部逻辑在一个 HTML 文件的 `<script>` 里**。
改了哪条阈值、漏了哪个分支，没有任何东西拦得住。这个后端做三件事：

1. **算法可部署**：从 `localStorage` 升级到 HTTP 服务，多用户/多端才有可能；
2. **判据可测试**：JUnit + 对拍测试，改错立刻红；
3. **契约可约束**：`PatientInput` 是明确的数据契约，字段缺失/类型错误在入口就报错。

## 运行

```bash
# 方式一：直接用脚本（会自动绕开本机 mvn 的路径问题）
cd backend
./mvn.sh -DskipTests package
java -jar target/diadiet-backend-1.0.0.jar

# 方式二：开发模式（改代码自动重生）
./mvn.sh spring-boot:run
```

启动后：

```
[Tomcat] Tomcat started on port 8080
[DiaDiet] 启动自检 · 指南=CDS-2024 · 食物库=90 种 · 配置端口=8080 · 实际端口=8080
```

### 前端如何切到后端

在网页地址后加一个参数即可（会记进 localStorage，下次自动生效）：

```
http://127.0.0.1:8899/index.html?api=http://127.0.0.1:8080/api
```

切换成功后顶栏显示「🔗 生成通道：Spring Boot 后端」。
去掉参数（`?api=`）即恢复浏览器本地算法——**断网也能演示**，这是刻意保留的降级路径。

> 后端只接管「风险评估 + 一日食谱 + 达标率核验」。
> **一周食谱与 CGM 分析仍在前端完成**，页面提示里写明了这一点，不假装全支持。

## 端口踩坑（值得单独记一笔）

某些托管环境会注入 `SERVER__PORT=0`（表示"随便给个端口"）。
Spring Boot 的宽松绑定会把它识别成 `server.port`，而**环境变量优先级高于 application.yml** ——
结果配置文件里写的 8080 被悄悄覆盖，日志只显示 `Tomcat started on port 57708`，
前端按 8080 连怎么都连不上，且没有任何报错提示。

处理方式见 `DiaDietApplication.normalizeSandboxPort()`：
只在"环境变量要求随机端口 + 用户没显式指定"时回落到 8080。
想用别的端口仍然优先：`-Dserver.port=9000` 或 `--server.port=9000`。

## API

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/status` | 健康检查 + 指南版本、食物库规模 |
| GET | `/api/foods` | 完整食物库（90 种，含钠/饱和脂肪/胆固醇） |
| POST | `/api/assess` | 风险评估 + 营养目标 + 食谱 + 达标率核验 |

`POST /api/assess` 请求体（全部字段可选，但 `age`/`sex` 建议给）：

```json
{
  "age": 45, "sex": "male",
  "height_cm": 170, "weight_kg": 85, "activity": "light",
  "fpg": 7.4, "ogtt_2h": 12.0, "hba1c": 7.1,
  "random_glucose": null, "waist": 96,
  "symptoms": false, "fasting_confirmed": true,
  "limit_purine": false, "htn": true, "hyperlipid": false, "ckd": false
}
```

响应结构与前端本地算法**逐字段一致**（Jackson 全局 `SNAKE_CASE`），
所以前端切换后端时不需要改任何取字段的代码。

错误响应（400）：

```json
{ "error": "invalid_input", "message": "空腹血糖 126.0 mmol/L 超出合理范围 [1.0, 45.0]，请检查单位" }
```

这条 message 是**产品功能的一部分**：单位填错（把 mg/dL 当 mmol/L）是最常见的输入错误，
笼统的"参数错误"会让用户没法自查。

## 对拍测试（重点）

算法是从前端 `deploy_full/index.html` 移植的。**两份实现必然漂移**，唯一的防线是对拍：

```bash
# 1. 从前端算法导出期望值（跑的是页面里那份代码）
node ../experiments/export-parity.js

# 2. 用 Java 跑同样输入，逐字段比对
./mvn.sh test
```

比对范围包括**风险等级、触发规则、营养目标、各项核算总量、每一行的达标判定、
以及每餐吃了什么食物、多少克**。只比汇总数字等于没比——两份食谱可能总能量相同但内容完全不同。

当前状态：**12 个病例全部一致**。

> 前端算法改动后必须重新导出，否则这个测试会保护一个过时的结果。

## 目录

```
src/main/java/com/diadiet/
  DiaDietApplication.java        入口 + 启动自检 + 端口兜底
  model/
    Food.java                    食物（record，不可变）
    PatientInput.java            入参契约
    LabMetrics.java              指标模型 + 单位校验
    RiskReport.java              风险评估结果（血糖/代谢双维度）
    NutritionGoals.java          营养目标
    MealPlan.java                食谱（可变，优化器要反复改写）
    ComplianceReport.java        达标率核验结果
    FilterResult.java            白名单结果（含"为什么不能吃"）
  engine/
    Thresholds.java              指南切点（唯一事实来源）
    MathUtil.java                pyround / round1（复刻 Python 取整）
    FoodDatabase.java            食物库（classpath:foods.json）
    DiabetesRiskEvaluator.java   15 条规则的规则引擎
    NutritionGoalsCalculator.java Mifflin-St Jeor + 合并症调整
    HardRuleFilter.java          白名单（GI/嘌呤/钠 + 加工食品）
    MealPlanner.java             结构模板初解 + 油盐固定组成
    ComplianceChecker.java       确定性核验（区间/上限/参考三类判据）
    MealOptimizer.java           坐标下降，目标函数直接用核验口径
  service/AssessmentService.java 业务编排
  web/                           REST 接口 + 统一异常
src/main/resources/foods.json    90 种食物（由前端 FOODS_RAW 导出）
src/test/java/.../ParityTest.java 对拍测试
```

## 已知限制（照实写）

- **周计划、CGM 分析未移植**：仍在前端完成。移植它们不难，但会让对拍面积翻倍，
  课程项目阶段优先级低于"核心链路一致"。
- **无状态服务**：接口不存用户数据，档案与随访都在浏览器 localStorage。
  这是刻意的——健康数据一旦落库就要考虑加密、留存、删除权，不该由选修课项目来扛。
- **无鉴权、CORS 放开**：`@CrossOrigin(origins = "*")` 只适用于本地演示。
  真要上线必须收紧，并加上鉴权与审计日志。
- **LLM 通道未接入后端**：前端的可插拔 LLM 通道没有搬到 Java 侧，
  因为当前没有可用的模型凭据，搬过去也只能是空壳。

---

## 账号体系（2026-12 加）

**边界**：只存账号、口令摘要（BCrypt cost 12）、TOTP 密钥、会话摘要、登录审计。
**健康档案仍然不落库** —— 那份数据留在浏览器的 localStorage 里，
服务端只负责"这个人能不能进管理端"。

### 存储

H2 文件库，首次启动自动建表并种一个管理员：

```
backend/data/diadiet.mv.db        # 想清空就直接删掉整个 data 目录
```

口令来源：环境变量 `ADMIN_INIT_PASSWORD`；没设则用 `AuthSeeder.DEV_DEFAULT`
（开发默认值单独存放在本机的 `.workbuddy\账号密码.txt`，不进仓库、不写文档）。
显式设置 `ADMIN_INIT_PASSWORD` 时会**覆盖库里已有口令**，改口令不用删库。

### 接口

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/api/auth/login` | `{account, password, otp}` → 200 `{token, role, name}`；`428` `{secret, otpauth_uri}`（首次登录，要求先绑验证器）；`401` `{error, message}` |
| GET | `/api/auth/me` | `Authorization: Bearer <token>` → 账号信息；没有/失效 → 401 |
| POST | `/api/auth/logout` | 注销当前令牌，服务端记录直接删除 |
| POST | `/api/auth/totp/reset` | 换一把新密钥，并作废该账号的全部会话 |

三重校验顺序是刻意的：**先验口令，再决定要不要发密钥，最后才验动态口令**。
这样"该账号有没有绑定验证器"不会在没通过口令校验时泄露出去。

### 令牌

不透明随机串（32 字节 → base64url），库里只存它的 SHA-256 摘要。
不用 JWT：能吊销、能在库里看谁还登着，也不用再引一套签名库。
有效期 8 小时。

### TOTP

`com.diadiet.auth.Totp` 自己实现（Base32 + HMAC-SHA1 + 动态截断，JDK 自带），
`TotpTest` 跑 RFC 6238 附录 B 的六组向量。前端 `deploy_full/assets/totp.js`
跑同一组向量 —— 两边都对齐 RFC，就等于两边互相对齐。

### 前端怎么用

前端不写死后端地址：

1. 先试配置里的 `apiBase`（`?api=` 或 localStorage `diadiet_api_base`）；
2. 再试 `http://127.0.0.1:8080/api`；
3. 两边都探不到 `/auth/me` → 退回**离线演示模式**（密钥本机生成、校验在本机），
   面板上会标「本机」，一眼能看出这是演示而不是真账号。

后端在线时，登录页的密钥面板标「服务端」，密钥只在首次绑定那一次回传，
刷新后页面只剩一句"由服务端保管"。

### 测试

```bash
./mvn.sh test     # 19 条：TOTP 7 + 登录流程 9 + 对拍 3
```

### 演示口令开关（2026-12 追加）

登录页要"直接看到动态码"，靠的是一个**显式开关**，不是把密钥塞进页面：

| 环境变量 | 默认 | 作用 |
|---|---|---|
| `ADMIN_INIT_PASSWORD` | 开发默认值 | 种管理员的口令；**显式设置会覆盖库里已有口令**（改完不用删库） |
| `ADMIN_DEMO_CODE` | 开 | 设 `0` 关掉演示开关 |

开着时 `GET /api/auth/totp/code?account=admin` 返回 `{secret, code, remaining}`，
页面拿它把当前 6 位数字直接显示出来并自动填进输入框。
关掉时同一接口返回 `403 code_hidden`，页面只显示"由服务端保管"。

这个开关是给课程演示用的：**开着等于把第二因子交给页面**，
所以它是 per-account 的库字段（`app_user.demo_visible`），生产环境改成 false 即可，
不用改代码。

存量库升级注意：`demo_visible` 用 `columnDefinition = "boolean default false"` 声明，
否则 Hibernate 对已有数据的表执行 `add column ... not null` 会被 H2 拒绝。

### 部署形态：一个地址就是完整应用

之前 `http://127.0.0.1:8080/` 打开是一行
`{"error":"internal_error","message":"No static resource ."}`
—— 因为后端只注册了 `/api/**`，根路径没有页面，而那个"路径不存在"的异常又被
通用处理器接成了 500。现在两处都修了：

1. `spring.web.resources.static-locations` 增加 `file:../deploy_full/`（和 `file:./deploy_full/`），
   后端顺带托管前端；
2. `NoResourceFoundException` 单独处理成 **404 `not_found`**，并说明页面该放哪。

打开方式：

| 地址 | 会怎样 |
|---|---|
| `http://127.0.0.1:8080/` | 完整应用；登录走服务端账号（同源，无 CORS）；算法默认在浏览器里跑 |
| `http://127.0.0.1:8080/?api=/api` | 连风险评估与配餐也走后端 |
| `file:///…/deploy_full/index.html` | 离线演示：本机生成 TOTP，算法全在本地 |

打包部署时把 `deploy_full` 放在 jar 同级目录（或打进 `classpath:/static/`）即可；
目录不存在也不影响 API，只是 `/` 没有页面。
