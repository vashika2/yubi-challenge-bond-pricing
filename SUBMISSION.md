**Submission Header:** Problem 1 – High-Precision Bond Pricing Engine  
**Candidate Name:** Vashika Gupta  
**Institution & Roll Identifier:** Vellore Institute of Technology | 23BAI10822  
**GitHub Repository Link:** https://github.com/vashika2/yubi-challenge-bond-pricing  
**Target Commit Hash:** f737e1a8a56faaa3028497843c75ce3b242a19d9  

## 1. Problem Definition
Institutional debt platforms require deterministic, low-latency bond valuation across heterogeneous term sheets (fixed, zero-coupon, step-up, floating, amortizing, stub periods), yield curves, and primary-issuance demand dynamics. Binary `double` arithmetic introduces cross-CPU rounding drift and breaks clean/dirty/accrued parity under multi-decade compounding. This system solves deterministic pricing, risk Greeks (DV01, Modified Duration, Convexity), yield/Z-spread inversion, and demand-elasticity clearing at high concurrent throughput.

## 2. Solution Approach with usecase
**User Workflow:**
1. **Market Snapshot:** Desk pushes zero-rate knots via `PUT /api/v1/market-data/curve` into an atomic snapshot.
2. **Schedule & Valuation:** User calls `POST /api/v1/bonds/price` (flat YTM or curve + Z-spread) or `make run` CLI evaluation; engine builds schedules, computes Dirty/Clean/Accrued prices and Greeks, and logs an immutable SQL audit row.
3. **YTM & Elasticity Clearing:** Issuer calibrates order-book demand quotes via `POST /api/v1/elasticity/analyze` to solve clearing clean price and YTM for a target issuance notional.
4. **Trade-off:** Dual-mode Spring Boot (`WebApplicationType.NONE` for `--eval` CLI mode) avoids duplicating domain code across CLI benchmarks and REST microservices.

## 3. User Interface Design wherever applicable
Provides a self-contained interactive web dashboard served at `/` (Bond Pricer & Cash-Flow Schedule, YTM Solver, Price Elasticity Clearing, and Batch/SQL Audit console), a versioned JSON REST API (`/api/v1/...`) with Jakarta validation and structured HTTP 400 errors, plus a formatted CLI summary via `make run`.

## 4. System Architecture & Technical Approach
- **Deterministic Math (`FinancialMath`):** All calculations use 34-digit IEEE-754 `DECIMAL128` (`HALF_EVEN` rounding). `ln`, `exp`, and `pow` use Java 21 `BigDecimal.sqrt` range reduction with `artanh`/Taylor series for bit-identical cross-JVM results.
- **Conventions & Schedules (`CashFlowScheduleGenerator`):** Strategy enums (`DayCountConvention`: `ACT_360`, `ACT_365F`, `ACT_ACT_ISDA`, `ACT_ACT_ICMA`, `THIRTY_360_US`, `THIRTY_E_360`; `BusinessDayConvention`) build backward/forward schedules with end-of-month preservation and stub reference periods.
- **Market Data & Solvers:** `YieldCurve` stores sorted primitive arrays queried via $O(\log N)$ binary search and linear interpolation, published lock-free via `AtomicReference<MarketDataSnapshot>`. YTM and Z-spread inversion use safeguarded Newton-Raphson + bisection (`1e-12` tolerance) guaranteed to converge by strict monotonicity.
- **Price Elasticity (`PriceElasticityEngine`):** Calibrates $\ln Q = a + \varepsilon \ln P$ via OLS from order-book quotes, computes arc elasticities and $R^2$, and solves clearing price $P^* = P_{\text{ref}}(Q_{\text{target}}/Q_{\text{ref}})^{1/\varepsilon}$ mapped to clearing YTM.

## 5. Invariants, Concurrency & Edge Conditions
Verified via `jqwik` property-based tests and runtime assertions:
- **Accounting Parity:** $\text{DirtyPrice} = \text{CleanPrice} + \text{AccruedInterest}$ within $5\times 10^{-6}$.
- **Principal Conservation:** $\sum \text{principal}_i = \text{FaceValue}$; final `remainingNotional == 0`.
- **Monotonicity & Convexity:** $y_1 < y_2 \implies P(y_1) > P(y_2)$ and positive convexity for option-free bonds.
- **Concurrency Determinism:** `BatchPricingService` partitions portfolios across worker threads reading one immutable snapshot; parallel outputs match sequential outputs bit-for-bit.
- **Edge Cases Tested:** Leap-year `ACT/ACT ISDA` splits, short stubs, zero-coupon/amortizing/step-up schedules, invalid maturity/settlement dates, and unfeasible negative yields.

## 6. Empirical Benchmarks & Performance Metrics
**Environment:** macOS arm64, OpenJDK `21.0.13.1`, 10 worker threads, Maven `3.10.2`, Spring Boot `3.4.3`, H2 (PostgreSQL mode).
- **Automated Suite (`make test`):** 16/16 JUnit 5, Spring Boot integration, and `jqwik` property tests (327 checks) passed.
- **2,000-Bond Benchmark (`make run`, post-JIT warmup):**
  - Sequential (1 thread): **1,639.96 ms** | **1,219.54 bonds/sec** | `p50=653.29 us`, `p95=2,170.21 us`, `p99=2,627.38 us`.
  - Parallel (10 threads): **332.81 ms** | **6,009.40 bonds/sec** (**4.93× speedup**) | `p50=1,044.00 us`, `p95=4,425.04 us`, `p99=7,327.13 us`.
- **Elasticity (`YUBI-ISSUE-2031`):** $\varepsilon = -23.40679147$, $R^2 = 0.99995310$, clearing clean price `100.084178`, clearing YTM `8.2364%`.

## 7. Trade-Off Analysis & Scalability Limits
- **Trade-off (`BigDecimal` vs `double`):** `Decimal128` transcendental math trades ~15–20× raw CPU throughput for deterministic cross-platform auditability.
- **10× Scale Bottlenecks & Remediation:** At 20,000+ req/sec: (1) per-call schedule generation and `BigDecimal` allocations pressure GC—cache immutable `List<CashFlow>` per `(ISIN, reset)` and enable ZGC; (2) synchronous JPA audit writes block request threads—publish valuation events to Kafka for batched PostgreSQL ingestion; (3) single-node CPU saturation—scale stateless replicas behind consistent-hashed curve caches.

## 8. AI Assistance Audit Log (Mandatory)
- **Tools Used:** Gemini (Antigravity coding assistant) for scaffolding, test generation, and verification.
- **Flawed AI Logic Diagnosed & Fixed:**
  1. *`YieldCurve` Jackson Error:* AI implemented `YieldCurve` as a `final class` with record-style `curveId()`/`knots()` accessors without Bean getters, causing `HttpMessageConversionException` in `BondPricingIntegrationTest`. **Fix:** Added `@JsonCreator` and `@JsonProperty` annotations.
  2. *Benchmark Expiration Bug:* AI generated synthetic benchmark bonds with `years = 2 + rng.nextInt(15)` and `issueDate` up to 26 months before `valuationDate`, creating expired bonds (`maturityDate <= valuationDate`). **Fix:** Enforced minimum 3-year tenor (`years = 3 + rng.nextInt(15)`).
