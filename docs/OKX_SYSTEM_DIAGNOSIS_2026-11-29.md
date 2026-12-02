# OKX 永续合约自动交易系统诊断分析报告

> **审计日期**：2026-11-29  
> **审计范围**：`/home/yang/code/myapp/OKX` 全仓只读代码诊断（未修改任何业务代码）  
> **核心目标**：定位「分析延迟高、信号滞后」与「评分频繁不足、筛不出可交易币种」的根因，并给出面向秒级实时（~1s 下单）的最小改动演进方案。

---

## 结论摘要

1. **延迟根因**：行情 100% 走同步 HTTP/1.1 REST 轮询（公共行情 WS `publicStatus()` 硬编码 `NOT_IMPLEMENTED`），全项目 9 个 `@Scheduled` 共享 Spring 默认 **1 线程**；单轮扫描 3 并发串行拉取 10~60 次 REST（含最多 50 页 1D ATH 分页），叠加 20s 同步 LLM 调用与多 Agent `.join()`，最坏端到端延迟达 **180s~240s**（主链路）乃至 **500s**（多 Agent 冷却），且仅用已收盘 5m K 线（天然滞后至收盘）。
2. **筛不出币主因（五重叠加漏斗）**：
   - 默认 `RULE_FIRST_AI_RANK` 在送入 AI 前强制过 `planDenyReasons`，其中 `min-volume-score=15`（原始分 ≥ 73）在数学上硬要求 `volumeRatio >= 1.2`，直接废掉信号层 `0.50/0.65` 放宽并淘汰 50%~70% 信号；
   - 规则回退层 `SmartEntryModeResolver` 要求价差 **≤ 3 bps** 且 **距 EMA20 ≤ 1.5%**，与强趋势突破天然矛盾；
   - `PlanExecutionRisk` 按 3 腿（1R/2R/TP）扣费 + 滑点 + 0.15% 资金费缓冲算加权净 RR（≥ 1.5），名义 2R 单子扣费后常跌破 1.1 被拒；
   - `MarketCapFilter` 硬拒 `STALE/UNAVAILABLE`（CoinGecko 20 RPM 一旦 429 即全灭）；
   - `application.yml:119-132` 缩进错误导致 `coingecko`/`derivatives` 配置全部静默失效，且 75s 扫描超时直接丢弃整轮结果。
3. **多 Agent 严重缺口**：`TradingAgentEntity` 无独立 TP/SL/最大持仓字段（全走全局配置），且编排器**未查现有持仓、未校验 `maxOpenPositions`、未接入 `AutoTradeBudgetService`**，跨轮次/跨 Agent 存在同币种 OKX 合仓与保护单相互覆盖风险。
4. **可观测性断点**：硬过滤淘汰原因直接丢弃、超 `topCandidateLimit(10)` 的已评分候选未入库、`AutoTradeService` 自建 `scanId` 导致与扫描批次断链，无法统计全量分数分位数与端到端漏斗。

---

## 一、整体架构

### 1.1 入口、模块划分与主循环/调度方式

- **Spring Boot 主入口**：`src/main/java/com/example/quant/QuantAssistantApplication.java:20-40` 启用 `@SpringBootApplication` 与 `@EnableScheduling`，注册 12 个 `@ConfigurationProperties`。
- **启动恢复与首扫**：
  - `src/main/java/com/example/quant/task/TradingStartupRecovery.java:46-52` 监听 `ApplicationReadyEvent`（`@Order(0)`）执行启动前检查与交易所对账；
  - `src/main/java/com/example/quant/task/ContractMarketScanTask.java:76-79` 监听 `ApplicationReadyEvent` 立即执行首轮扫描。
- **核心模块布局**（`src/main/java/com/example/quant/`）：
  - `task/`：定时扫描与恢复（`ContractMarketScanTask`、`AutoTradeRecoveryTask`、`TradingStartupRecovery`、`CounterfactualExitTask`）。
  - `crypto/`（含 `filter/`、`provider/`、`scan/`、`selection/`）：OKX REST/Private WS、宇宙硬过滤、第三方/OKX Provider 与 TTL 缓存、深度分析目标轮换分配、V1 信号分析与 V2 排序评分。
  - `agent/`（`execution/`、`selection/`、`gate/`、`entry/`、`budget/`、`exit/`、`lifecycle/`、`platform/`）：全局单主账号自动交易（`AutoTradeService`）与多用户多 Agent 平台（`TradingAgentOrchestrator`）。
  - `tradeplan/`、`risk/`、`order/`、`okxtrade/`、`account/`：交易计划编译（`CanonicalPlanCompiler`、`PlanExecutionRisk`）、风控（`ContractRiskService`、`DailyRiskService`）、确认下单与交易所网关。
- **调度方式（定时轮询为主，Private WS 仅辅以状态同步）**：全代码库共 **9 处 `@Scheduled` 任务**，核心任务包括：
  1. `ContractMarketScanTask.runHourly()`（`src/main/java/com/example/quant/task/ContractMarketScanTask.java:103-110`）：`fixedRate = 60s`（`quant.contract.scan-interval-seconds: 60`；多 Agent 内部另有默认 5 分钟冷却期），串联全市场扫描 → `AutoTradeService` → `TradingAgentOrchestrator`。
  2. `AutoTradeRecoveryTask.runScheduled()`（`src/main/java/com/example/quant/task/AutoTradeRecoveryTask.java:119-127`）：`fixedRate = 30s`，驱动订单同步、预算释放、`AutoTradeLifecycleService.runOnce()`（补挂 SL/TP、追踪止损、超时平仓）。
  3. `OkxWebSocketService.maintain()`（`src/main/java/com/example/quant/crypto/OkxWebSocketService.java:117-145`，`fixedDelay = 1s`）与 `UserPrivateWebSocketPool.maintainPool()`（`src/main/java/com/example/quant/crypto/UserPrivateWebSocketPool.java:109-137`，`fixedDelay = 2s`）：维护 Private WS 心跳/重连与每 30s 对账。
  4. 其余 5 个定时任务：反事实评估（300s）、AI 入场观察（60s）、历史候选结果对账（120s）、Telegram 通知派发（10s）、每日汇率刷新（cron `0 5 0 * * *`）。
- **关键架构隐患**：全项目未配置 `spring.task.scheduling.pool.size` 或 `SchedulingConfigurer`，Spring 默认 `TaskScheduler` 线程池大小为 **1**。长耗时扫描会直接饿死 Private WS 心跳（超 30s 触发 `PRIVATE_WS_STALE` 断连）与 30s 仓位止损/平仓轮询。

#### 端到端数据流

```mermaid
flowchart TD
    A["OKX REST Tickers/Instruments + CoinGecko MarketCap"] --> B["UniverseHardFilter (市值/价差/24h振幅)"]
    B --> C["OrderBookPrefilter (50档盘口, 4线程, 24req/2s)"]
    C --> D["DeepAnalysisTargetAllocator (默认30 / miren 12)"]
    D --> E["并发深度拉数 (3线程, 单币串行10~60次REST)"]
    E --> F["ContractSignalAnalyzer (V1 7因子+信号) -> V2SelectionScoreCalculator (排序) -> 截断Top10"]

    F --> G1["链路A: AutoTradeService (单主账号)"]
    F --> G2["链路B: TradingAgentOrchestrator (多Agent平台)"]

    G1 --> H1["AiContractSelectionService (RULE_FIRST_AI_RANK / LLM / 回退)"]
    H1 --> I1["PositionQuality -> Exposure -> AutoGate -> LiveMarketRefresh"]
    I1 --> J["ContractTradePlanBuilder (SmartEntry + TradeGate + Risk + PlanExecutionRisk + CanonicalPlanCompiler)"]

    G2 --> H2["按Agent门槛/白黑名单/方向筛Top3 -> BYOK LLM (+最多2次ToolCall)"]
    H2 --> I2["同轮币种排他锁 (无跨轮持仓校验) -> OKX密钥校验"]
    I2 --> J

    J --> K["PreConfirmRefresh (仅链路A) -> AutoTradeBudgetService (仅链路A) -> OrderConfirmService (DailyRisk)"]
    K --> L["OkxTradeAdapter.placeOrder (设杠杆 + POST /api/v5/trade/order 强制attachAlgoOrds止损)"]
    L --> M["AutoTradeRecoveryTask (每30s) + Private WS (orders/positions)"]
    M --> N["AutoTradeLifecycleService (补齐SL & TP1/TP2/TP3 -> ProfitProtectionEngine -> 横盘/60m亏平/180m超时平仓)"]
```

