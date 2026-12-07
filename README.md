# 分布式账户交易系统（Distributed Account System）

多模块 Spring Boot 3.2.5 / Java 17 分布式账户交易系统：把"转账"做成跨服务的手写 TCC 分布式事务，
叠加"规则引擎 + LLM（DeepSeek）双引擎风控"与"对账"子系统。核心目标：**钱不能错**
（余额守恒、幂等、空悬挂、补偿闭环）+ **分布式事务的工程正确性**。

## 模块与端口

| 模块 | 端口 | 数据源 | 职责 |
|---|---|---|---|
| account-service | 8081 | account_db | 开户、查询、TCC Try/Confirm/Cancel 原子操作 |
| transaction-service | 8082 | transaction_db + reconciliation_db | 转账编排（TCC 发起方）、RocketMQ 事务消息、风控接入、补偿、对账 |
| ai-service | 8083 | Redis | 规则评估后的 LLM 深度分析（RiskAgent）、对账问答（ReconAgent） |
| common | — | — | DTO、枚举、雪花 ID、API Key 组件 |

技术栈：MySQL 8 / Redis 7 / RocketMQ 4.9.7 / MyBatis-Plus / Resilience4j / ShedLock / Micrometer+Prometheus+Zipkin+Grafana / SpringDoc。

## 快速启动（Docker 一键）

```bash
cp .env.example .env          # 按需修改口令；DEEPSEEK_API_KEY 可不填（风控走降级）
docker compose up -d --build  # MySQL/Redis/RocketMQ + 三服务，自动建库建表
docker compose ps             # 等待三服务 healthy
```

带监控栈（Zipkin/Prometheus/Grafana/RocketMQ 控制台）：

```bash
docker compose -f docker-compose.yml -f docker-compose.monitoring.yml up -d --build
```

- Swagger：http://localhost:8081/swagger-ui.html （8082/8083 同理）
- Grafana：http://localhost:3000 （admin/admin，总览看板已自动装配）
- Prometheus：http://localhost:9090 （含 5 条核心告警规则）
- RocketMQ 控制台：http://localhost:8180
- Zipkin：http://localhost:9411

本地开发（不起 Docker）：先 `mvn.cmd clean compile`，再按 account(8081) → transaction(8082) → ai(8083) 顺序启动；
需本地 MySQL/Redis/RocketMQ（建表脚本在各模块 `src/main/resources/db/`）。

## 接口鉴权（T23）

`SECURITY_API_KEY` 环境变量非空时，三服务的 `/api/*` 接口要求请求头 `X-API-Key`
（服务间调用自动透传）；为空时不启用（本地零依赖演示模式）。所有示例加 `-H "X-API-Key: <密钥>"`。

## 演示脚本（5 分钟跑通主链路）

```bash
KEY=<你的API密钥>; BASE=http://localhost:8082

# 1. 开户（两个账户，各 10000）
curl -s -X POST localhost:8081/api/accounts -H "Content-Type: application/json" -H "X-API-Key: $KEY" -d '{"userName":"Alice"}'
curl -s -X POST localhost:8081/api/accounts -H "Content-Type: application/json" -H "X-API-Key: $KEY" -d '{"userName":"Bob"}'

# 2. 发起转账（异步受理，立即返回 txNo）
curl -s -X POST $BASE/api/transactions/transfer -H "Content-Type: application/json" -H "X-API-Key: $KEY" \
  -d '{"fromAccountNo":"<Alice账号>","toAccountNo":"<Bob账号>","amount":100.00}'

# 3. 轮询交易状态（T21：PROCESSING→TRYING→CONFIRMED / PENDING_REVIEW 等）
curl -s $BASE/api/transactions/<txNo> -H "X-API-Key: $KEY"

# 4.（如转 PENDING_REVIEW）人工审核：通过 or 拒绝
curl -s -X POST $BASE/api/transactions/<txNo>/review -H "Content-Type: application/json" -H "X-API-Key: $KEY" \
  -d '{"approved":true,"reviewer":"admin"}'

# 5. 对账（mock 源会制造少量演示差异）
curl -s -X POST $BASE/api/reconciliation/run -H "X-API-Key: $KEY"
curl -s "$BASE/api/reconciliation/diffs" -H "X-API-Key: $KEY"
# 处理差异（T30）
curl -s -X POST $BASE/api/reconciliation/diffs/<id>/resolve -H "Content-Type: application/json" -H "X-API-Key: $KEY" \
  -d '{"confirmed":true,"handler":"admin"}'

# 6. 对账问答（自然语言，LLM 不可用时降级为确定性汇总）
curl -s -X POST localhost:8083/api/agent/reconciliation/query -H "Content-Type: application/json" -H "X-API-Key: $KEY" \
  -d '{"question":"今天对账有什么差异？"}'
```

