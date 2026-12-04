package com.yubi.bondpricing.elasticity;

import com.yubi.bondpricing.domain.BondTermSheet;
import com.yubi.bondpricing.domain.DomainException;
import com.yubi.bondpricing.domain.FinancialMath;
import com.yubi.bondpricing.pricing.BondPricingEngine;
import com.yubi.bondpricing.pricing.BondValuationResult;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Dynamic Price Elasticity of Demand engine for primary bond issuance and order-book clearing.
 * Calibrates log-log demand curves via OLS and links clearing prices to bond yields.
 */
@Service
public class PriceElasticityEngine {

    public record DemandObservation(BigDecimal cleanPricePer100, BigDecimal demandNotional) {
        public DemandObservation {
            if (cleanPricePer100 == null || cleanPricePer100.compareTo(BigDecimal.ZERO) <= 0) {
                throw new DomainException("cleanPricePer100 must be strictly positive");
            }
            if (demandNotional == null || demandNotional.compareTo(BigDecimal.ZERO) <= 0) {
                throw new DomainException("demandNotional must be strictly positive");
            }
        }
    }

    public record ElasticityCalibration(
            BigDecimal priceElasticity,
            BigDecimal logIntercept,
            BigDecimal referencePricePer100,
            BigDecimal referenceDemandNotional,
            BigDecimal rSquared,
            List<BigDecimal> arcElasticities
    ) {
        public BigDecimal predictDemand(BigDecimal cleanPricePer100) {
            if (cleanPricePer100 == null || cleanPricePer100.compareTo(BigDecimal.ZERO) <= 0) {
                throw new DomainException("Price must be positive for demand prediction");
            }
            BigDecimal ratio = FinancialMath.div(cleanPricePer100, referencePricePer100);
            BigDecimal factor = FinancialMath.pow(ratio, priceElasticity);
            return referenceDemandNotional.multiply(factor, FinancialMath.CALC_MC);
        }
    }

    public record ClearingPointResult(
            String instrumentId,
            BigDecimal calibratedElasticity,
            BigDecimal rSquared,
            BigDecimal targetIssuanceNotional,
            BigDecimal clearingCleanPricePer100,
            BigDecimal clearingYieldToMaturity,
            BigDecimal predictedDemandAtClearing,
            BigDecimal marginalIssuanceProceedsRatio,
            List<DemandShockPoint> yieldShockCurve
    ) {
    }

    public record DemandShockPoint(
            BigDecimal yieldShockBps,
            BigDecimal yieldToMaturity,
            BigDecimal cleanPricePer100,
            BigDecimal predictedDemandNotional,
            BigDecimal proceedsNotional
    ) {
    }

    private final BondPricingEngine pricingEngine;

    public PriceElasticityEngine(BondPricingEngine pricingEngine) {
        this.pricingEngine = pricingEngine;
    }

    /**
     * Dynamically calibrates log-log demand model ln(Q) = a + epsilon * ln(P) via OLS.
     */
    public ElasticityCalibration calibrateFromQuotes(List<DemandObservation> observations) {
        if (observations == null || observations.size() < 2) {
            throw new DomainException("At least 2 demand observations are required for elasticity calibration");
        }

        List<DemandObservation> sorted = observations.stream()
                .sorted(Comparator.comparing(DemandObservation::cleanPricePer100))
                .toList();

        int n = sorted.size();
        BigDecimal nDec = BigDecimal.valueOf(n);
        BigDecimal sumX = BigDecimal.ZERO;
        BigDecimal sumY = BigDecimal.ZERO;

        List<BigDecimal> xs = new ArrayList<>(n);
        List<BigDecimal> ys = new ArrayList<>(n);
        for (DemandObservation obs : sorted) {
            BigDecimal x = FinancialMath.ln(obs.cleanPricePer100());
            BigDecimal y = FinancialMath.ln(obs.demandNotional());
            xs.add(x);
            ys.add(y);
            sumX = sumX.add(x, FinancialMath.CALC_MC);
            sumY = sumY.add(y, FinancialMath.CALC_MC);
        }

        BigDecimal meanX = FinancialMath.div(sumX, nDec);
        BigDecimal meanY = FinancialMath.div(sumY, nDec);

        BigDecimal sxx = BigDecimal.ZERO;
        BigDecimal sxy = BigDecimal.ZERO;
        BigDecimal syy = BigDecimal.ZERO;
        for (int i = 0; i < n; i++) {
            BigDecimal dx = xs.get(i).subtract(meanX, FinancialMath.CALC_MC);
            BigDecimal dy = ys.get(i).subtract(meanY, FinancialMath.CALC_MC);
            sxx = sxx.add(dx.multiply(dx, FinancialMath.CALC_MC), FinancialMath.CALC_MC);
            sxy = sxy.add(dx.multiply(dy, FinancialMath.CALC_MC), FinancialMath.CALC_MC);
            syy = syy.add(dy.multiply(dy, FinancialMath.CALC_MC), FinancialMath.CALC_MC);
        }

        if (sxx.compareTo(BigDecimal.ZERO) == 0) {
            throw new DomainException("Observations must contain at least two distinct prices");
        }

        BigDecimal elasticity = FinancialMath.div(sxy, sxx);
        BigDecimal intercept = meanY.subtract(elasticity.multiply(meanX, FinancialMath.CALC_MC), FinancialMath.CALC_MC);

        BigDecimal rSquared = BigDecimal.ONE;
        if (syy.compareTo(BigDecimal.ZERO) > 0) {
            BigDecimal sse = BigDecimal.ZERO;
            for (int i = 0; i < n; i++) {
                BigDecimal pred = intercept.add(elasticity.multiply(xs.get(i), FinancialMath.CALC_MC), FinancialMath.CALC_MC);
                BigDecimal err = ys.get(i).subtract(pred, FinancialMath.CALC_MC);
                sse = sse.add(err.multiply(err, FinancialMath.CALC_MC), FinancialMath.CALC_MC);
            }
            rSquared = BigDecimal.ONE.subtract(FinancialMath.div(sse, syy), FinancialMath.CALC_MC)
                    .max(BigDecimal.ZERO)
                    .min(BigDecimal.ONE);
        }

        List<BigDecimal> arcElasticities = new ArrayList<>();
        for (int i = 1; i < sorted.size(); i++) {
            DemandObservation o1 = sorted.get(i - 1);
            DemandObservation o2 = sorted.get(i);
            if (o1.cleanPricePer100().compareTo(o2.cleanPricePer100()) == 0) {
                continue;
            }
            BigDecimal qMid = FinancialMath.div(o1.demandNotional().add(o2.demandNotional(), FinancialMath.CALC_MC), FinancialMath.TWO);
            BigDecimal pMid = FinancialMath.div(o1.cleanPricePer100().add(o2.cleanPricePer100(), FinancialMath.CALC_MC), FinancialMath.TWO);
            BigDecimal pctQ = FinancialMath.div(o2.demandNotional().subtract(o1.demandNotional(), FinancialMath.CALC_MC), qMid);
            BigDecimal pctP = FinancialMath.div(o2.cleanPricePer100().subtract(o1.cleanPricePer100(), FinancialMath.CALC_MC), pMid);
            arcElasticities.add(FinancialMath.roundOutput(FinancialMath.div(pctQ, pctP)));
        }

        BigDecimal refPrice = sorted.get(n / 2).cleanPricePer100();
        BigDecimal refDemand = FinancialMath.exp(
                intercept.add(elasticity.multiply(FinancialMath.ln(refPrice), FinancialMath.CALC_MC), FinancialMath.CALC_MC)
        );

        return new ElasticityCalibration(
                FinancialMath.roundOutput(elasticity),
                FinancialMath.roundOutput(intercept),
                FinancialMath.roundPrice(refPrice),
                FinancialMath.roundPrice(refDemand),
                FinancialMath.roundOutput(rSquared),
                arcElasticities
        );
    }

