package com.yubi.bondpricing.engine;

import com.yubi.bondpricing.domain.BondTermSheet;
import com.yubi.bondpricing.marketdata.MarketDataRegistry;
import com.yubi.bondpricing.marketdata.MarketDataSnapshot;
import com.yubi.bondpricing.pricing.BondPricingEngine;
import com.yubi.bondpricing.pricing.BondValuationResult;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * High-throughput, deterministic parallel batch bond pricing engine.
 * Captures a single lock-free MarketDataSnapshot per batch and preserves exact input ordering.
 */
@Service
public class BatchPricingService {

    public record BatchPricingItem(
            BondTermSheet bond,
            LocalDate settlementDate,
            BigDecimal yield,
            BigDecimal zSpreadBps
    ) {
    }

    public record LatencyStats(
            int totalBonds,
            int workerThreads,
            double totalWallMillis,
            double throughputBondsPerSec,
            double p50Micros,
            double p95Micros,
            double p99Micros,
            double maxMicros
    ) {
    }

    public record BatchPricingResponse(
            String snapshotId,
            LatencyStats latencyStats,
            List<BondValuationResult> results
    ) {
    }

    private final BondPricingEngine pricingEngine;
    private final MarketDataRegistry marketDataRegistry;

    public BatchPricingService(BondPricingEngine pricingEngine, MarketDataRegistry marketDataRegistry) {
        this.pricingEngine = pricingEngine;
        this.marketDataRegistry = marketDataRegistry;
    }

    public BatchPricingResponse priceBatchSequential(List<BatchPricingItem> items) {
        MarketDataSnapshot snapshot = marketDataRegistry.current();
        long wallStart = System.nanoTime();
        List<BondValuationResult> results = new ArrayList<>(items.size());
        long[] latencies = new long[items.size()];

        for (int i = 0; i < items.size(); i++) {
            BondValuationResult res = priceSingleItem(items.get(i), snapshot);
            results.add(res);
            latencies[i] = res.computeTimeNanos();
        }
        long wallElapsed = System.nanoTime() - wallStart;
        return new BatchPricingResponse(snapshot.snapshotId(), computeStats(items.size(), 1, wallElapsed, latencies), results);
    }

    public BatchPricingResponse priceBatchParallel(List<BatchPricingItem> items) {
        int threads = Math.max(2, Runtime.getRuntime().availableProcessors());
        return priceBatchParallel(items, threads);
    }

    public BatchPricingResponse priceBatchParallel(List<BatchPricingItem> items, int workerThreads) {
        if (items.isEmpty()) {
            return new BatchPricingResponse(
                    marketDataRegistry.current().snapshotId(),
                    new LatencyStats(0, workerThreads, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0),
                    List.of()
            );
        }

        MarketDataSnapshot snapshot = marketDataRegistry.current();
        int threads = Math.max(1, Math.min(workerThreads, items.size()));
        long wallStart = System.nanoTime();

        BondValuationResult[] orderedResults = new BondValuationResult[items.size()];
        long[] latencies = new long[items.size()];

        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            int chunkSize = Math.max(1, (items.size() + threads - 1) / threads);
            List<Callable<Void>> tasks = new ArrayList<>();

            for (int start = 0; start < items.size(); start += chunkSize) {
                int from = start;
                int to = Math.min(items.size(), start + chunkSize);
                tasks.add(() -> {
                    for (int idx = from; idx < to; idx++) {
                        BondValuationResult res = priceSingleItem(items.get(idx), snapshot);
                        orderedResults[idx] = res;
                        latencies[idx] = res.computeTimeNanos();
                    }
                    return null;
                });
            }

            List<Future<Void>> futures = pool.invokeAll(tasks);
            for (Future<Void> future : futures) {
                future.get();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Batch pricing interrupted", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IllegalStateException("Batch pricing execution failure", cause);
        }

        long wallElapsed = System.nanoTime() - wallStart;
        return new BatchPricingResponse(
                snapshot.snapshotId(),
                computeStats(items.size(), threads, wallElapsed, latencies),
                List.of(orderedResults)
        );
    }

    private BondValuationResult priceSingleItem(BatchPricingItem item, MarketDataSnapshot snapshot) {
        if (item.yield() != null) {
            return pricingEngine.priceFromYield(item.bond(), item.settlementDate(), item.yield());
        }
        return pricingEngine.priceFromCurve(
                item.bond(),
                item.settlementDate(),
                snapshot.curveFor(item.bond().currency()),
                item.zSpreadBps()
        );
    }

    private LatencyStats computeStats(int count, int threads, long wallNanos, long[] latencies) {
        if (count == 0) {
            return new LatencyStats(0, threads, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0);
        }
        Arrays.sort(latencies);
        double wallMs = wallNanos / 1_000_000.0;
        double throughput = wallNanos > 0 ? (count * 1_000_000_000.0) / wallNanos : 0.0;

        return new LatencyStats(
                count,
                threads,
                round2(wallMs),
                round2(throughput),
                round2(percentile(latencies, 0.50) / 1_000.0),
                round2(percentile(latencies, 0.95) / 1_000.0),
                round2(percentile(latencies, 0.99) / 1_000.0),
                round2(latencies[latencies.length - 1] / 1_000.0)
        );
    }

    private static double percentile(long[] sorted, double p) {
        int idx = (int) Math.ceil(p * sorted.length) - 1;
        return sorted[Math.max(0, Math.min(sorted.length - 1, idx))];
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