### 1.2 Agent 驱动模式与差异

系统采用**「规则筛选评分 + LLM 决策 + 确定性风控护栏」混合驱动架构**：

- **链路 A（`AutoTradeService` + `AiContractSelectionService`）**：配置策略 `RULE_FIRST_AI_RANK`（`application.yml:83`）。先由规则筛选与 V1/V2 评分产出候选，再调用全局 LLM（`application.yml:369-378`，默认 `kimi-k2.6` 或 TypeSafe `jev-latest`）选币/WAIT，LLM 失败可降级 `RULE_FALLBACK`；下游风控、仓位与下单完全确定性。
- **链路 B（`TradingAgentOrchestrator`）**：**强 LLM 驱动**（必须配置用户 BYOK API Key，缺失直接 `BLOCKED: LLM_PROFILE_MISSING`，无规则回退，`TradingAgentOrchestrator.java:233-240`），注入长期记忆（`AgentMemoryService`），支持最多 2 次只读 Tool Calling（`inspect_candidate_detail` / `inspect_symbol_history`）。
- **多 Agent 差异**：持久化在 `quant_trading_agent` 表（`TradingAgentEntity.java:16-101`），代码内置 4 套预设模板（`TradingAgentTemplate.java:5-88`）：

| 模板 | 预算 (USDT) | 最大持仓 | 最大杠杆 | 最低总分 | 最低排名分 | 单笔止损 | 日亏上限 | Prompt 偏好 |
|---|---:|---:|---:|---:|---:|---:|---:|---|
| `TREND_BALANCED` | 100 | 2 | 5x | 65 | 65 | 1.2% | 3.5% | RR ≥ 1.8，spread ≤ 5 bps |
| `BREAKOUT_AGGRESSIVE` | 150 | 3 | 8x | 60 | 62 | 1.5% | 4.5% | RR ≥ 1.6，量价齐升 + 正向 OI 放大 |
| `PULLBACK_CONSERVATIVE` | 80 | 1 | 3x | 72 | 70 | 1.0% | 2.5% | RR ≥ 2.0，spread ≤ 4 bps，严禁追高 |
| `CUSTOM` | 100 | 2 | 5x | 60 | 60 | 1.5% | 4.0% | 通用 Prompt |

其余独立配置：`runMode`（`PAPER`/`MANUAL_CONFIRM`/`AUTO`）、`llmProfileId`、`directionPreference`、`symbolWhitelist`/`symbolBlacklist`、`systemPrompt`、`toolCallingEnabled`、`evalIntervalMinutes`（默认 5 分钟）。

---

## 二、数据与延迟

### 2.1 行情来源、接口、频率与限流

- **公共行情 100% 走同步 HTTP/1.1 REST**（`OkxRestClient.java:52-54`）。`OkxWebSocketService.publicStatus()`（`OkxWebSocketService.java:103-105`）硬编码返回 `"NOT_IMPLEMENTED"`，`application.yml:350` 的 `public-url` 从未建连。已实现的 WS 仅限 Private WS（订阅 `orders`、`positions`、`account`，`OkxPrivateWebSocketProtocol.java:18`）。
- **每轮扫描（60s）REST 请求清单**：
  1. **大盘环境**（`MarketEnvironmentService.java:36-74`）：串行 4 次 `/api/v5/market/candles`（BTC/ETH 各 5m/1H，limit=120）。
  2. **全市场 Tickers & 规则 & CoinGecko**：1 次 `/api/v5/market/tickers?instType=SWAP`；`/api/v5/public/instruments?instType=SWAP`（1h 缓存）；CoinGecko `/coins/list`（6h 缓存）+ 单线程串行分批（每批 50 币）`/coins/markets`（`OkxContractScanner.java:1426-1482`）。
  3. **盘口预过滤**（`OrderBookPrefilter.java:17-43, 81-93`）：4 线程查 `/api/v5/market/books?sz=50`，内置滑动窗口限速 **24 req / 2s**。
  4. **深度分析**（默认 30 币 / miren 12 币，`deep-analysis-concurrency=3`，`OkxContractScanner.java:844-1000`）：**单币内部串行 10~60 次 REST**：
     - 4 周期 K 线（`5m` 260、`1H` 72、`4H` 60、`1D` 30，`OkxContractScanner.java:1546-1551`）；
     - `/api/v5/public/funding-rate`、`/api/v5/public/open-interest`、`/api/v5/market/books?sz=50`（未复用预过滤结果）；
     - `/api/v5/support/announcements`（5m 全局缓存）；
     - `RelativeStrength`（BTC/ETH 1H K 线，fresh 60s / stale 600s）；
     - **`AthBreakout` 分页拉取 1D K 线（最多 50 页，受单次 6s 超时截断，`OkxAthBreakoutProvider.java:83-114`）**；
     - `OpenInterestHistory`（1H limit=25，fresh 60s / stale 600s）、`FundingHistory`（limit=3，fresh 300s / stale 3600s）。
  5. **下单前重复查盘口**：`OrderBookPrefilter` → 深度分析 → `LiveMarketRefreshService` → `PlanExecutionRisk` → `OrderConfirmService`，**同一标的下单前最多重复请求 5 次 `market/books`**。
- **限流处理**：CoinGecko 有 `CoinGeckoTokenBucket`（20 RPM）+ 429 后 1h 冷却；`OrderBookPrefilter` 有 24 req/2s 限流；**但 `OkxRestClient.send()`（`OkxRestClient.java:269-289`）本身完全无客户端限流与 429/50011 自动退避重试**。

### 2.2 各环节耗时与核心阻塞点

| 环节 | 正常耗时估算 | 上限 / 阻塞点 | 代码位置 |
|---|---|---|---|
| 大盘 + Tickers + CoinGecko | 0.5~3s（命中缓存）/ 5~20s（冷启动） | `collectMarketCaps` 单线程串行分批；`CoinGeckoClientImpl.coinIds()` 为 `synchronized` | `MarketEnvironmentService.java:36-73`, `OkxContractScanner.java:1426-1468` |
| OrderBook 预过滤 | ~8.3s（按 100 币算） | `synchronized awaitRequestSlot()`（`timedWait` 阻塞）+ 每轮新建销毁线程池 | `OrderBookPrefilter.java:17-43, 81-93` |
| 深度分析（最大 IO 瓶颈） | 4~12s（12 币）/ 10~35s（30 币） | `concurrency=3`，单币内部 10+ HTTP 全串行；整轮硬超时 `75s` | `OkxContractScanner.java:844-1005`, `ScanContext.java:34-35` |
| 特征计算与 V1/V2 评分 | < 50ms | 纯内存计算，无阻塞 | `ContractSignalAnalyzer.java`, `V2SelectionScoreCalculator.java` |
| AI 选币（链路 A） | 2~8s | 同步阻塞 HTTP，`request-timeout-seconds=20s` | `AiAnalysisService.java:236-256`, `application.yml:373-374` |
| 多 Agent 调度（链路 B） | 2~25s | 6 线程池并行但主线程 `.join()` 阻塞调度线程；单 Agent 最多 3 次串行 LLM × 20s = **60s** | `TradingAgentOrchestrator.java:69, 167, 250-274` |
| 实时刷新 + 风控 + 下单 | 0.6~2s | `LiveMarketRefresh` 4 次串行 REST（超时和 20s）；`OkxRestClient` 每 60s 有 `synchronized` 时间同步 | `LiveMarketRefreshService.java:45-75`, `OkxRestClient.java:244-267` |

