package com.yubi.bondpricing.api;

import com.yubi.bondpricing.domain.BondTermSheet;
import com.yubi.bondpricing.elasticity.PriceElasticityEngine;
import com.yubi.bondpricing.engine.BatchPricingService;
import com.yubi.bondpricing.marketdata.MarketDataRegistry;
import com.yubi.bondpricing.marketdata.YieldCurve;
import com.yubi.bondpricing.persistence.PricingAuditEntity;
import com.yubi.bondpricing.persistence.PricingAuditRepository;
import com.yubi.bondpricing.pricing.BondPricingEngine;
import com.yubi.bondpricing.pricing.BondValuationResult;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

/**
 * REST endpoints for single/batch bond valuation, YTM solving, demand elasticity, and audit history.
 */
@RestController
@RequestMapping("/api/v1")
public class ValuationController {

    private final BondPricingEngine pricingEngine;
    private final BatchPricingService batchPricingService;
    private final PriceElasticityEngine elasticityEngine;
    private final MarketDataRegistry marketDataRegistry;
    private final PricingAuditRepository auditRepository;

    public ValuationController(
            BondPricingEngine pricingEngine,
            BatchPricingService batchPricingService,
            PriceElasticityEngine elasticityEngine,
            MarketDataRegistry marketDataRegistry,
            PricingAuditRepository auditRepository
    ) {
        this.pricingEngine = pricingEngine;
        this.batchPricingService = batchPricingService;
        this.elasticityEngine = elasticityEngine;
        this.marketDataRegistry = marketDataRegistry;
        this.auditRepository = auditRepository;
    }

    @PostMapping("/bonds/price")
    public BondValuationResult priceBond(@Valid @RequestBody ApiDtos.PriceBondRequest request) {
        BondTermSheet termSheet = request.bond().toDomain();
        BondValuationResult valuation;
        if (request.yield() != null) {
            valuation = pricingEngine.priceFromYield(termSheet, request.settlementDate(), request.yield());
        } else {
            YieldCurve curve = marketDataRegistry.current().curveFor(termSheet.currency());
            valuation = pricingEngine.priceFromCurve(termSheet, request.settlementDate(), curve, request.zSpreadBps());
        }

        auditRepository.save(new PricingAuditEntity(
                valuation.instrumentId(),
                valuation.settlementDate(),
                valuation.dirtyPrice(),
                valuation.cleanPrice(),
                valuation.accruedInterest(),
                valuation.yieldToMaturity(),
                valuation.dv01(),
                valuation.computeTimeNanos(),
                Instant.now()
        ));
        return valuation;
    }

    @PostMapping("/bonds/ytm")
    public BondValuationResult solveYieldToMaturity(@Valid @RequestBody ApiDtos.SolveYtmRequest request) {
        BondTermSheet termSheet = request.bond().toDomain();
        return pricingEngine.solveYieldToMaturity(
                termSheet, request.settlementDate(), request.targetPrice(), request.cleanPrice());
    }

    @PostMapping("/bonds/batch-price")
    public BatchPricingService.BatchPricingResponse batchPrice(@Valid @RequestBody ApiDtos.BatchPriceRequest request) {
        List<BatchPricingService.BatchPricingItem> items = request.items().stream()
                .map(item -> new BatchPricingService.BatchPricingItem(
                        item.bond().toDomain(),
                        item.settlementDate(),
                        item.yield(),
                        item.zSpreadBps()
                ))
                .toList();
        if (request.workerThreads() != null && request.workerThreads() > 0) {
            return batchPricingService.priceBatchParallel(items, request.workerThreads());
        }
        return batchPricingService.priceBatchParallel(items);
    }

    @PostMapping("/elasticity/analyze")
    public PriceElasticityEngine.ClearingPointResult analyzeElasticity(@Valid @RequestBody ApiDtos.ElasticityRequest request) {
        return elasticityEngine.solveClearingPoint(
                request.bond().toDomain(),
                request.settlementDate(),
                request.demandQuotes(),
                request.targetIssuanceNotional()
        );
    }

    @GetMapping("/audit")
    public List<PricingAuditEntity> recentAuditLogs() {
        return auditRepository.findTop50ByOrderByPricedAtDesc();
    }
}