    /**
     * Solves exact market-clearing price and yield for a target issuance notional.
     */
    public ClearingPointResult solveClearingPoint(
            BondTermSheet bond,
            LocalDate settlementDate,
            List<DemandObservation> quotes,
            BigDecimal targetIssuanceNotional
    ) {
        if (targetIssuanceNotional == null || targetIssuanceNotional.compareTo(BigDecimal.ZERO) <= 0) {
            throw new DomainException("targetIssuanceNotional must be strictly positive");
        }
        ElasticityCalibration cal = calibrateFromQuotes(quotes);
        if (cal.priceElasticity().compareTo(BigDecimal.ZERO) >= 0) {
            throw new DomainException("Calibrated price elasticity must be negative for downward-sloping demand, got: "
                    + cal.priceElasticity());
        }

        // P* = P_ref * (Q_target / Q_ref)^(1 / epsilon)
        BigDecimal demandRatio = FinancialMath.div(targetIssuanceNotional, cal.referenceDemandNotional());
        BigDecimal invElasticity = FinancialMath.div(BigDecimal.ONE, cal.priceElasticity());
        BigDecimal clearingCleanPer100 = cal.referencePricePer100()
                .multiply(FinancialMath.pow(demandRatio, invElasticity), FinancialMath.CALC_MC);

        BigDecimal targetCleanTotal = clearingCleanPer100
                .multiply(bond.faceValue(), FinancialMath.CALC_MC)
                .divide(FinancialMath.HUNDRED, FinancialMath.CALC_MC);
        BondValuationResult clearingVal = pricingEngine.solveYieldToMaturity(bond, settlementDate, targetCleanTotal, true);

        BigDecimal predictedAtClearing = cal.predictDemand(clearingCleanPer100);
        BigDecimal marginalProceedsRatio = BigDecimal.ONE.add(invElasticity, FinancialMath.CALC_MC);

        int[] shockBpsLadder = {-100, -50, -25, 0, 25, 50, 100};
        List<DemandShockPoint> grid = new ArrayList<>(shockBpsLadder.length);
        for (int bps : shockBpsLadder) {
            BigDecimal shock = BigDecimal.valueOf(bps);
            BigDecimal shockedYield = clearingVal.yieldToMaturity().add(FinancialMath.bpsToDecimal(shock), FinancialMath.CALC_MC);
            if (shockedYield.compareTo(BigDecimal.valueOf(-bond.frequency().effectiveCompoundingPeriods())) <= 0) {
                continue;
            }
            BondValuationResult val = pricingEngine.priceFromYield(bond, settlementDate, shockedYield);
            BigDecimal demand = cal.predictDemand(val.cleanPricePer100());
            BigDecimal proceeds = demand.multiply(FinancialMath.div(val.cleanPricePer100(), FinancialMath.HUNDRED), FinancialMath.CALC_MC);
            grid.add(new DemandShockPoint(
                    shock,
                    val.yieldToMaturity(),
                    val.cleanPricePer100(),
                    FinancialMath.roundPrice(demand),
                    FinancialMath.roundPrice(proceeds)
            ));
        }

        return new ClearingPointResult(
                bond.instrumentId(),
                cal.priceElasticity(),
                cal.rSquared(),
                FinancialMath.roundPrice(targetIssuanceNotional),
                FinancialMath.roundPrice(clearingCleanPer100),
                clearingVal.yieldToMaturity(),
                FinancialMath.roundPrice(predictedAtClearing),
                FinancialMath.roundOutput(marginalProceedsRatio),
                grid
        );
    }
}