> 附：`application-miren.yml:12-13` 将 Hikari 连接池压至 `maximum-pool-size: 4`，多 Agent 6 线程并发写库存在 DB 连接竞争风险。

### 2.3 数据时间戳、缓存与新鲜度校验

- **K 线时间戳**：`OkxMarketService.confirmedCandles`（`OkxMarketService.java:80-97`）严格过滤未收盘 K 线（仅保留 `item[8] == "1"`）。特征与 20m K 线全部基于**已收盘 5m K 线**，天然滞后至 5m 收盘后；同根 5m K 线由 `StrategyDecisionService.claim` 幂等去重（`ContractMarketScanTask.java:371-377`）。
- **Provider 双层 TTL 缓存**（`ProviderCache.java:41-56`）：`MarketCap`(fresh 600s / stale 600s)、`RelativeStrength`(60s / 600s)、`AthBreakout`(600s / 3600s)、`OIHistory`(60s / 600s)、`FundingHistory`(300s / 3600s)。若本轮扫描产出 0 候选，`ContractAnalysisService.java:122-126` 会保留上一轮旧快照。
- **新鲜度校验（含死配置发现）**：
  - `quant.agent.market.stale-data-seconds: 20`（`application.yml:160`）为**死配置**，全代码库无任何调用处。
  - 实际生效 3 处：
    1. `LiveMarketRefreshService.java:86-97`：校验最新已收盘 5m K 线未换棒且实时价偏离 ≤ 0.50%；
    2. `PlanExecutionRisk.java:209-212` 与 `OkxTradeAdapter.java:119-123`：硬编码校验盘口 `quoteTime` 在 `[-2s, +5s]` 内；
    3. `ContractRiskService.java:21`：校验 `marketDelayMs <= 5000ms`。

### 2.4 最坏情况端到端延迟（信号确立 → 订单发出）

假设信号在某根 5m K 线收盘时刻 $T_0$ 确立（若算上等待该 5m K 线收盘，需额外叠加最多 **300s**）：

- **链路 A（`AutoTradeService`）**：等待扫描触发（`60s`，撞上一轮超时锁则 `120s`）+ 扫描完成上界（`75s`）+ AI 选币超时（`20s`）+ LiveMarketRefresh（`20s`）+ 计划编译到发单有效窗（受 5s 盘口新鲜度限制）= **最坏 180s（3 分钟）~ 240s（4 分钟）**。
- **链路 B（`TradingAgentOrchestrator`）**：等待扫描（`60s`）+ 扫描（`75s`）+ 前序链路 A 占用（`~20s`）+ 单 Agent 3 次 LLM 调用（`60s`）+ 下单（`5s`）= **最坏 220s**；若刚进入默认 5m 冷却期（`280s`，`TradingAgentOrchestrator.java:171-179`），则达 **~500s（8+ 分钟）**。

### 2.5 改为秒级实时事件驱动架构的最小改动路径

无需推翻现有风控/执行底座，只需拆成**慢层 + 快层**：

1. **立即解耦调度线程池**：新增 `TaskScheduler` Bean（pool size ≥ 6），避免扫描阻塞 WS 心跳与 30s 仓位保护。
2. **慢层（每 3~5 分钟异步运行）**：保留现有 `OkxContractScanner`（CoinGecko 市值、ATH、1H/4H 趋势、OI/Funding 历史、AI 候选池评审），产出 **Top 20~50 动态观察池（Watchlist）+ 各币种预计算参数（大周期方向、EMA/ATR 基准、预算额度、允许方向）** 写入内存缓存，**不阻塞交易线程**。
3. **快层（公共 WS 事件驱动，秒级触发）**：在 `OkxWebSocketService` 补齐 OKX Public WS，仅对慢层产出的 Top 20~50 标的订阅 `tickers` + `books5` + `candle1m/candle5m`。内存维护实时盘口与最新价/未收盘 K 线突破状态，**行情推送直接驱动内存态规则引擎（< 5ms）**；触发入场时直接复用内存实时盘口，跳过 4~5 次重复 REST `market/books` 查询，LLM 留在慢层不阻塞快层关键路径，直接进 `ContractTradePlanBuilder` → `OrderConfirmService` → `OkxTradeAdapter` 下单（全程 1 次设杠杆 + 1 次下单 REST，耗时 **200ms~600ms**）。
4. **Private WS 补齐 `orders-algo` 频道**：成交推送直驱 `AutoTradeLifecycleService` 补挂 TP/SL，消除 30s 保护空窗。

---

## 三、评分与筛选（重点）

> **核心发现**：代码库存在 3 套评分实现，但 `ContractScoreCalculator.java:9-58` 是**死代码**（注入了但从未调用）。实际运行中：**V1（`ContractSignalAnalyzer` + `OkxContractScanner.adjustedScoreBreakdown`）控制所有硬门控与 `action`；V2（`V2SelectionScoreCalculator`）仅用于档位内排序，无 V2 最低分拦截**。

### 3.1 评分因子全表

#### A. 生效门控层：V1 7 因子（`ContractScoreBreakdown.java:3-67`）
- 聚合公式：`totalScore = clamp(round(Σ raw_i * weight_i / 100.0), 0, 100)`，总权重 = 100。

| 因子 | 权重 | 原始范围 | 归一化 | 精确计算公式与代码位置 |
|---|---|---|---|---|
| `trend` | **25%** | 0~100 | clamp(0,100) | `ContractSignalAnalyzer.java:346-366`：基础分（`STRONG_LONG/TREND_SHORT=70`，`PULLBACK_LONG/REVERSAL_SHORT=60`，`NEUTRAL=45`，其余 `25`）+ 20m 结构清晰 `+10` + MACD 顺向 `+8` + `round(todayChangeScore*0.12)`(0~11) − 高周期(1H/4H)冲突 `12`；过热/超卖 `-20`，`NO_TRADE` 封顶 `35`。 |
| `volume` | **20%** | 0~100 | clamp(0,100) | `ContractSignalAnalyzer.java:368-371`：`0.50*volumeRatioScore`（<0.8→30, <1.2→50, <2→75, <4→90, ≥4→70）+ `0.30*volumeDirection`（顺势且 `volRatio≥1.2`→85，否则 45）+ `0.20*abnormalVolumeScore`（放量≥4且实体<0.12%→35，否则 80）；过热/超卖 `-10`。 |
| `liquidity` | **25%** | 0~100 | clamp(0,100) | **被覆盖**（`OkxContractScanner.java:1519-1536`）：`0.40*turnoverScore`（<2M→20 .. ≥150M→96）+ `0.30*spreadScore`（不可交易→20，≤4bps且深度≥500k→95，≤6bps且≥200k→82，否则 65）+ `0.30*depthScore`（≥500k→95，≥5000→80，否则 25）。 |
| `volatility` | **10%** | 0~100 | clamp(0,100) | `ContractSignalAnalyzer.java:375-388`：`0.50*atrScore`（20m ATR% `<0.3%→35, [0.5,2.5%]→90, >4%→45`, 其余 `70`）+ `0.25*wickRisk`（连 2 根≥0.6 长影线→35，单影线>1.5%→55，否则 85）+ `0.25*volExpansion`（布林带宽>8%→65，否则 80）。 |
| `oiFunding` | **10%** | 0~100 | clamp(0,100) | `ContractSignalAnalyzer.java:390-394`：`0.50*oiConsistency`（缺失→50，顺向+OI增→85，OI减→60，其余 55）+ `0.30*fundingHealth`（`\|fr\|≥0.003→20`，顺向拥挤 `>0.001→45`，否则 85）+ `0.20*crowding`（`≥0.003→20, >0.0015→45`, 否则 85）。 |
| `market` | **5%** | 0~100 | clamp(0,100) | **被覆盖**（`OkxContractScanner.java:1507`，丢弃 1H/4H 原始市场分），改用 `MarketEnvironment.scoreFor(dir)*10`（`LOW=8, MED=6, HIGH=4, BLOCKED=0`，双冲突 `-4`，单冲突 `-2`，顺向 `+2`）。 |
| `newsRisk` | **5%** | 0~100 | clamp(0,100) | **被覆盖**（`OkxContractScanner.java:1515`，`ContractNewsAnalysisService.java:29-110`）：无匹配公告=`70`（`LOW, allowTrade=true`）；有新闻从 `90` 起扣（critical `-80`，high `-45` 封顶 55，负面 `-25`，正面 `+5`）；异常=`70` 但 `level=UNKNOWN, allowTrade=false`。 |