## 核心设计一页纸

- **TCC 三段**：Try 冻结（DEBIT 真冻结/CREDIT 占位）→ 风控 → Confirm 真实挪账/Cancel 解冻；
  幂等（freeze 状态机 + uk_tx_account 唯一索引 + Redis + uk_tx_no）、空悬挂（REDO 标记）、
  补偿（CompensationTask + ShedLock，CONFIRM_FAILED 幂等重试并补写流水）。
- **状态机（T18）**：所有推进"先条件 UPDATE 抢状态（DB 原子 CAS）、再做资金动作"；
  PROCESSING→TRYING→PENDING_REVIEW→CONFIRM_FAILED→CONFIRMED 等流转见 `common` 的 `TransactionStatus`。
- **MQ（T7/T19）**：RocketMQ 事务消息保证"落库+发消息"原子；消费异常分类（毒消息 ACK、
  瞬时异常重试→死信）；同笔交易以 txNo 为 key，配合状态机原子抢占保证并发安全。
- **风控双引擎**：规则引擎本地 <10ms 秒过 99% 交易；命中才交 RiskAgent（DeepSeek）深度分析；
  LLM 熔断/超时降级（黑名单与高分强制 BLOCK 兜底）；工具失败不伪装成事实（T24）。
- **对账（T22/T28/T30）**：单边口径比对、同日重跑幂等、差异处理出口（resolve）、每日 01:05 自动对账。

## 常见问题

- **transfer 报"消息发送异常"**：RocketMQ 未启动（本地需先起 namesrv+broker，默认 9876）。
- **401**：设置了 `SECURITY_API_KEY` 但请求未带 `X-API-Key` 头。
- **风控一直走降级**：未配置 `DEEPSEEK_API_KEY`（不影响主链路，风控按配置降级）。
- **Git Bash 构建报错**：Windows 下必须用 `mvn.cmd`（`mvn` sh 脚本路径转换问题）。

## 文档索引(2026-08-22 已合并去重 + 新增初学者教材)

| 文档 | 定位 |
|---|---|
| **项目学习指南(初学者版).md** | **零分布式经验入门教材**:概念铺垫→逐文件逐行精讲→面试问答+自测(约 2500 行,3 天/2 周/4 周三种路线) |
| **函数级执行流程图解.md** | 函数视角时序:服务启动流程+转账五阶段全链路(Mermaid 时序/分支图+ASCII+关键函数索引) |
| 项目详解与学习指南.md | 入门后进阶:全景、数据模型、TCC 要点、面试问答、学习路径 |
| 转账流程逐行解析.md | 主链路逐行级:调用链/双状态机/五道防线/补偿/成功案例表 |
| 风控体系详细梳理.md | 风控双引擎深挖:规则/AI/降级矩阵/逐函数速查/面试话术 |
| 技术专题解析.md | MQ 事务消息 / Resilience4j / Spring Boot 注解速查 三章合一 |
| 第一轮优化记录(T1-T15).md | 第一轮优化方案与实录归档 |
| 优化任务书v2.0.md | 第二轮(T16-T33)任务书与实施基准 |
| 项目交付说明书_AI可读版.md | 交接总册(架构/接口/缺陷清单,含修复标注) |
