# 分布式账户交易系统 — 项目交付说明书（AI 可读版）

> **用途说明**：本文档用于把项目完整移交/交接给另一个 AI（或新接手的人类工程师）。
> 文档**自包含**——即不依赖阅读任何源代码、不依赖本项目其他 md 文件即可理解系统全貌。
> 文中所有行为描述均基于源码事实（已逐文件核对），并明确区分「已实现」「演示化取舍」「已知缺陷」。
> 若你（接收方 AI）要基于本项目做分析、二开、压测或面试作答，请优先信任本文「核心实现」与「已知缺陷」两章，遇到冲突以代码为准（本文已标注关键类/方法名，便于回溯）。

---

## 0. 一页速览（给接收方 AI 的心智模型）

- **它是什么**：一个演示级（面试作品级）的**分布式账户跨行转账系统**，核心目标是手写并讲清 **TCC 分布式事务**，并叠加上 **RocketMQ 事务消息异步解耦 + 规则引擎/AI 双层风控 + 补偿兜底 + 对账 + 可观测性**。
- **几个服务**：`account-service`(8081，资金真相源)、`transaction-service`(8082，唯一编排方)、`ai-service`(8083，风控/对账 AI Agent)；`common` 为共享 DTO 模块。
- **三句正确性保证**：余额守恒靠 **TCC 三阶段 + 操作幂等 + 空悬挂处理 + 补偿任务**；不丢消息靠 **RocketMQ 事务消息（半消息）**；风控不可用时**不静默放行**（默认转人工/拦截）。
- **最重要的诚实边界**：这是**校招/实习面试级作品**，工程完整度高但「演示化取舍」明显（见第 6 章）。讲清取舍比假装完美更重要。

---

## 1. 项目概述与目标

### 1.1 定位与目标
| 项 | 内容 |
|---|---|
| 业务域 | 银行/支付类：账户管理 + 跨账户转账 + 风控 + 对账 |
| 核心技术命题 | 手写 **TCC（Try-Confirm-Cancel）** 分布式事务，解决跨服务转账的**余额一致性** |
| 工程目标 | 在 TCC 之上补齐生产可用性所需能力：异步解耦、风控降级、中间态补偿、对账、监控 |
| 当前阶段 | 全部 15 项优化（T1–T15，分 M1 稳定可靠 / M2 异步高可用 / M3 工程化治理三里程碑）已完成并通过 `mvn clean compile` |
| 当前阶段（2026-08-22 更新） | **T16–T33 第二轮优化已于 2026-08-22 实施完毕**（资金正确性/风控有效性/可观测/对账/部署，详见《优化任务书v2.0.md》）：T16–T30、T32、T33 全部落地并通过编译与 26 个单元测试。其中 **T31 测试体系仅完成存量测试修复**（26 个单测全绿；Testcontainers/并发竞态用例/链路级 BalanceConsistencyTest 未落地）。**项目仍非 git 仓库**（`ci.yml` 已备，`git init` 后生效） |
| 版本 | `1.0.0-SNAPSHOT` |

### 1.2 明确的目标与非目标
- **目标**：作为可讲解、可演示、可压测（受硬件限制）的**学习/面试项目**，验证对分布式事务、消息队列、容错、可观测性的理解。
- **非目标（不要误读）**：
  - 不是生产系统（无真实压测数据、无注册中心真实接入、无真实支付/清算外部系统）。
  - 不声称「高并发/千万级 QPS/生产环境」（简历红线，见第 6 章）。
  - AI 不是自主规划 Agent（见 D5）。

---

## 2. 技术栈与运行环境

| 类别 | 选型 | 说明 |
|---|---|---|
| 语言 | Java 17 | |
| 框架 | Spring Boot 3.2.5 | Jakarta 命名空间（jakarta.*） |
| ORM | MyBatis-Plus 3.5.5 | 乐观锁插件 `@Version` 已配；逻辑删除在 account-service 启用 |
| 数据库 | MySQL 8.0 | 三库：`account_db` / `transaction_db` / `reconciliation_db` |
| 缓存/幂等 | Redis 7 | 入口幂等键 `tx:{txNo}`、风控决策缓存 `riskDecision:*` |
| 消息队列 | RocketMQ 4.9.7 | 主题：`transfer-commands`、`risk-assess-commands`、`risk-result-commands` |
| 分布式锁 | ShedLock | 补偿任务多实例互斥（`shedlock` 表） |
| 容错 | Resilience4j | `accountTry`/`accountConfirm`/`riskService` 熔断、`accountConfirm` 重试；ai-service `deepseek` 熔断（T26，2026-08-22 更新） |
| AI | 自研 LLM 客户端（**未用 Spring AI**） | 兼容 OpenAI 协议，默认 DeepSeek；未配 Key 时走规则降级 |
| 可观测 | Actuator + Prometheus + Zipkin + Micrometer | T9 埋点；T29（2026-08-22 更新）后**三服务**均有 actuator+prometheus，Grafana 看板/5 条告警规则/RocketMQ Dashboard 已配 |
| 治理（默认关） | Nacos 2023.0.1.0（注册/配置）、Jasypt（DB 密码加密）、Spring Security | 默认 disabled / 放行 |
| 构建 | Maven 多模块 | `common` + 3 服务 |
| 部署 | docker-compose 一键起（含可观测扩展 compose） | 见 `docker-compose.yml` |