> `finalRankScore` 额外施加硬封顶（`OkxContractScanner.java:1577-1598`）：不可交易或非交易信号封顶 `60`；`liquidity < 50` 封顶 `55`；`volume < 50` 封顶 `60`。

#### B. 生效排序层：V2 7 维度（`V2SelectionScoreCalculator.java:27-57`）
- 归一化：`normalizedScore = weightedSum / availableWeight`，`coverageRatio = availableWeight / applicableWeight`（空头排除 `BREAKOUT`，适用权重 90；多头 100），**`rankingScore = weightedSum / applicableWeight`**（缺失维度等价 0 分惩罚排名）。

| 维度 | 权重 | 范围 | 计算公式 |
|---|---:|---|---|
| `CAPITAL_FLOW` | 25 | 0~100 | `35 + linear(vol24h, 50M..1B, 35) + linear(oiUsd, 0..1B, 15) + linear(minDepth, 0..500k, 15)` |
| `DERIVATIVES` | 20 | 0~100 | 4 象限价-OI 形态（顺向扩 OI 85+10，逆向缩 OI 60-10，逆向扩 OI 55-10，顺向缩 OI 45-10）+ 资金费极端过热 `-20` / 降温 `+5` |
| `RELATIVE_STRENGTH` | 15 | 0~100 | `rs_N = coinRet_N - max(btcRet_N, ethRet_N)`（1h/4h/24h 求和，空头取负）线性映射到 `[-30, +30] → [0, 100]` |
| `MARKET_STRUCTURE` | 15 | 0~100 | 有方向 60（中性 45）+ 结构支持 `+30` − 大盘高危 `25` / 熔断 `40` |
| `VOLUME_QUALITY` | 10 | 0~100 | `25 + linear(volSpike, 1..3, 35) + linear(volMcap, 0..1, 25) + linear(spreadBps, 20..0, 15)` |
| `BREAKOUT` | 10（空头 0） | 0~100 | 距 ATH：`≥-2%→90, ≥-10%→80, ≥-40%→55, 其余 25`，乘以数据质量置信度（`PARTIAL/STALE` 打折） |
| `NEWS` | 5 | 0~100 | 透传 `newsRiskScore`（`UNKNOWN` 时剔除） |

### 3.2 全部阈值清单（硬过滤 vs 软评分；绝对阈值 vs 相对排名）

| 阶段 | 条件与阈值（`application.yml` / 代码） | 代码位置 | 性质 | 绝对/相对 |
|---|---|---|---|---|
| 宇宙硬过滤 | `marketCapUsd >= 20M` 且质量 ∈ `{FRESH, AVAILABLE}`（流通率/成交市值比默认 `false` 未启用） | `MarketCapFilter.java:48-69` | 硬过滤 | 绝对 |
| 宇宙硬过滤 | `range24hPct <= 40%`；Ticker 价差 `<= 8 bps` | `PriceRangeFilter.java:38-47`, `LiquidityFilter.java:48-58` | 硬过滤 | 绝对 |
| 盘口预过滤 | 50 档实时盘口 `spreadBps <= 8` 且 `mid ± 8bps` 带宽内 `min(bid, ask) >= 5,000 USDT` | `OrderBookPrefilter.java:55-62`, `OrderBookLiquidityService.java:65-78` | 硬过滤 | 绝对 |
| 深度分析名额 | `deep-analysis-limit`（默认 `30`，miren `12`）= 活跃等待意图 + 头部成交额 + 轮换名额 | `DeepAnalysisTargetAllocator.java:21-38` | 配额截断 | 相对排名 |
| V1 信号生成 | 20m K 线 ≥ 50 根（~200 根已收盘 5m）；`STRONG_LONG` 需 `todayChange∈[1.5%,10%]`+`trend20m=UP`+`HH&HL`+`volRatio≥0.50/0.65`+`RSI∈[40,82]`；`TREND_SHORT` 对称；`SL≤5%` 且 `RR≥1.5` | `ContractSignalAnalyzer.java:68-71, 163-169, 291-320` | 硬过滤 | 绝对 |
| 交付截断 | 4 档位（`PINNED > TRADABLE_NOW > PLAN_ELIGIBLE > OBSERVE_ONLY`）内按 V2 `rankingScore` 降序截断 `top-candidate-limit=10` | `OkxContractScanner.java:665-667, 749-818` | 混合 | 分档+相对 |
| `planDenyReasons`（`RULE_FIRST_AI_RANK` 默认生效） | `score≥60`, **`trendScore≥15`**, **`volumeScore≥15`(raw≥73)**, `liquidityScore≥10`, `newsRaw≥70 & allowTrade`, `RR≥1.5`, `SL≤5%`, 可交易信号, `spread≤8bps`, `marketRisk<HIGH` | `ContractTradeGate.java:18-24, 104-162` | 硬过滤 | 绝对 |
| `PositionQualityPolicy` | 市场状态仓位上限（`BULL/BEAR=3, CHOPPY=2, HIGH_VOL=1, RISK_OFF=0`）；高波状态强拉 `score≥88` & `finalRankScore≥88` | `PositionQualityPolicy.java:20-84` | 硬过滤（非 `AI_PRIMARY`） | 绝对 |
| `SmartEntryModeResolver` | **`spreadPct ≤ 0.03% (3 bps)`**、`slippage ≤ 12 bps`、**`distEma20 ≤ 1.5%`**、`RR ≥ 1.8`、`signal ∈ {STRONG_LONG, TREND_SHORT}`、`entryTiming5m == READY`、20m 结构清晰、`\|fr\| ≤ 0.0015` | `SmartEntryModeResolver.java:31-104` | 硬过滤（非 `MARKET` 即降 `WATCH`） | 绝对 |
| `PreConfirmRefresh` | 价偏 `≤ 0.50%`、**价差 `≤ 5 bps`**、BTC&ETH 不同时反向、`\|fr\| ≤ 0.0015` | `PreConfirmRefreshService.java:21-70` | 硬过滤 | 绝对 |
| `PlanExecutionRisk` | 盘口鲜度 `≤ 5s`、扣费+滑点+资金费缓冲后 3 腿加权净 RR `≥ 1.5`（Agent `≥ 1.2`）、单腿张数 `≥ minSize` | `PlanExecutionRisk.java:59-207`, `CanonicalPlanCompiler.java:36-114` | 硬过滤 | 绝对 |

### 3.3 缺失数据、异常、NaN 与 K 线不足的处理

