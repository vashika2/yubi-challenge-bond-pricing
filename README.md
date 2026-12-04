# Yubi High-Precision Bond Pricing Engine

> **Yubi Engineering Campus Challenge — Problem Statement 1: High-Precision Bond Pricing Engine**

A deterministic, high-throughput fixed-income valuation, risk analytics, and primary-issuance price-elasticity engine built in **Java 21** and **Spring Boot 3.4**.

---

## Architecture & Execution Flow

```text
  [Term Sheet + Market Snapshot]
                │
                ▼
  ┌──────────────────────────────┐
  │  CashFlowScheduleGenerator   │  Fixed, Zero-Coupon, Step-Up, Floating, Amortizing,
  │  + DayCount / BusDay Rules   │  Short/Long Stubs (ACT/360, ACT/365F, ACT/ACT ISDA/ICMA, 30/360)
  └──────────────┬───────────────┘
                 │
                 ▼
  ┌──────────────────────────────┐     ┌───────────────────────────────┐
  │     BondPricingEngine        │◄───►│   MarketDataRegistry          │
  │  (34-digit Decimal128 Math)  │     │   AtomicReference<Snapshot>   │
  │  Dirty/Clean/Accrued, YTM,   │     │   O(log N) YieldCurve Lookup  │
  │  Z-Spread, ModDur, DV01      │     └───────────────────────────────┘
  └──────┬───────────────┬───────┘
         │               │
         ▼               ▼
  ┌─────────────┐ ┌─────────────────────────┐
  │ BatchEngine │ │ PriceElasticityEngine   │
  │ (Parallel)  │ │ OLS Log-Log Calibration │
  └──────┬──────┘ │ & Clearing Yield Solver │
         │        └──────────────┬──────────┘
         ▼                       ▼
  [CLI Eval / REST API + SQL Audit Log (H2 / PostgreSQL)]
```

---

## Repository Layout

```text
yubi-challenge-bond-pricing/
├── README.md                  # Architectural flow & single-command execution instructions
├── SUBMISSION.md              # Technical report (<= 800 words, 8 required sections)
├── Dockerfile                 # Multi-stage pinned production container (Maven 3.9.9 + Temurin 21)
├── Makefile                   # One-command native execution (`make run`) & test targets
├── pom.xml                    # Strictly pinned Java 21 / Spring Boot 3.4.3 / jqwik dependencies
├── data/
│   └── sample-evaluation.json # Sample bonds, yield curve, elasticity quotes & benchmark config
├── src/                       # Modular Java 21 / Spring Boot application source
└── tests/                     # JUnit 5 unit, Spring Boot integration & jqwik invariant suites
```

---

## One-Command Execution Routine (< 3 minutes)

### Native Execution (No Docker Required)

Requires **Java 21** and **Maven 3.9+**:

```bash
make run
```

This single command compiles the pinned project, packages the executable JAR, runs end-to-end valuation on `data/sample-evaluation.json` (Fixed, Zero-Coupon, Step-Up, Floating, Amortizing, and Short-Stub bonds), solves demand-elasticity clearing price/yield, persists SQL audit records, benchmarks sequential vs. parallel throughput across 2,000 synthetic bonds, and verifies all runtime invariants.

### Container Execution (Optional)

```bash
docker build -t yubi-bond-pricing:1.0.0 . && docker run --rm yubi-bond-pricing:1.0.0
```

### Automated Test & Invariant Suite

```bash
make test
```

### REST API Server Mode

```bash
make serve
```

Key endpoints exposed on port `8080`:
- `POST /api/v1/bonds/price` — Price a bond from flat YTM or active yield curve + Z-spread (persists audit log)
- `POST /api/v1/bonds/ytm` — Solve deterministic YTM from clean or dirty price
- `POST /api/v1/bonds/batch-price` — Concurrent batch valuation with `p50`/`p95`/`p99` latency metrics
- `POST /api/v1/elasticity/analyze` — OLS order-book demand elasticity calibration & clearing price/yield
- `GET /api/v1/market-data/snapshot` & `PUT /api/v1/market-data/curve` — Atomic market curve updates
- `GET /api/v1/audit` — Query persisted SQL valuation audit trail