---

## 3. 系统架构

### 3.1 模块划分与职责

| 模块 | 端口 | 职责 | 关键类 |
|---|---|---|---|
| **common** | — | 共享 DTO（`TransferRequest`/`TryRequest`/`TryResult`/`ConfirmRequest`/`CancelRequest`/`RiskAssess*`/`RiskResultCommand`/`ApiResult` 等）、`SnowflakeIdGenerator` | `com.bank.common.*` |
| **account-service** | 8081 | **资金真相源**：账户 CRUD、余额/冻结金额维护、TCC 三阶段（tryFreeze/confirm/cancel）的**本地事务实现**、冻结记录清理 | `AccountServiceImpl`、`AccountController`、`FreezeCleanTask` |
| **transaction-service** | 8082 | **唯一编排方**：转账受理（异步+幂等+事务消息）、规则引擎前置、TCC 全流程编排、RocketMQ 监听/消费、补偿定时任务、对账服务、人工审核、可观测/容错配置 | `TransactionServiceImpl`、`TransferTransactionListener`、`TransferConsumer`、`RiskResultConsumer`、`CompensationTask`、`ReconciliationService`、`RuleEngine`、`AccountClient`、`RiskClient` |
| **ai-service** | 8083 | **AI 层**：风控 Agent（规则引擎 flags → 工具取数 → LLM 下结论）、对账 Agent（自然语言问答）、LLM 客户端、决策缓存 | `RiskAgent`、`ReconAgent`、`RiskAssessConsumer`、`DeepSeekClient`、`AgentController` |

> 关键事实：**`client` 包只存在于 transaction-service**。它是唯一对外发起 HTTP/RPC 调用的服务。`AccountClient`（薄，仅熔断）与 `RiskClient`（厚，熔断+降级）把出站调用全部收口。

### 3.2 依赖关系图（ASCII）

```
                         HTTP/JSON (transfer 请求)
   调用方/压测 ──────────────────────────────────────► transaction-service (8082)
                                                       │   │
                          ┌────────────────────────────┘   │ RocketMQ
                          │  HTTP (账户 TCC)                 │  transfer-commands
                          ▼                                  │  risk-assess-commands
                  account-service (8081)                     ▼
                  (余额/冻结 真相源)                  ai-service (8083)
                                                       (风控Agent/对账Agent/LLM)
                          ▲                                  │
                          │  HTTP (查账户/账龄)               │ RocketMQ
                          └────────────────── transaction-service ◄── risk-result-commands

   公共依赖（所有服务）：
     MySQL  ── account_db / transaction_db / reconciliation_db
     Redis  ── 入口幂等键 tx:{txNo}、风控决策缓存
     RocketMQ ── namesrv + broker（3 个 topic）
     可选：Nacos(默认关) / Prometheus+Zipkin(默认关)
```

依赖方向：**transaction-service → account-service**（同步 HTTP TCC）、**transaction-service → ai-service**（同步 RisClient 降级路径 + 异步 MQ）、**ai-service → transaction-service**（查账龄/历史工具）。注意存在 `transaction-service ↔ ai-service` 的双向调用（同步降级路径 + 异步回写路径）。

### 3.3 对外接口清单（HTTP/JSON）

**account-service** `base=/api/accounts`
| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/` | 开户（自动雪花生成 accountNo） |
| GET | `/{accountNo}` | 查账户（余额/冻结金额） |
| POST | `/{accountNo}/try` | TCC Try：冻结（DEBIT 冻结金额，CREDIT 仅记录） |
| POST | `/{accountNo}/confirm` | TCC Confirm：扣/加余额 |
| POST | `/{accountNo}/cancel` | TCC Cancel：释放冻结（含空悬挂处理） |

**transaction-service** `base=/api/transactions`
| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/transfer` | 发起转账（**异步受理**，立即返回 txNo） |
| GET | `/{txNo}` | 交易状态查询（T21，2026-08-22 更新：异步受理闭环；返回 status/failReason/riskResult/时间，DB 为准） |
| POST | `/{txNo}/review` | 人工审核（通过 Confirm / 拒绝 Cancel） |
| GET | `/history?accountNo&hours&page&size` | 账户近 N 小时流水（供 AI 风控工具；T21 已加 `page/size` 分页） |
| GET | `/account-age?accountNo` | 账户账龄天数（供 AI 风控工具） |
| （ReconciliationController） | `/api/reconciliation/*` | 触发/查询对账差异：`POST /run`、`GET /diffs?date`、`GET /diffs/{id}`、**`POST /diffs/{id}/resolve`**（T30，2026-08-22 更新：差异确认/忽略，入参 action+handler，写 `daily_diff.status/handler/handle_time`） |