- **直接硬拒绝（最危险）**：
  - `MarketCapFilter`：市值 `null`/`UNAVAILABLE`/`TIMEOUT`/`STALE`/`PARTIAL` 一律**直接拒绝**（`MarketCapFilter.java:48-68`）。
  - `OrderBookPrefilter`：盘口超时/异常直接拒，且超时触发 `PARTIAL_TIMEOUT` 导致 **`scanV2` 丢弃全部候选返回 `List.of()`**（`OkxContractScanner.java:522-528, 613-626`）。
  - `FundingRate` 为 `null`：`analyzeSnapshot` 直接返回 `null`（`OkxContractScanner.java:343-347`）。
  - 20m K 线 `< 50` 根：直接判 `NO_TRADE`、`score=20`、`RR=0`（`ContractSignalAnalyzer.java:68-71`）。
  - 新闻接口异常：返回 `UNKNOWN` + **`allowTrade = false`** → 全部链路硬拒（`ContractNewsAnalysisService.java:51-54`）。
  - BTC/ETH 大盘 K 线异常：返回 `RiskLevel.HIGH` → 全部链路硬拒（`MarketEnvironmentService.java:32-40`）。
- **按 0 分处理（惩罚排名）**：V2 任意维度缺失时从 `scores` 剔除，但 `rankingScore = weightedSum / applicableWeight` 分母不减，**等价 0 分**（`V2SelectionScoreCalculator.java:49-56`）。
- **中性兜底/保守放行**：1H/4H K 线不足退回 `NEUTRAL`；指标（RSI/ATR/ADX/volRatio）不足退回常数（50/1%/15/1）；V1 OI 缺失退回 50 分；`PriceRangeFilter`/`LiquidityFilter` 字段为 `null` 时保守放行。

### 3.4 因子矛盾、重复与配置 Bug（高危发现）

1. **严重 YAML 缩进 Bug**：`application.yml:114-132` 中 `coingecko:`（L119）和 `derivatives:`（L125）错缩进到 `breakout:` 下而非 `providers:` 下，与 `AgentProperties.java:1899-1914` 结构不匹配，导致所有 CoinGecko RPM/开关、OI/Funding 开关与 TTL 环境变量配置**静默失效**。
2. **量能门槛自相矛盾**：信号层把 `STRONG_LONG/TREND_SHORT` 放宽至 `volRatio >= 0.50/0.65`（`ContractSignalAnalyzer.java:292-310`），但 `planDenyReasons` 要求 `volumeScore >= 15/20`（原始 `volume >= 73`）。经公式核算：`volRatio < 1.2` 时 `volume` 最高仅 `55`（加权 `11 < 15`），**必然被 `planDenyReasons` 杀掉**。
3. **趋势强度 vs EMA20 乖离矛盾**：`STRONG_LONG` 要求日涨 1.5%~10% 且 20m 多头排列 + HH&HL，而 `SmartEntryModeResolver` 要求 `|close - ema20|/close <= 1.5%`（`SmartEntryModeResolver.java:66`），强势币极易因乖离 > 1.5% 被降级为 `WATCH`。
4. **4 套冲突的价差阈值**：`OrderBookPrefilter/planDenyReasons` = **8 bps**、`aiHard/auto/agentGate` = **24 bps**、`PreConfirmRefresh` = **5 bps**、`SmartEntryModeResolver` = **3 bps**。
5. **重复与死配置**：`UniverseHardFilter` 在扫描和 AI 选币阶段执行两次；`quant.agent.today-change.*`、`quant.agent.market.max-wick-ratio`、`quant.contract.*`（min-volume/funding）、`quant.agent.exposure.score-penalty`、`PreConfirmRefresh` 的 `reject-if-5m-reverse` 均为**未接入/无效代码**。

### 3.5 整体通过率估计与最易导致全拒的条件

- 正常行情下约 200~250 个 USDT-SWAP → 市值+盘口预过滤剩 60~100 → 深度分析截断至 **12~30 个** → 20m 趋势+HH&HL+日涨幅区间剩 10%~20%（**1~5 个**）→ `planDenyReasons` 的 `volumeScore>=15`（`volRatio>=1.2`）再砍 50%~70%（剩 **0~2 个**）→ 进入规则回退再遇 `3 bps` 价差 + `1.5%` EMA20 + 扣费净 RR `≥ 1.5`，**单轮综合通过率 < 1%~3%（经常为 0）**。
- **可导致 100% 全拒的全局开关**：CoinGecko 429/超时（`MarketCapFilter` 全拒）、扫描 75s 超时（`scanV2` 返回空列表）、BTC/ETH 20m 波动 ≥ 2.5% 或 K 线异常（`RiskLevel.HIGH` 全拒）、OKX 公告异常（`news=UNKNOWN` 全拒）。

### 3.6 阈值是否有回测依据

**没有**，全部为硬编码经验基线：
- `ContractTradeGate.java:56-57` 明确写明 `backtest_gate_required_but_not_available`；
- `AgentProperties.java:1923-1926` 注明部分过滤器需「回放校准后可显式启用」；
- `application.yml:317-319` 注明利润保护参数为 `BASELINE values only - none of these has been fitted to historical data`。

---

## 四、拒绝交易路径

### 4.1 关键拒绝/跳过/拦截路径汇总

| 阶段 | 触发条件 | 文件与行号 | 日志/落库及内容 |
|---|---|---|---|
| 1. 扫描门控 | 主账号持仓+挂单 ≥ `max-open-positions(3)`（同时阻断所有多 Agent 派发） | `ContractMarketScanTask.java:118-133`, `PositionCapacityScanGate.java:40-71` | `log.info`：`reason=POSITION_CAPACITY_FULL` |
| 1. 扫描超时 | `scanStatus != COMPLETED`（>75s `PARTIAL_TIMEOUT`） | `ContractMarketScanTask.java:148-179` | `log.warn`：`autoTrade=SKIPPED, autoMessage=scan_not_completed` |
| 1. 5m 幂等占坑 | 同根 5m 已收盘 K 线已认领或时间戳为空 | `ContractMarketScanTask.java:185-188, 371-377` | `ScanTaskLog`：`duplicate_or_missing_closed_candle` |
| 2. 硬安全门控 | `planDenyReasons`（总分<60/trend<15/**volume<15**/liq<10/news<70/RR<1.5/SL>5%/非交易信号/spread>8/marketRisk≥HIGH） | `ContractTradeGate.java:18-24, 104-162`; `AutoTradeService.java:912-913` | `aiEligibleCandidates` 中**静默过滤无 warn**；计划层写 `TradePlanEntity.denyReason` |
| 3. AI 选币 | `eligiblePool` 空 / AI 返回 `WAIT` 或 `WAIT_*` / TypeSafe `quality<1.75` 或 `risk_ok<0.55` | `AiContractSelectionService.java:111-114, 303-308, 456-465`; `AutoTradeService.java:349-354` | `log.warn` + `AiEntryObservation` + `AutoTradeRecord(AI_WAIT_SKIPPED)`（`AI_WAIT` 直接终结整轮） |
| 4. 轮次前置 | `auto-trade.enabled=false` / 运行时开关关 / 未决单 / 余额≤0 / 预算≤0 / `DailyRisk` 拒绝 | `AutoTradeService.java:196-327` | 配置/开关关**无日志不落库**；其余 `log.warn` + `AutoTradeRecord` |
| 4. 候选门控 | 已持仓/挂单/在飞锁 / `PositionQualityPolicy`（高波≥88分）/ `CorrelationExposureGuard`（同向山寨≥2）/ `autoGate` | `AutoTradeService.java:370-426` | `TradeEvent(AUTO_CANDIDATE_SKIPPED)`；除 `autoGate`(L420) 无 warn 外均有 `log.warn` |
| 4. 实时刷新 | 5m K 线已换棒（`CANDLE_CHANGED`）/ 价偏>0.50% / 价差>8bps / `mid±8bps` 深度<5000U / `\|fr\|>0.0015` | `LiveMarketRefreshService.java:59-103` | `log.warn` + `TradeEvent`：`LIVE_REFRESH_CANDLE_CHANGED_REANALYZE_REQUIRED` 等 |
| 5. 智能入场 | **非 `MARKET` 一律降级 `WATCH`**：价差>3bps / 滑点>12bps / EMA20 距离>1.5% / `PULLBACK_LONG` / RR<1.8 / 5m 非 READY | `SmartEntryModeResolver.java:31-104`; `ContractTradePlanBuilder.java:180-189` | `TradePlanEntity(WATCH)`，`gateWarnings` |
| 5. 计划编译与净 RR | 扣费+滑点+资金费缓冲后 3 腿加权净 RR < 1.5（Agent < 1.2）/ 单腿张数 < `minSize` / 盘口 > 5s | `PlanExecutionRisk.java:98-182`; `CanonicalPlanCompiler.java:36-114` | `TradePlanEntity`：`NET_RISK_REWARD_AFTER_COSTS_TOO_LOW` / `TP1_MIN_SIZE_UNEXPRESSIBLE` |
| 6. 确认前刷新 & 预算 | 价差 > **5 bps** / BTC&ETH 反向 / 分配保证金 < 5U / 总预算耗尽 | `PreConfirmRefreshService.java:21-49`; `AutoTradeBudgetService.java:93-111` | `log.warn` + `TradeEvent` |
| 7. 日风控与下单确认 | 账本非 `EXCHANGE_RECENT_LEDGER` / 未结算平仓 / 日亏≥3% / 连亏≥5 / 30m 冷却 / `TRADING_MODE=DISABLED` | `DailyRiskService.java:43-145`; `OrderConfirmService.java:207-360`; `OkxTradeAdapter.java:93-128` | `log.warn` + `PendingOrder.markRejected` |
| 8. 多 Agent 平台 | 冷却期内 / `filterCandidates` 筛空 / 缺 BYOK Key / LLM 返回 `SKIP` 或幻觉 / 同轮排他锁 / `TRADING_MODE=DISABLED` / 计划降级 `WATCH` | `TradingAgentOrchestrator.java:171-435` | 冷却期静默返回 0；其余落库 `AgentRunEntity`（`SKIP`/`BLOCKED` + `errorCode`） |

