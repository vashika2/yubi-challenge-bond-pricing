package com.yubi.bondpricing;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yubi.bondpricing.api.ApiDtos;
import com.yubi.bondpricing.conventions.BusinessDayConvention;
import com.yubi.bondpricing.conventions.DayCountConvention;
import com.yubi.bondpricing.domain.BondTermSheet;
import com.yubi.bondpricing.domain.CouponType;
import com.yubi.bondpricing.domain.FinancialMath;
import com.yubi.bondpricing.domain.Frequency;
import com.yubi.bondpricing.elasticity.PriceElasticityEngine;
import com.yubi.bondpricing.engine.BatchPricingService;
import com.yubi.bondpricing.marketdata.MarketDataRegistry;
import com.yubi.bondpricing.marketdata.MarketDataSnapshot;
import com.yubi.bondpricing.marketdata.YieldCurve;
import com.yubi.bondpricing.persistence.PricingAuditEntity;
import com.yubi.bondpricing.persistence.PricingAuditRepository;
import com.yubi.bondpricing.pricing.BondPricingEngine;
import com.yubi.bondpricing.pricing.BondValuationResult;
import com.yubi.bondpricing.schedule.CashFlow;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;

import java.io.File;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * End-to-end CLI evaluation & benchmark runner invoked via `--eval=<path>`.
 * Validates financial invariants across diverse term sheets, runs elasticity clearing,
 * persists audit records, and benchmarks sequential vs parallel throughput.
 */
@Component
public class EvaluationRunner implements ApplicationRunner {

    public record EvaluationPayload(
            LocalDate valuationDate,
            String curveId,
            List<YieldCurve.Knot> yieldCurveKnots,
            List<SampleBondEntry> sampleBonds,
            ElasticityCase elasticityCase,
            int benchmarkPortfolioSize
    ) {
    }

    public record SampleBondEntry(
            ApiDtos.TermSheetDto bond,
            LocalDate settlementDate,
            BigDecimal yield,
            BigDecimal zSpreadBps
    ) {
    }

    public record ElasticityCase(
            ApiDtos.TermSheetDto bond,
            LocalDate settlementDate,
            List<PriceElasticityEngine.DemandObservation> demandQuotes,
            BigDecimal targetIssuanceNotional
    ) {
    }

    private final BondPricingEngine pricingEngine;
    private final BatchPricingService batchPricingService;
    private final PriceElasticityEngine elasticityEngine;
    private final MarketDataRegistry marketDataRegistry;
    private final PricingAuditRepository auditRepository;
    private final ObjectMapper objectMapper;
    private final ConfigurableApplicationContext context;

