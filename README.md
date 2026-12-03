# DiaDiet AI · 糖尿病营养决策系统

把一张化验单变成一天的三餐 —— 可核对、能照着买菜。

**在线试用**：<http://47.111.128.22:8090/> · **仓库**：<https://github.com/sartyue/DiaDiet-MCP>

管理员入口（用于查看"管理员端多出来的那一层配置与导出"）：
账号 `admin`，口令由部署者通过环境变量 `ADMIN_INIT_PASSWORD` 指定；
课程演示版本登录页会直接显示 6 位动态口令。

<p align="center">
  <img src="docs/screenshots/03-meal.png" width="900" alt="一日三餐：每日目标、食谱、营养达标率">
</p>

---

## 界面

| 管理员登录（口令 + 6 位动态码） | 风险评估：判定依据逐条摊开 |
|---|---|
| ![](docs/screenshots/01-login.png) | ![](docs/screenshots/02-risk.png) |

| 一日三餐：目标 / 食谱 / 达标率 | 一周食谱：7×3 的排布与采购清单 |
|---|---|
| ![](docs/screenshots/03-meal.png) | ![](docs/screenshots/04-week.png) |

| 手机端（390px 竖屏） | 打印报告（A4 三页，图为第一页） |
|---|---|
| ![](docs/screenshots/05-mobile.png) | ![](docs/screenshots/06-report.png) |

报告样张：[打印报告样张.pdf](打印报告样张.pdf)

---

## 它做什么

| 模块 | 输入 | 输出 |
|---|---|---|
| **风险评估** | 年龄、性别、身高体重、腰围、FPG、OGTT 2h、HbA1c、血压、血脂、肾功能、妊娠/用药等 | 血糖风险等级 + 代谢风险等级（依据 CDS 2024 指南的判定规则） |
| **一日三餐** | 风险评估结果 + 口味/忌口/餐次偏好 | 带克数、热量、三大营养素的一日食谱，附替换清单与理由 |
| **一周食谱** | 同上 + 7×3 排布 | 一周 21 餐，避免重复，给出采购清单 |
| **CGM 分析** | 动态血糖仪导出的 CSV/TXT | TIR / TBR / TAR、平均血糖、变异系数、日内曲线 |
| **打印报告** | 以上任意结果 | A4 三页：评估、食谱、依据与免责声明 |

数据全部留在浏览器本地（`localStorage`），不上传。

---

## 技术栈

- **前端**：单文件 `deploy_full/index.html`（原生 JS，无构建工具）；ECharts 走本地 `vendor/`，离线可用
- **后端**（可选）：Spring Boot 3.2.5 / Java 17 / H2（文件模式）/ JPA
- **认证**：BCrypt（cost 12）+ RFC 6238 TOTP（30 秒、±1 窗口）+ 不透明会话令牌（库里存 SHA-256）
- **测试**：前端 `node --test`（123 条）；后端 JUnit 5（24 条）

---

## 仓库结构

```
deploy_full/            前端成品（双击 index.html 即可离线运行）
  index.html            单文件应用
  assets/totp.js        RFC 6238 实现（Base32 + SHA-1 + HMAC，不依赖 WebCrypto）
  vendor/echarts.min.js 本地图表库
backend/                Spring Boot 后端（账号体系 + 规则引擎 + 配餐优化）
tests/                  前端单元测试（风险规则、CGM、TOTP）
lib/load-logic.js       把 index.html 里的逻辑抽出来给测试用
experiments/            双引擎对拍、消融实验、LLM 路径试验
tools/                  局域网地址助手、阿里云部署脚本
docs/screenshots/       README 用的截图
Dockerfile              一个镜像：后端 + 前端，只暴露 8080
部署说明.md             本机 / 局域网 / 公网 三种部署方式
```

---

## 本地运行

### 只在前端玩（零依赖）

```bash
# 方式一：直接双击 deploy_full/index.html
# 方式二：起个静态服务器
python -m http.server 8081 --bind 127.0.0.1
```

### 带后端（真账号 + 服务端校验）

```bash
cd backend
mvn -s settings.xml package
ADMIN_INIT_PASSWORD='your-password' java -jar target/diadiet-backend-1.0.0.jar
# 打开 http://127.0.0.1:8080/ ，后端会顺带托管 ../deploy_full
```

`ADMIN_INIT_PASSWORD` 不设也能跑：首次启动会随机生成口令并**在日志里打印一次**，
请立即记录。改口令只需重设该环境变量后重启，不用删库。

### Docker

```bash
docker build -t diadiet .
docker run -d -p 8080:8080 -e ADMIN_INIT_PASSWORD='your-password' --name diadiet diadiet
```

---

## 测试

```bash
# 前端
node --test tests/risk-engine.test.js tests/cgm.test.js tests/totp.test.js

# 后端
cd backend && mvn -s settings.xml test
```

前端 TOTP 与后端 `Totp.java` 都对着 **RFC 6238 附录 B** 的标准向量做了断言，
另有 `ParityTest` 保证"浏览器算的"和"服务端算的"结果逐字段一致。

---

## 几个设计取舍

**为什么前端不用框架。** 全站只有一个页面、一次交互链路，构建工具带来的收益不抵它带来的部署复杂度；也让"双击 HTML 就能用"成为可能。

**为什么要有双引擎和对拍测试。** 项目里同一套营养规则写了两遍（JS 给离线、Java 给服务端）。两处实现难免漂移，所以 `experiments/export-parity.js` 导出用例、`ParityTest` 逐字段比对 —— 漂移会直接变成测试失败，而不是"线上结果不一样"。

**为什么动态口令可以"直接显示"。** 那是一个显式的演示开关（`ADMIN_DEMO_CODE`，默认开）。关掉后口令只存在于验证器的密钥里，页面上只剩"由服务端保管"。开着等于把第二因子交给页面，只适合课程演示。

**为什么风险等级只有两档粗分级。** 分级越细，规则越依赖大量临床参数，误判代价越高。这里按 CDS 2024 的判定条件输出"高/中/低"，并在界面上把判定依据逐条摊开，让用户能核对而不是盲信。

---

## 免责声明

本项目为课程作业，用于演示"规则引擎 + 配餐优化 + 可核对的报告"这套工程实现。
评分规则参考《中国糖尿病医学营养治疗指南（CDS 2024）》等公开文献，**不构成医疗建议**，
不能替代医生或注册营养师的诊疗意见。如有健康问题请就医。