### 4.2 最可能导致「永远筛不出币」的路径排序

1. **`RULE_FIRST_AI_RANK` 叠加 `planDenyReasons`（尤其 `volumeScore >= 15`）+ `SmartEntryModeResolver`（`spread <= 3 bps` & `distEma20 <= 1.5%` & 拒 `PULLBACK_LONG`）**
2. **`PlanExecutionRisk` 3 腿加权扣费净 RR（≥ 1.5）与 `CanonicalPlanCompiler` 分批止盈最小张数**：TP1 在 1R 占 30%、TP2 在 2R 占 40%、再扣 ~0.32% 成本缓冲，名义 2R 止损 1% 的单子加权净 RR 仅约 `1.04 < 1.5` 直接被否；小资金拆三腿易触 `TP1_MIN_SIZE_UNEXPRESSIBLE`。
3. **数据源硬拒绝杀手（`MarketCapFilter` 拒 `STALE/UNAVAILABLE` + `OrderBookLiquidityService` `mid ± 8bps` 窄带深度 ≥ 5000U + `News` 异常 `allowTrade=false`）**
4. **`LiveMarketRefreshService` 跨 5m K 线强拒**（扫描 ≤ 75s + AI ≤ 20s 极易跨越 5m 整点边界）
5. **AI 自身保守输出（`AI_WAIT` 直接终结整轮不回退）+ TypeSafe `quality<1.75 / risk_ok<0.55` 硬否决**
6. **环境与大盘全局熔断**（`TRADING_MODE=DISABLED`、`miren` 默认 `auto-trade.enabled=false`、`DAILY_LEDGER_SYNC_REQUIRED`、BTC/ETH 20m 波动 ≥ 2.5%）

---

## 五、多 Agent 与仓位

### 5.1 各 Agent 的止盈、止损与最大持仓时间

- **`TradingAgentEntity`（`TradingAgentEntity.java:16-101`）完全没有 per-agent 的 TP、SL 比例或最大持仓时间字段**，仅传 `AgentPlanOverrides(maxLeverage, minTotalScore, maxSingleLossPct)` 给计划编译器（`TradingAgentOrchestrator.java:361-364`）。
- **全部 Agent 共用全局配置**：
  - 初始 SL/TP 价格取自共享扫描 `ContractCandidate`；分批止盈走全局 `tp1=30%(1R) / tp2=40%(2R) / tp3=30%(TP)`（`application.yml:288-293`）。
  - 动态保本/锁盈/追踪止损走全局 `ProfitProtectionEngine`（`0.75R / 1.5R / 3.0R`，`application.yml:320-335`）。
  - 最大持仓强平走全局 `quant.agent.lifecycle`（`max-hold-minutes: 180`、`loss-close-minutes: 60` 浮亏强平、`sideways-position-hours: 3` 横盘收紧 TP 至 0.3%，`AutoTradeLifecycleService.java:815-828`）。
- **隐藏停摆漏洞**：`AutoTradeRecoveryTask.java:134-137` 仅对 `status == RUNNING && runMode != PAPER` 的 Agent 所属用户执行 `AutoTradeLifecycleService`。若用户暂停/删除所有 Agent 但账户仍有持仓，**止损补挂、追踪止损与超时强平将彻底停止**。

### 5.2 多 Agent 对同一币种下单的处理（OKX 仓位合并、冲突与锁）

**存在严重跨轮次/跨链路合仓与保护单覆盖风险**：
1. **仅有单轮内存排他锁**：`TradingAgentOrchestrator.java:138, 311-332` 在每次 `dispatchScan` 内新建局部 `Set<String> claimedSymbolsByUser`，仅防**同一轮并发的 2 个 Agent**买同一标的；方法返回即销毁。
2. **跨轮次不查持仓**：`TradingAgentOrchestrator.executeAgentRound` **从未查询** OKX 当前持仓、当前挂单或本地活跃单。第 N 轮 Agent-1 开 `ETH-USDT-SWAP`，第 N+1 轮 Agent-2（甚至 Agent-1 自己）可再次开仓，OKX 自动合并仓位，导致 `AutoTradeLifecycleService` 保护单重算或互相覆盖。
3. **与全局 `AutoTradeService` 无互斥**：两条链路各自维护独立锁与币种集合，主账号同时开启两者可撞单。

### 5.3 资金分配、总仓位上限与单币上限

- **链路 A（`AutoTradeService`）**：由 `AutoTradeBudgetService.java:35-111` 严格管理：`EQUAL_SPLIT` 按 3 槽位均分（33.33%），取 `min(槽位预算, 风险预算, 剩余预算, 单仓上限)`，通过 DB `BudgetReservation`（`RESERVED → USED → RELEASED`）防超配；总仓位上限 `min(max-open-positions=3, regimeMax)`；单币上限靠 `heldInstIds ∪ okxCurrentOrders ∪ localActiveOrders ∪ inFlightSymbolLock(180s)` 保证 1 币 1 仓。
- **链路 B（`TradingAgentOrchestrator`）未闭环**：`TradingAgentOrchestrator.java:397-399` **仅用** `allocatedBudgetUsdt / max(1, maxOpenPositions)` 算单笔 `perTradeMargin` 传给 `confirmAgentAuto`，**既未调用 `AutoTradeBudgetService` 扣减/预留预算，也未校验当前持仓数是否已超过 `agent.maxOpenPositions`**，仅靠 OKX 可用余额与 `DailyRiskService` 兜底。

---

## 六、执行与风控

### 6.1 下单方式与止盈止损