    public EvaluationRunner(
            BondPricingEngine pricingEngine,
            BatchPricingService batchPricingService,
            PriceElasticityEngine elasticityEngine,
            MarketDataRegistry marketDataRegistry,
            PricingAuditRepository auditRepository,
            ObjectMapper objectMapper,
            ConfigurableApplicationContext context
    ) {
        this.pricingEngine = pricingEngine;
        this.batchPricingService = batchPricingService;
        this.elasticityEngine = elasticityEngine;
        this.marketDataRegistry = marketDataRegistry;
        this.auditRepository = auditRepository;
        this.objectMapper = objectMapper;
        this.context = context;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        if (!args.containsOption("eval")) {
            return;
        }

        List<String> values = args.getOptionValues("eval");
        String path = (values == null || values.isEmpty() || values.getFirst().isBlank())
                ? "data/sample-evaluation.json"
                : values.getFirst();

        File file = new File(path);
        if (!file.exists()) {
            throw new IllegalArgumentException("Evaluation dataset not found: " + file.getAbsolutePath());
        }

        EvaluationPayload payload = objectMapper.readValue(file, EvaluationPayload.class);
        YieldCurve curve = new YieldCurve(payload.curveId(), payload.yieldCurveKnots());
        marketDataRegistry.updateSnapshot(new MarketDataSnapshot(
                "EVAL-SNAP-001",
                payload.valuationDate(),
                Map.of("INR", curve)
        ));

        System.out.println("=================================================================");
        System.out.println(" YUBI HIGH-PRECISION BOND PRICING ENGINE — END-TO-END EVALUATION ");
        System.out.println("=================================================================");
        System.out.printf("Valuation Date : %s | Curve: %s (%d knots)%n",
                payload.valuationDate(), curve.curveId(), curve.knots().size());
        System.out.println();

        for (SampleBondEntry entry : payload.sampleBonds()) {
            BondTermSheet bond = entry.bond().toDomain();
            BondValuationResult res = entry.yield() != null
                    ? pricingEngine.priceFromYield(bond, entry.settlementDate(), entry.yield())
                    : pricingEngine.priceFromCurve(bond, entry.settlementDate(), curve, entry.zSpreadBps());

            verifyBondInvariants(bond, res);

            auditRepository.save(new PricingAuditEntity(
                    res.instrumentId(),
                    res.settlementDate(),
                    res.dirtyPrice(),
                    res.cleanPrice(),
                    res.accruedInterest(),
                    res.yieldToMaturity(),
                    res.dv01(),
                    res.computeTimeNanos(),
                    Instant.now()
            ));

            System.out.printf("[%-16s | %-10s | %-12s] Dirty=%12s Clean=%12s Accrued=%10s YTM=%8s%% ModDur=%6s DV01=%9s%n",
                    bond.instrumentId(),
                    bond.couponType(),
                    bond.dayCountConvention(),
                    res.dirtyPricePer100(),
                    res.cleanPricePer100(),
                    res.accruedInterest(),
                    res.yieldToMaturity().multiply(FinancialMath.HUNDRED).setScale(4, FinancialMath.OUTPUT_ROUNDING),
                    res.modifiedDuration().setScale(4, FinancialMath.OUTPUT_ROUNDING),
                    res.dv01());
        }

        System.out.println();
        ElasticityCase ec = payload.elasticityCase();
        PriceElasticityEngine.ClearingPointResult clearing = elasticityEngine.solveClearingPoint(
                ec.bond().toDomain(),
                ec.settlementDate(),
                ec.demandQuotes(),
                ec.targetIssuanceNotional()
        );
        System.out.printf("Price Elasticity Calibration [%s]: epsilon=%s | R^2=%s | Target=%s%n",
                clearing.instrumentId(),
                clearing.calibratedElasticity(),
                clearing.rSquared(),
                clearing.targetIssuanceNotional());
        System.out.printf("  -> Clearing Clean Price/100=%s | Clearing YTM=%s%% | Predicted Demand=%s%n",
                clearing.clearingCleanPricePer100(),
                clearing.clearingYieldToMaturity().multiply(FinancialMath.HUNDRED).setScale(4, FinancialMath.OUTPUT_ROUNDING),
                clearing.predictedDemandAtClearing());

        System.out.println();
        int portfolioSize = Math.max(200, payload.benchmarkPortfolioSize());
        List<BatchPricingService.BatchPricingItem> portfolio = generateSyntheticPortfolio(portfolioSize, payload.valuationDate());

        // Warmup JVM JIT on small slice
        batchPricingService.priceBatchParallel(portfolio.subList(0, Math.min(100, portfolio.size())));

        BatchPricingService.BatchPricingResponse seq = batchPricingService.priceBatchSequential(portfolio);
        BatchPricingService.BatchPricingResponse par = batchPricingService.priceBatchParallel(portfolio);
        verifyDeterministicParity(seq.results(), par.results());

        double speedup = par.latencyStats().totalWallMillis() > 0
                ? seq.latencyStats().totalWallMillis() / par.latencyStats().totalWallMillis()
                : 1.0;

        System.out.printf("Throughput Benchmark (%d diverse bonds):%n", portfolioSize);
        System.out.printf("  Sequential (1 thread)   : %8.2f ms | %10.2f bonds/sec | p50=%.2fus p95=%.2fus p99=%.2fus%n",
                seq.latencyStats().totalWallMillis(),
                seq.latencyStats().throughputBondsPerSec(),
                seq.latencyStats().p50Micros(),
                seq.latencyStats().p95Micros(),
                seq.latencyStats().p99Micros());
        System.out.printf("  Parallel (%2d threads)   : %8.2f ms | %10.2f bonds/sec | p50=%.2fus p95=%.2fus p99=%.2fus | Speedup=%.2fx%n",
                par.latencyStats().workerThreads(),
                par.latencyStats().totalWallMillis(),
                par.latencyStats().throughputBondsPerSec(),
                par.latencyStats().p50Micros(),
                par.latencyStats().p95Micros(),
                par.latencyStats().p99Micros(),
                speedup);
        System.out.printf("  SQL Audit Rows Persisted: %d%n", auditRepository.count());
        System.out.println("  ALL RUNTIME INVARIANTS & DETERMINISTIC PARITY CHECKS PASSED.");
        System.out.println("=================================================================");

        int exitCode = SpringApplication.exit(context, () -> 0);
        System.exit(exitCode);
    }