**ai-service** `base=/api/agent`
| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/risk/assess` | 风控评估（规则引擎 flags 已由上游传入 → LLM 综合 → PASS/MANUAL_REVIEW/BLOCK） |
| POST | `/reconciliation/query` | 对账自然语言问答 |

> 说明：`/api/agent/risk/assess` 既被 `RiskClient` 同步调用（降级路径），也被 `RiskAssessConsumer` 经 MQ 异步调用（主路径）。两条路径**降级方向不一致**（见 D7）。
>
> **鉴权（2026-08-22 更新，T23）**：三服务的 `/api/*` 请求均要求携带请求头 **`X-API-Key`**（`common` 模块 `ApiKeyFilter` 以 Servlet Filter 方式注册，无 Spring Security 依赖）；密钥经 `security.api-key` 配置 / `SECURITY_API_KEY` 环境变量注入，docker-compose 三服务共用同一密钥。**`security.api-key` 为空时鉴权不启用**（保留本地零依赖演示模式，启动时打告警日志）。actuator / swagger 不在 `/api/*` 前缀下，不在过滤器管辖内。

### 3.4 数据模型（关键表与索引）

**account_db**（2026-08-22 更新：T16/T28 索引已落地）
- `account`：主键 id；`uk_account_no (account_no)`（**唯一**）；`balance`/`frozen_amount`/`status`/`version`（乐观锁，当前未被 TCC 真正使用，见 D2）。
- `account_freeze`：冻结记录真相源；`uk_tx_account (tx_no, account_no)`（**UNIQUE，T16 落地**，并发双冻结最后一道防线，`tryFreeze` 捕获 `DuplicateKeyException` 视为幂等命中）；`type`(DEBIT/CREDIT/REDO)、`status`(FROZEN/CONFIRMED/CANCELLED/REDO)、`amount`；`idx_status_create (status, create_time)`（T28，冻结清理任务索引）。

**transaction_db**（2026-08-22 更新：T17/T21/T27/T28 已落地）
- `transaction`：交易主表；`uk_tx_no (tx_no)`（**UNIQUE，T17 落地**，配合监听器捕获冲突视为幂等命中）；`status`、`risk_result`(JSON)、`compensation_count`、`version`、时间字段；**新增列**：`fail_reason`（T21，失败/拦截原因落库）、`risk_sent_time`（T27，异步风控发送时间=超时判定锚点，不再被无关更新重置）、`risk_flags`（T27，规则命中标记，超时重发评估时还原）；`idx_status_update (status, update_time)`（T28，补偿扫描索引）。
- `transaction_log`：交易流水（DEBIT 负/ CREDIT 正）；`uk_tx_no_type (tx_no, type)`（**UNIQUE，T17**，重复消费不产生重复分录，insert 捕获冲突幂等跳过）、`idx_create_time`（T28，对账按日扫描索引）。
- `shedlock`：ShedLock 分布式锁表。

**reconciliation_db**（2026-08-22 更新：T30 已落地）
- `daily_diff`：对账差异（`recon_date`、`tx_no`、`diff_type`=LONG/SHORT/AMOUNT、`local_amount`、`external_amount`）；**新增列**：`status`(PENDING/CONFIRMED/IGNORED)、`handler`、`handle_time`（T30，差异处理出口）；`uk_recon_tx (recon_date, tx_no)`（**UNIQUE**，同日重跑幂等）。

---

## 4. 核心功能与关键实现

### 4.1 转账受理（异步 + 幂等 + 事务消息）
入口：`TransactionServiceImpl.transfer()`
1. 参数校验（金额>0、不能自转）。
2. **入口幂等**：`Redis SET NX EX 24h` 键 `tx:{txNo}`；重复提交直接抛「重复交易请求」且**不删 key**（防重放）。
3. **DB 兜底幂等**：Redis 键 24h 过期后同 txNo 可能被重提，故再查 `transaction` 表，已存在则删 key 并报「交易已存在」。
4. 发送 **RocketMQ 事务消息（半消息）** `transfer-commands`（**以 txNo 为消息 KEYS，T19**），立即返回 `txNo`。**本地事务（落库 PROCESSING）由 `TransferTransactionListener` 在 broker 回调中执行**，保证「落库 + 发消息」原子性；监听器捕获 `uk_tx_no` 唯一约束冲突（T17）视为幂等命中返回 COMMIT；ROLLBACK 前打 error 日志 + `transfer.halfmsg.rollback` 指标（T20）。
5. **检查事务消息回执（T20，2026-08-22 更新）**：`sendMessageInTransaction` 在本地事务 ROLLBACK 时**不抛异常**，`transfer()` 必须显式检查 `TransactionSendResult.getLocalTransactionState()`——发现 ROLLBACK 即删除 Redis 幂等键并抛业务异常，消灭「拿到受理号但交易凭空消失、同 txNo 重试被 409」的静默路径。
> 关键设计：受理与执行解耦——`transfer()` 不阻塞等 TCC，秒级接入、削峰。

### 4.2 TCC 三阶段（`account-service`，资金真相源）
实现：`AccountServiceImpl.tryFreeze / confirm / cancel`，每个方法 `@Transactional`，并用 `selectForUpdate` 行锁（非乐观锁，见 D2）。

- **Try（tryFreeze）**：先 `selectByTxAndAccount` 判重——已存在则 `alreadyProcessed` 或空悬挂 `REDO` 早退；否则 `selectForUpdate` 账户，校验可用余额（`balance - frozenAmount ≥ freezeAmount`，仅 DEBIT 冻结），加 `frozenAmount`，插 `account_freeze(FROZEN)`。
- **Confirm（confirm）**：查 freeze；`CONFIRMED` 早退；`CANCELLED` 抛异常（已取消不能确认）；`selectForUpdate` 账户：DEBIT 减 frozen+减 balance，CREDIT 加 balance；置 `CONFIRMED`。
- **Cancel（cancel）**：**空悬挂处理**——`freeze==null` 时插一条 `REDO` 墓碑（阻止迟到 Try 反杀成永久冻结）；已终态早退；`CONFIRMED` 抛异常（已确认不能取消）；DEBIT 减 frozenAmount；置 `CANCELLED`。

**TCC 不变量（面试/二开必记）**：
- `Try 可逆、Confirm 不可逆` → 编排层用**状态语义**区分「回滚 Cancel」与「重试 Confirm」（T18，2026-08-22 更新）：Confirm 开始前先条件 UPDATE 抢到 `CONFIRM_FAILED`（语义=Confirm 已开始，补偿任务只重试 Confirm 并补写流水），Confirm 中途失败**绝不走 Cancel**（否则半扣崩），停留 `CONFIRM_FAILED` 交补偿重试；Try/评估阶段的失败走无条件 Cancel 回滚（账户端幂等兜底）。（`TransactionServiceImpl.confirmAndFinish` / `claim`）

### 4.3 RocketMQ 事务消息（半消息）
- 生产者：`rocketMQTemplate.sendMessageInTransaction(...)`（`TransactionServiceImpl`），**以 txNo 作 KEYS header（T19）**。
- 监听器：`TransferTransactionListener`（`@RocketMQTransactionListener`，rocketmq-spring 2.3.x 注解已更名）——`executeLocalTransaction` 落库 PROCESSING 返回 COMMIT（**捕获 `uk_tx_no` 冲突视为幂等命中同样 COMMIT，T17**）；`checkLocalTransaction` 回查确认。COMMIT 后消息才投递给消费者。
- 消费者：`TransferConsumer` 监听 `transfer-commands`，调用 `executeTcc` 执行 TCC 全流程。**消费异常分类处理（T19，2026-08-22 更新）**：反序列化失败（毒消息）记日志后 ACK，不进重试循环；处理异常上抛交给 RocketMQ **原生重试，重试耗尽进死信 `%DLQ%{consumerGroup}`**（RocketMQ Dashboard 可查，堆积需人工治理）。刻意保留 `CONCURRENTLY` 未用 `ORDERLY`——orderly 失败会挂起整个队列原地重试、毒消息阻塞同队列全部交易；同笔并发安全由「txNo 作消息 key + T18 原子状态抢占」保证（见 D9 补注）。`RiskResultConsumer`（风控结果）同样实现。

### 4.4 双层风控（规则引擎前置 + AI 异步 + 安全降级）
编排：`TransactionServiceImpl.executeTcc` 内按风险分层：
1. **规则引擎前置**（本地 `<10ms`，`RuleEngine`，已迁到 transaction-service）：命中 `BLACKLIST` 或 `riskScore≥80` → 直接 `BLOCKED`（不 Try、不冻结）。规则：HIGH_AMOUNT(>5000)、BLACKLIST、HIGH_FREQ（T25 后为 Redis ZSet 滑动窗口，多实例一致）。
2. **低风险**（规则全空）→ 跳过 LLM，直接 Confirm。
3. **中风险** → 状态 `PENDING_REVIEW`，发 `risk-assess-commands` 给 ai-service **异步**评估（不阻塞 TCC 线程）；MQ 不可用时降级为同步 `RiskClient.assess`。
4. **异步回写**：`RiskAssessConsumer` → `RiskAgent.assess` → 发 `risk-result-commands` → `RiskResultConsumer` → `handleRiskResult` 按 PASS/BLOCK/MANUAL_REVIEW 推进终态。
- **AI 风控（`RiskAgent`）**：工具（`RiskTools`）预取事实（风险分/账龄/历史）→ 组装 prompt → LLM 输出 JSON → 解析校验。`@Tool` 仅为语义标注、无运行时派发（见 D5）。**降级安全护栏**：无论默认降级方向，命中黑名单或风险分≥80 一律强制 BLOCK。
- **降级方向不一致（重要）**：异步路径 `AiFailoverConfig.timeoutDecision=PASS`（LLM 超时放行）；同步/手动路径 `application.yml` 的 `ai.circuit-breaker.fallback-decision=MANUAL_REVIEW`（转人工）。同一「风控不可用」场景结论不同（见 D7）。

### 4.5 补偿定时任务（中间态兜底）
`CompensationTask`（每分钟，`@SchedulerLock` ShedLock 保证多实例单跑）：扫描超阈值（`delay-minutes=5`）的中间态并推进（T28：扫描走 `(status, update_time)` 复合索引 + 单轮 LIMIT 分页，不再全表扫描）：
- `PROCESSING`（问题1：try 已冻结但状态未推进的 crash 窗口）→ 无条件 Cancel 双账户 → `CANCELLED`。
- `TRYING` → 无条件 Cancel 双账户 → `CANCELLED`（消除「探测后跳过 cancel」与迟到 Try 的竞态，靠 account cancel 幂等/REDO 兜底）。
- `CONFIRM_FAILED` → 重试 Confirm 双账户 → `CONFIRMED`。
- `PENDING_REVIEW` 且 `riskResult IS NULL`（LLM 未回写）→ **（T27，2026-08-22 更新）超时锚点改为 `risk_sent_time` 独立字段（不再被无关 update_time 更新重置窗口）；首次超时不再一刀切取消——先重发一次风控评估命令（从 `risk_flags` 还原原始 flags、刷新 `risk_sent_time`），下一窗口仍无结果才自动 Cancel + 告警**，慢 LLM 的合法交易不再被 5min 假杀。
- `PENDING_REVIEW` 且 `riskResult` 非空（人工超时，24h）→ 自动 Cancel 解冻 + 告警。
- **重试上限**：`compensation_count` 超 `max-retries=10` → `COMPENSATION_EXHAUSTED` 告警态，不再自动补偿（防无限重试；T29 后有 `compensation.exhausted` 指标与告警规则）。
- **并发安全（T18，2026-08-22 更新）**：状态推进主力改为**条件 UPDATE 原子抢占（数据库 CAS）**——`UPDATE transaction SET status=目标 WHERE id=? AND status=期望前驱`，affected=0 即并发失败方直接退出；`@Version` 乐观锁仍在部分路径使用。消费者/人工审核/风控回写/补偿任务四类推进方在同一笔交易上因此天然互斥。

### 4.6 对账（T30 完善，2026-08-22 更新）
`ReconciliationService`：拉本地 `transaction_log`（**单边口径：按 txNo 取 DEBIT 出金流水的绝对金额**，T30 修正——原「净额汇总」DEBIT+CREDIT 相加恒为 0，与外部单边金额口径不匹配，接真实源后必全量误报 AMOUNT）↔ `ExternalTransactionSource.fetchExternalTransactions`（**默认 mock**，可切 file/自定义 API，T8 抽象；file 源已支持按日期路由 `externals-{yyyy-MM-dd}.csv`）→ 比对 → 差异批量 `insertBatch`（按 500 分片，T28）写 `daily_diff`（LONG/SHORT/AMOUNT）。**幂等重跑**：同日重跑先 `DELETE WHERE recon_date=?` 再插入，`uk_recon_tx` 唯一键兜底（T28/T30）。**每日自动对账**：`ReconciliationScheduler` 每天 01:05 跑前一日（`@SchedulerLock` 防多实例重复，`reconciliation.auto-enabled` 可关，T30）。**差异出口**：`POST /api/reconciliation/diffs/{id}/resolve` 确认/忽略，写 `status/handler/handle_time`（T30）。跨库事务 bug 已修（T22）：去方法级 `@Transactional`，拆「读流水汇总」「差异批量写」两段——原先 dynamic-datasource 在同一事务内 `@DS` 切换失效，差异落库必报 `daily_diff` 表不存在。`ReconAgent` 提供自然语言问答（LLM 不可用时降级为确定性汇总）。

### 4.7 可观测性（T9；T29 补齐，2026-08-22 更新）
- **三服务均有 actuator + prometheus**：`/actuator/prometheus` 在 account(8081)/transaction(8082)/ai(8083) 全部可访问（原 ai-service 连 actuator 依赖都没有、account 无 prometheus registry，均已补齐；ai-service 同时补了 `GlobalExceptionHandler`，异常不再 500 白页）。
- Micrometer 埋点：`transaction.transfer.duration`（Timer）、`transaction.risk.decision{decision}`、`transaction.transfer.failure`、`risk.circuit.breaker.open`、`risk.fallback.count`、`compensation.transactions{state}`、`compensation.exhausted`（T19/T29）、`transfer.halfmsg.rollback`（T20）、`risk.tool.degrade`（T24）、`llm.calls` / `llm.tokens{type}`（T26）。
- **Grafana 看板已配**（`docker-compose.monitoring.yml`：Grafana 3000，admin/admin，provisioning 数据源 + `docker/grafana/dashboards/das-overview.json` 总览看板自动装配）。
- **告警规则已配**：`docker/prometheus/alertrules.yml` 共 **5 条**——①`TransferHalfMessageRollback`（半消息回滚>0，critical）②`CompensationExhausted`（补偿超限，critical）③`RiskToolDegrade`（风控工具降级速率，warning）④`CompensationBacklog`（中间态积压，warning）⑤`ServiceDown`（任一抓取目标 down，critical）。
- **RocketMQ Dashboard 已配**（`docker-compose.monitoring.yml`，端口 8180）：查看消息堆积、死信 `%DLQ%*`、事务回查状态。
- Zipkin 全量采样（transaction-service，默认 1.0，监控叠层启用时上报）。

### 4.8 容错（Resilience4j）
- `AccountClient`：`tryFreeze` 仅 `@CircuitBreaker(accountTry)`（非幂等冻结，**不重试**）；`confirm/cancel` `@Retry(accountConfirm)` + `@CircuitBreaker(accountConfirm)`（幂等，可重试+熔断）。
- `RiskClient.assess`：`@CircuitBreaker(riskService)` + `fallbackForAssess`（MANUAL_REVIEW 默认；熔断 OPEN 计数）。参数见 `application.yml` resilience4j 段（失败率 50%、慢调用 2s、OPEN 10s/30s、HALF_OPEN 探测 3 次）。
- **`DeepSeekClient.chat`（ai-service，T26，2026-08-22 更新）**：`@CircuitBreaker(name="deepseek")`——失败率 50%、慢调用阈值 30s（与专用 `llmRestTemplate` 读超时对齐）、OPEN 冷却 60s、半开探测 2；无 fallbackMethod，异常上抛由 `RiskAgent` 降级策略接住。**刻意不加 `@Retry`**：对已超时的 LLM 生成请求盲目重试只会翻倍延迟与费用。ai-service 已引入 `resilience4j-spring-boot3:2.1.0` + `spring-boot-starter-aop`。

### 4.9 其他工程化治理（默认关/轻量）
- **Nacos**（T11）：注册/配置中心代码已接，yml 默认 `enabled:false`（本地无 Nacos 也能起）。
- **Jasypt**（T12）：DB 密码可加密，密钥经 `JASYPT_PASSWORD` 注入；Spring Security 默认放行。
- **入参校验**（T13）：Jakarta `@Valid`/`@NotBlank`（`TransferRequest`/`ReviewRequest`）。
- **雪花 ID**（T14）：`SnowflakeIdGenerator`；`worker-id`/`datacenter-id` 默认均为 1，**多实例须改不同值防碰撞**（见 D12）。

### 4.10 关键状态机
**transaction.status**（T18 后推进一律「先条件 UPDATE 抢状态（CAS），抢到再做资金动作」，2026-08-22 更新）：
`PROCESSING → TRYING → CONFIRM_FAILED → CONFIRMED`（成功链路；Confirm 前先抢 CONFIRM_FAILED）
`PROCESSING/TRYING → CANCELLED`（补偿/失败回滚）
`TRYING → CONFIRM_FAILED → CONFIRMED`（补偿重试）
`→ PENDING_REVIEW → {CONFIRMED | CANCELLED | BLOCKED}`（PASS/BLOCK/MANUAL_REVIEW 或人工审核；T18 统一 BLOCK 终态为 BLOCKED）
`→ BLOCKED`（规则/风控拦截，不做资金动作）
`任意中间态 → COMPENSATION_EXHAUSTED`（补偿超上限）

**account_freeze.status**：`FROZEN → CONFIRMED`（Confirm）｜ `FROZEN → CANCELLED`（Cancel）｜ `null → REDO`（空悬挂墓碑）｜ 终态早退/非法态抛异常。

---

## 5. 已知缺陷与技术债（给接收方 AI / 接手者的诚实清单）

> 以下均经源码核实。严重度：高=影响资金正确性或一致性；中=多实例/生产化失效或安全隐患；低=演示性/测试局限。
> **（2026-08-22 更新）**逐条标注了第二轮优化（T16–T33）后的状态：已修复 / 基本修复 / 部分修复 / 仍存在。

### 高
- **D1 幂等无 DB 唯一约束 —— ✅ 已修复（T16/T17，2026-08-22）**
  - 原问题：`transaction.tx_no` 仅普通索引；`account_freeze (tx_no, account_no)` 仅普通索引，并发双 try 可重复冻结。
  - 现状：`account_freeze.uk_tx_account`、`transaction.uk_tx_no`、`transaction_log.uk_tx_no_type` **均已改为 UNIQUE 并落地**（init.sql 与 docker/mysql/init 三库脚本同步）；`tryFreeze` 幂等查询移入 `selectForUpdate` 锁内 + 捕获 `DuplicateKeyException` 视为幂等命中（三层防线）；监听器落库捕获 `uk_tx_no` 冲突返回 COMMIT；`writeTransactionLogs` 捕获冲突幂等跳过。DB 已成为最终真相源。

### 中
- **D2 乐观锁未真正生效 —— ⚠️ 仍存在（表述已随 T18 更新）**：`account.version` 字段已建+插件已配，但 account 侧 TCC 全程仍用 `selectForUpdate` 悲观锁（设计选择，资金行锁最直接）。transaction 侧 T18 后状态推进主力是**条件 UPDATE CAS**（不依赖乐观锁字段），`@Version` 仅在部分路径使用。正确性有悲观锁/条件 UPDATE 兜底，但对外宣称「乐观锁」仍需澄清口径。
- **D3 规则引擎高频统计非分布式 —— ✅ 已修复（T25，2026-08-22）**：高频统计已抽象为 `FrequencyCounter` 接口，默认实现 `RedisFrequencyCounter`（Redis ZSet 滑动窗口：`ZREMRANGEBYSCORE` 清窗 → `ZADD` 记录 → `ZCARD` 计数，key=`freq:{accountNo}` 带 TTL），线程安全、多实例共享计数、内存有界；保留 `InMemoryFrequencyCounter` 为 `memory` 模式（`rule.frequency-counter: redis|memory` 切换，Redis 不可用可降级）。
- **D4 黑名单非全局 —— ⚠️ 仍存在**：黑名单在 `transaction-service` 与 `ai-service` 的 yml 各写一份静态 List，仅风控层查、写死、多实例各一份；`account-service` 动钱层**不硬校验**。真全局应共享存储 + 动钱层拦截。
- **D5 AI 不是自主 Agent —— ⚠️ 仍存在**：`@Tool`/`@ToolParam` 运行时无任何代码读取，无 ReAct 工具循环；`RiskAgent` 是 Java 硬编码顺序调用 `riskTools` 三个方法后把事实塞进 prompt 让 LLM 下结论（「工具增强的事实推理」）。**不要宣称 ReAct/自主规划**。
- **D6 AI 事实源基本空 —— 🟡 部分修复（T24，2026-08-22）**：工具层（`RiskTools`）失败不再返回空列表/0 伪装成事实——失败改为抛异常（Spring Cache 不缓存异常结果），`RiskAgent` 在 prompt 中注入「历史/账龄暂不可用（数据降级）」声明并打 `risk.tool.degrade` 指标（有告警规则）。但下游数据源本身仍是演示级，LLM 可用事实仍有限。
- **D7 风控降级方向不一致 —— ⚠️ 仍存在**：异步路径 LLM 超时→`PASS`（放行，`AiFailoverConfig.timeoutDecision=PASS`）；同步/手动路径风控不可用→`MANUAL_REVIEW`（转人工，`application.yml ai.circuit-breaker.fallback-decision=MANUAL_REVIEW`）。同一「风控不可用」场景，走 MQ 与走同步会得到不同结论，存在一致性/安全争议。（缓解项：T26 后仅缓存 LLM 正常返回的决策、降级结果不缓存；T27 超时先重发一次评估再取消。）
- **D8 余额守恒验证用内存 mock —— ⚠️ 仍存在**：`InMemoryAccountClient` 内存 mock 验证逻辑正确，**非真实跨服务高并发链路**；无真实压测数据。链路级 `BalanceConsistencyTest` 在 T31 中**未落地**（仅修复存量单测）。
- **D9 消费失败无 DLQ 兜底 —— ✅ 已按调整方案修复（T19，2026-08-22）**：按「**保留 CONCURRENTLY + 毒消息（反序列化失败）记日志 ACK + 处理异常上抛走 RocketMQ 原生重试→死信 `%DLQ%{consumerGroup}`**」实现（未采用任务书原案的 ORDERLY——其失败会挂起整个队列原地重试，毒消息将阻塞同队列全部交易；同笔并发安全由 txNo 消息 key + T18 原子状态抢占保证）。死信可在 RocketMQ Dashboard 查看，但堆积告警与一键重放未做（人工治理）。
- **D10 补偿任务全表扫描 —— ✅ 已修复（T28，2026-08-22）**：`transaction(status,update_time)`、`transaction_log(create_time)`、`account_freeze(status,create_time)` 复合索引均已建；补偿扫描加单轮 LIMIT（`compensation.batch-size=200`）分页，多轮消化；`FreezeCleanTask` 按 id 分批删除并补 `@SchedulerLock`；对账 `insertBatch` 按 500 分片。
- **D11 补偿计数语义偏差 —— ⚠️ 仍存在**：`CONFIRM_FAILED` 补偿重试 `confirm` 时，若 `account_freeze` 已是 `CANCELLED`，`AccountServiceImpl.confirm` 抛 `IllegalStateException` → 被补偿捕获并 `incrementCompensationCount`；但资金已正确解冻，仅计数偏差（不影响资金，但告警噪声）。
- **D12 雪花 workerId 默认碰撞 —— 🟡 基本修复（T33，2026-08-22）**：`worker-id`/`datacenter-id` 已改为 `${WORKER_ID:1}`/`${DATACENTER_ID:1}` 环境变量占位，compose 可按实例注入不同值；account 开户也改注入 Bean（与 T14 对齐）。默认值仍为 1，多实例部署**仍须显式配置**不同值。
- **D13 无注册中心/负载均衡 —— ⚠️ 仍存在**：Nacos 默认关，服务间裸 HTTP（URL 配死），`AccountClient`/`RiskClient` 指向单一地址；多实例下无客户端负载均衡。
- **D15 对账外部源为 mock —— 🟡 部分修复（T30，2026-08-22）**：比较口径已修正（本地 DEBIT 单边 vs 外部单边，接真实源不再全量误报 AMOUNT）；差异已有处理出口（`daily_diff.status/handler/handle_time` + `POST /api/reconciliation/diffs/{id}/resolve`）；已有每日自动对账（`ReconciliationScheduler`，ShedLock 锁 + 同日幂等重跑 + `uk_recon_tx` 唯一键）。**默认源仍是 mock**（`reconciliation.source: mock`），未接真实支付/清算系统——「演示对账」属性未变。

### 低
- **D14 安全演示级 —— ✅ 已修复（T23，2026-08-22）**：三服务 `/api/*` 已启用 **API Key 鉴权**（`X-API-Key` 请求头，`common` 的 `ApiKeyFilter` 以 Servlet Filter 注册；`security.api-key` 为空时不启用=本地演示模式）；`review`/`try/confirm/cancel`/`/api/agent/*` 等写接口不再匿名可调；actuator 端点收敛（probes 公开）。密钥经 `SECURITY_API_KEY` 环境变量注入，真实值存 `.env`（已 gitignore）。**仍属演示级方案**：共享静态密钥、无轮换/mTLS/网关，生产演进路径见《优化任务书v2.0.md》附录（勿直接上生产）。

---

## 6. 关键设计决策与不变量（快速建立心智模型）

1. **编排方唯一**：只有 `transaction-service` 知道 TCC 全流程；`account-service` 只提供幂等的 try/confirm/cancel 原语。
2. **幂等三防线（2026-08-22 更新）**：入口层（Redis `tx:{txNo}` SET NX）+ 操作层（`account_freeze` 状态机判重 + 锁内检查）+ **DB 唯一索引（`uk_tx_account`/`uk_tx_no`/`uk_tx_no_type`，T16/T17 已建）**。三者互补，DB 是最后一道不可绕过的防线。
3. **空悬挂（anti-suspension）**：Cancel 先到且 `freeze==null` → 插 `REDO` 墓碑，挡住迟到 Try；Try 成功但响应超时丢失 → FROZEN 永久悬挂，由补偿任务（`PROCESSING/TRYING` 段无条件 Cancel）与对账兜底。
4. **Confirm 不可逆不变量**：状态语义区分「回滚 Cancel」与「重试 Confirm」（T18：Confirm 开始前先条件 UPDATE 抢到 `CONFIRM_FAILED`），Confirm 失败绝不 Cancel。
5. **不丢消息**：RocketMQ 半消息 + 本地事务落库 PROCESSING 原子；消费失败不丢（T19，2026-08-22 更新：处理异常上抛走 RocketMQ 原生重试→死信 `%DLQ%`，交易留中间态由补偿兜底；毒消息记日志 ACK）。
6. **风控不可用不裸奔**：默认转人工/拦截（MANUAL_REVIEW/BLOCK），黑名单/高分强制 BLOCK。

---

## 7. 给接收方 AI 的注意事项（必读）

- 若要**讲解/二开**本项目：**优先信任第 4 章（实现）与第 5 章（缺陷）**；第 1–3 章用于建立整体认知。
- 不要向用户宣称：千万级 QPS、生产压测、AI 自主 ReAct、微服务治理/Nacos 真实接入、乐观锁全程生效——这些与代码事实不符（见 D2/D5/D8/D13 及简历红线）。（2026-08-22 更新：D1 已修复，**可以**讲「DB 唯一索引兜底幂等」。）
- 若要做**压测**：注意本机 16GB 单条内存 + D 盘为 USB 外接 NVMe SSD 的硬件限制；并发双 Try / 重复消费不再重复冻结（D1/D17 已修复），重点验证项转为「状态抢占竞态（T18 条件 UPDATE）」与「MQ 重试→DLQ 链路（T19）」。
- 若要做**二开改进**（2026-08-22 更新，D1/D3/D10/D14 已修复后性价比排序）：性价比最高的依次是——① T31 补齐测试体系（Testcontainers/并发竞态用例/链路级 BalanceConsistencyTest，当前仅有存量 26 个单测）；② 统一风控降级方向（D7）、全局黑名单（D4）；③ 死信堆积告警与一键重放（D9 余项）；④ `git init` 启用已备好的 CI（ci.yml）；⑤ 对账接真实外部源（D15 余项）。

---
*本文档由项目源码逐文件核对生成（account-service / transaction-service / ai-service / common 四大模块 + SQL + yml），覆盖架构、模块依赖、核心实现、已知缺陷，可直接作为第三方 AI 的上下文输入。*