- **下单方式**：自动交易主路径以 **MARKET** 为主（`ContractTradePlanBuilder.java:650-655` 对 `AUTO_TRADE_ALLOWED` 强制 `MARKET`；AI 选币按 `entryMode` 选 `MARKET`/`LIMIT`）。
- **止盈止损**：**交易所侧条件单驱动**（非本地盯盘市价止损）：
  1. **入场强绑定 `attachAlgoOrds` 止损**：`OkxTradeAdapter.java:448-474` 强制附带 `slTriggerPx` + `slOrdPx="-1"`（市价止损），缺失或方向错误直接阻断下单。
  2. **成交后独立条件单**：`AutoTradeLifecycleService.java:1214-1266` 成交后校验/就地改单补齐 SL，并按 `CanonicalExecutablePlan` 通过 `/api/v5/trade/order-algo` 挂 `TP1/TP2/TP3`。
  3. **动态盈利保护**：`ProfitProtectionEngine.java:35-242` + `PositionExitService.java:247-374` 状态持久化于 `position_exit_state`（含 `@Version` 乐观锁），先读回交易所止损价 → `POST /api/v5/trade/amend-algos` 单调收紧 → 再读回确认（防回退、60s 最小间隔、20 次/小时上限）。

### 6.2 时间到期平仓与重启恢复

- **实现**：`AutoTradeLifecycleService.java:815-828` 由 `AutoTradeRecoveryTask` 每 30s 驱动，超过 `max-hold-minutes(180m)` 或 `loss-close-minutes(60m)` 且浮亏时，生成确定性 `closeClOrdId = "MAXC" + hash`、落库 `CLOSE_SUBMITTING` 意图后调用 `/api/v5/trade/close-position`（`autoCxl=true`）。
- **重启可恢复**：持仓起始时间从 DB（优先 `trade_fill.fill_time`，回退 `pending_order_state.submitted_at/created_at`，`AutoTradeLifecycleService.java:596-622`）读取；即使重启后引擎进入 `BLOCKED` 状态，`OkxRestOrderGateway.java:233-241` 对减仓/平仓操作仍放行。

### 6.3 六项生产级风控/稳定性能力核查

| 能力 | 状态 | 已有实现 | 缺失 / 缺陷 |
|---|---|---|---|
| **订单幂等 (`clOrdId`)** | **较完善** | 确定性 `clOrdId`（`qa..e`/`qa..sl`/`MAXC..`）；51016 逐字段核对恢复；未知提交状态锁预算并多接口回查（`OkxTradeAdapter.java:137-255`）。 | 发单前无 check-before-send；算法单保护仅靠内存 Set + 查询去重。 |
| **启动对账** | **已实现（偏严格）** | `TradingStartupRecovery.java:46-118` + `OkxRuntimeReconciliationService.java:53-127` 对账订单/持仓/账本。 | 存在任何未平仓位/挂单重启即置引擎 `BLOCKED` 阻断新开仓；**仅对账全局主用户，未遍历多 Agent 其他用户**。 |
| **WS 断线重连** | **私有有，公共无** | 私有 WS 具备心跳、2x 超时判 stale、指数退避+25% 抖动重连、重连后先 REST 对账再置 `READY`（`OkxWebSocketService.java:117-234`）。 | **公共行情 WS 未实现**；主用户与 Agent 池无去重可能建双连接。 |
| **私有 WS 订单监听** | **部分实现** | 订阅 `orders/positions/account`，`orders` 推送落库 `trade_order`/`trade_fill`（`OkxOrderEventService.java:26-98`）。 | **未订阅 `orders-algo`**；`orders` 推送未直驱 `AutoTradeLifecycleService` 补挂保护单（仍等 30s 轮询）。 |
| **限流** | **OKX 缺失** | CoinGecko 有 `CoinGeckoTokenBucket` + 429 冷却；`OrderBookPrefilter` 有 24 req/2s。 | **`OkxRestClient.send()` 完全无客户端限流与 429/50011 退避重试**。 |
| **日亏损熔断** | **已实现（有边界）** | `DailyRiskService.java:70-145` 基于 DB 悲观锁核算已实现亏损+在途预留止损+本单止损（上限 3%），兼管日单数(20)/连亏(5)/冷却(30m)。 | 未计入实时未实现浮亏（uPnL）；触发熔断仅拒开新仓，不自动联动急停或平仓。 |

---

## 七、可观测性

### 7.1 现有日志与 DB 断点

1. **Top 10 截断导致幸存者偏差**：`ContractAnalysisService.java:103-149` 仅把截断后的 `topCandidateLimit(10)` 写入 `agent_contract_candidate_score`，`overflowCandidates` 因子分与总分丢失。
2. **硬过滤拒绝原因丢弃**：`UniverseHardFilter.applyBatch()` 与 `OrderBookPrefilter.apply()` 收集的淘汰 `reason` 用完即弃（另 `UniverseHardFilter.java:105-106` 循环外误调单次 `recordAccepted/recordRejected`，导致计数器恒为 1）。
3. **`scanId` 断链**：`AutoTradeService.java:212` 自建新 `UUID`，未复用 `ContractMarketScanTask.java:113` 的扫描 `scanId`。
4. **缺少轮次级统计**：无每轮分数分布（max/median/分位数）、无各因子均分、无拒绝原因计数排行、`ScanDiagnostics` 止步于 `final_rank` 且未持久化到 `agent_scan_run`，缺少「风控后」计数。

### 7.2 补丁建议（精确到文件与方法）

1. **补齐分数分布、因子均分、硬过滤拒绝排行与 `after_scoring`**：
   - `ScanDiagnostics.java:32-125`：新增 `scoredCount`、`scoreDistribution`（`max/min/p25/median/p75/p90`）、`factorAverages`（V1 7 因子 + V2 7 维度均分）、`hardFilterRejectReasonCounts`。
   - `OkxContractScanner.java:653-702`（`scanV2`）：在截断 `topCandidateLimit` 前基于全量 `candidates` 计算上述统计并在 `log.info("scanV2 ...")` 中结构化打印。
2. **持久化完整漏斗与统计到 `agent_scan_run`**：
   - `AgentScanRunEntity.java:12-44` + Flyway 迁移：新增 `scan_id`、`universe_count`、`hard_filter_passed`、`scored_count`、`risk_passed_count`、`score_stats_json`、`factor_avg_json`、`reject_reason_counts_json`。
   - `ContractAnalysisService.java:103-159`：将 `overflowCandidates` 纳入落库或全量汇总。
3. **打通「风控后」漏斗与统一 `scanId`**：
   - 将 `ContractMarketScanTask.java:113` 的 `scanId` 透传给 `AutoTradeService.java:187-212`；在 `AutoTradeService` 累加各 `reasonCode` 计数与 `riskPassedCount`，由 `ContractMarketScanTask` 汇总打印 4 段漏斗（`全量 → 硬过滤后 → 评分后 → 风控后`）并回写 `agent_scan_run`。
4. **修复计数器 Bug**：修正 `UniverseHardFilter.java:105-106` 的累加位置。

---

## 八、诊断结论与改进方案

### 8.1 为什么一直筛选不出可交易的币？（按可能性排序）

1. **P0 — `RULE_FIRST_AI_RANK` + `planDenyReasons` 中 `min-volume-score=15` 隐形绞杀**（`AutoTradeService.java:912-913`、`ContractTradeGate.java:115-117`、`ContractSignalAnalyzer.java:368-371`）：数学上强制 `volRatio >= 1.2` 且顺向站上 EMA20，淘汰 50%~70% 信号。
2. **P0 — `SmartEntryModeResolver` 极严绝对门槛与趋势信号矛盾**（`SmartEntryModeResolver.java:56-96`、`ContractTradePlanBuilder.java:183-189`）：同时要求价差 `≤ 3 bps`、距 EMA20 `≤ 1.5%`、RR `≥ 1.8`、排除 `PULLBACK_LONG`，非 `MARKET` 直接降级 `WATCH`。
3. **P0 — `PlanExecutionRisk` 3 腿加权扣费净 RR（≥ 1.5）+ 小资金分批止盈最小张数拦截**（`PlanExecutionRisk.java:124-182`、`CanonicalPlanCompiler.java:98-101`）。
4. **P1 — 上游数据硬拒 + 配置缩进 Bug + 75s 扫描超时丢弃全量结果**（`MarketCapFilter.java:53-57`、`application.yml:119-132`、`OrderBookLiquidityService.java:65-78`、`OkxContractScanner.java:613-626`）。
5. **P1 — 5m 换棒拒单 + 环境默认关闭/AI 保守观望**（`LiveMarketRefreshService.java:86-89`、`application.yml:338`、`application-miren.yml:33`）。