    private void verifyBondInvariants(BondTermSheet bond, BondValuationResult res) {
        BigDecimal diff = res.dirtyPrice().subtract(res.cleanPrice().add(res.accruedInterest())).abs();
        if (diff.compareTo(new BigDecimal("0.000010")) > 0) {
            throw new IllegalStateException("Clean + Accrued != Dirty for " + bond.instrumentId() + ": diff=" + diff);
        }

        List<CashFlow> fullSchedule = pricingEngine.generateSchedule(bond);
        BigDecimal principalSum = fullSchedule.stream()
                .map(CashFlow::principalAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (principalSum.subtract(bond.faceValue()).abs().compareTo(new BigDecimal("0.0001")) > 0) {
            throw new IllegalStateException("Principal conservation violated for " + bond.instrumentId());
        }

        BondValuationResult roundTrip = pricingEngine.solveYieldToMaturity(
                bond, res.settlementDate(), res.cleanPrice(), true);
        if (roundTrip.yieldToMaturity().subtract(res.yieldToMaturity()).abs().compareTo(new BigDecimal("0.00001")) > 0) {
            throw new IllegalStateException("YTM round-trip mismatch for " + bond.instrumentId());
        }
    }

    private void verifyDeterministicParity(List<BondValuationResult> seq, List<BondValuationResult> par) {
        if (seq.size() != par.size()) {
            throw new IllegalStateException("Batch size mismatch");
        }
        for (int i = 0; i < seq.size(); i++) {
            if (seq.get(i).dirtyPrice().compareTo(par.get(i).dirtyPrice()) != 0
                    || seq.get(i).yieldToMaturity().compareTo(par.get(i).yieldToMaturity()) != 0) {
                throw new IllegalStateException("Non-deterministic parallel mismatch at index " + i);
            }
        }
    }

    private List<BatchPricingService.BatchPricingItem> generateSyntheticPortfolio(int count, LocalDate valuationDate) {
        Random rng = new Random(42L);
        DayCountConvention[] dccs = DayCountConvention.values();
        Frequency[] freqs = {Frequency.ANNUAL, Frequency.SEMI_ANNUAL, Frequency.QUARTERLY};
        List<BatchPricingService.BatchPricingItem> items = new ArrayList<>(count);

        for (int i = 0; i < count; i++) {
            int years = 3 + rng.nextInt(15);
            LocalDate issue = valuationDate.minusMonths(3L + rng.nextInt(24));
            LocalDate maturity = issue.plusYears(years);
            BigDecimal coupon = BigDecimal.valueOf(550 + rng.nextInt(450)).divide(BigDecimal.valueOf(10_000));
            BigDecimal yield = BigDecimal.valueOf(580 + rng.nextInt(420)).divide(BigDecimal.valueOf(10_000));
            CouponType type = (i % 10 == 0) ? CouponType.ZERO_COUPON : (i % 7 == 0 ? CouponType.AMORTIZING : CouponType.FIXED);
            Frequency freq = (type == CouponType.ZERO_COUPON) ? Frequency.ZERO : freqs[i % freqs.length];

            BondTermSheet bond = new BondTermSheet(
                    "BENCH-" + String.format("%05d", i),
                    "INE000" + String.format("%06d", i),
                    "Corporate Issuer " + (i % 25),
                    "INR",
                    BigDecimal.valueOf(100_000),
                    coupon,
                    type,
                    freq,
                    dccs[i % dccs.length],
                    BusinessDayConvention.MODIFIED_FOLLOWING,
                    issue,
                    maturity,
                    null,
                    null,
                    null,
                    null,
                    null
            );
            items.add(new BatchPricingService.BatchPricingItem(bond, valuationDate, yield, null));
        }
        return items;
    }
}