### 8.2 最小改动修复方案（按优先级排序）

| 优先级 | 方案 | 改动范围 | 风险 | 预期效果 |
|---|---|---|---|---|
| **P0** | 1. 修复 `application.yml:119-132` 缩进 + 放宽硬冲突阈值（统一价差 `8~10 bps`、`min-volume-score=10`、`max-distance-from-ema20-pct=3.0%`、净 RR 调至 `1.15~1.2` 或小资金合并单腿 TP） | `application.yml`、`PlanExecutionRisk.java`、`CanonicalPlanCompiler.java` | 低 | 立即消除 80% 误杀，恢复正常候选通过率 |
| **P0** | 2. 补齐观测漏斗与 `scanId` 透传（落实 §7.2） | `ScanDiagnostics.java`、`OkxContractScanner.java`、`AutoTradeService.java`、`ContractMarketScanTask.java` | 极低 | 每轮清晰看到分数分布、拒绝榜与 4 段漏斗 |
| **P0** | 3. 独立 Spring 调度线程池（pool ≥ 6）+ 扫描超时保留已完成候选 | 新增 `SchedulingConfig.java`、`OkxContractScanner.java` | 低 | 解决 WS 心跳饿死与 75s 超时全盘作废 |
| **P1** | 4. 缩减硬过滤至 3 个 + 缺失数据按有效权重归一化（启用 `normalizedScore` + 最低覆盖率）+ 相对排名（Top N + 低保底分） | `MarketCapFilter.java`、`ContractTradeGate.java`、`V2SelectionScoreCalculator.java` | 中 | 避免外部数据源抖动全灭，稳定产出 Top N |
| **P1** | 5. 修复多 Agent 持仓/预算/跨轮同币种锁缺口 & 暂停后持仓保护停摆漏洞 | `TradingAgentOrchestrator.java`、`AutoTradeRecoveryTask.java` | 中 | 消除多 Agent 合仓覆盖与脱离保护风险 |
| **P2** | 6. 拆分为「慢层候选池 + Public WS 快层事件驱动」+ 引入滞回（入池 Top 30 / 出池 Top 50） | `OkxWebSocketService.java`、新增 `RealtimeSignalEngine` | 中高 | 延迟从 180s+ 降至 **< 1s**，消除重复 REST 查询 |

#### 对 5 个改进方向的评估
- **绝对阈值改相对排名（分位数/Top N）+ 较低保底分**：**高度适用**，保留总分保底（45~50）+ Top N，解决固定阈值跨行情失效问题。
- **硬条件缩减到 2~3 个，其余并入软评分**：**高度适用**，硬条件仅保留：① 交易所流动性（`spread <= 12 bps` + 50 档总深度）；② 极端熔断（`CRITICAL` 黑天鹅/下架公告、账户日亏熔断）；③ 止损几何合法（`SL <= 5%`）。
- **缺失数据按有效权重归一化**：**高度适用**，直接用 V2 已算好的 `normalizedScore`（配 `coverageRatio >= 0.5`）替代 `rankingScore`，并将 `MarketCapFilter` 的 `STALE` 降级为软扣分。
- **引入滞回避免边界抖动**：**适用**，配合快慢层设定入池 Top 30 / 出池 Top 50，避免 WS 订阅抖动与 `WaitingEntryIntent` 反复失效。
- **轮询改 WebSocket 事件驱动（快层入场 + 慢层候选池）**：**完全适用**，是达成 1 秒级下单的唯一正解。

### 8.3 「先跑通链路」临时配置（仅限 OKX DEMO 模拟盘小仓位验证）

```yaml
# 仅用于 OKX DEMO 模拟盘小仓位验证（请勿直接用于实盘）
trading:
  mode: DEMO
  require-user-confirm: false

quant:
  agent:
    auto-trade:
      enabled: true
      min-score: 40
      min-risk-reward: 1.2
      max-open-positions: 1          # 限制最多 1 仓小资金验证
      min-open-positions: 1
    ai-selection:
      enabled: false                 # 临时跳过 LLM 20s 延迟与 AI_WAIT 拦截，先验规则+执行链路
    score:
      min-total-score: 40
      min-trend-score: 10
      min-volume-score: 8            # 解除 volRatio>=1.2 的隐形封杀
      min-liquidity-score: 8
      min-news-risk-raw-score: 50
    ranking:
      min-final-rank-score: 40
      min-risk-reward: 1.2
    market:
      min-volume-24h-usdt: 1000000
      max-spread-bps: 15
      min-depth-usdt: 1000           # 放宽 mid±spread 窄带深度要求
    entry:
      smart-entry-enabled: false     # 临时关闭 SmartEntryModeResolver（绕开 3bps 价差与 1.5% EMA20）
    pre-confirm-refresh:
      max-price-deviation-pct: 1.50
      max-spread-pct: 0.15           # 15 bps
      reject-if-btc-reverse: false
    position-quality:
      enabled: false                 # 临时关闭高波 88 分强拦
    budget:
      min-order-margin-usdt: 5
      max-single-position-budget-pct: 100
    selection:
      universe:
        market-cap-enabled: false    # 临时关闭 CoinGecko 硬过滤，排除 429/STALE 导致全灭
```

> 注：上述配置仍受代码硬编码的 `PlanExecutionRisk` 净 RR `>= 1.5`（`PlanExecutionRisk.java:179-182`）及 `LiveMarketRefreshService` 跨 5m 换棒校验约束；建议模拟盘单仓保证金设 50~100 USDT，避免三腿止盈触发 `TP1_MIN_SIZE_UNEXPRESSIBLE`。

---

## 仍需补充的信息

1. **当前生效的部署配置与环境变量**：激活的 Spring Profile（`local`/`miren`/默认）及实际覆盖的 `QUANT_*`、`TRADING_MODE`、`AI_PROVIDER`、`COINGECKO_API_KEY` 环境变量清单（脱敏 Key）。
2. **最近 5~10 轮扫描的应用日志片段**：含 `scanV2 finished`、`contract-market-scan:`、`AutoTrade`、`AI selection`、`LIVE_MARKET_REFRESH`、`PLAN_NOT_EXECUTABLE`、`NET_RISK_REWARD_AFTER_COSTS_TOO_LOW`（约 200~500 行）。
3. **实际使用的执行链路**：当前运行全局自动交易（`AutoTradeService`）、多 Agent 平台（`TradingAgentOrchestrator`），还是两者并用？若用多 Agent，请提供 `quant_trading_agent` 表中活跃 Agent 的配置摘要。
4. **最近 24 小时拒绝分布 SQL 结果**：
   ```sql
   SELECT status, stage, reason_code, COUNT(*)
   FROM auto_trade_record
   WHERE created_at >= NOW() - INTERVAL 1 DAY
   GROUP BY status, stage, reason_code
   ORDER BY COUNT(*) DESC LIMIT 20;

   SELECT decision, error_code, COUNT(*)
   FROM quant_agent_run
   WHERE created_at >= NOW() - INTERVAL 1 DAY
   GROUP BY decision, error_code
   ORDER BY COUNT(*) DESC LIMIT 20;

   SELECT deny_reason, COUNT(*)
   FROM agent_contract_candidate_score
   WHERE created_at >= NOW() - INTERVAL 1 DAY
   GROUP BY deny_reason
   ORDER BY COUNT(*) DESC LIMIT 20;
   ```
5. **目标资金规模**：单账户总保证金预算约多少 USDT（用于评估小资金拆 3 腿止盈触发 `minSize` 不可表达的频率）。
