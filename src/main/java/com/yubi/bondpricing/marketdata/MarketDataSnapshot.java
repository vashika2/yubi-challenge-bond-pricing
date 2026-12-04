package com.yubi.bondpricing.marketdata;

import java.time.LocalDate;
import java.util.Map;

/**
 * Immutable point-in-time market data snapshot for lock-free concurrent pricing.
 */
public record MarketDataSnapshot(
        String snapshotId,
        LocalDate valuationDate,
        Map<String, YieldCurve> curvesByCurrency
) {
    public MarketDataSnapshot {
        curvesByCurrency = curvesByCurrency == null ? Map.of() : Map.copyOf(curvesByCurrency);
    }

    public YieldCurve curveFor(String currency) {
        YieldCurve curve = curvesByCurrency.get(currency);
        if (curve != null) {
            return curve;
        }
        return curvesByCurrency.getOrDefault("INR", YieldCurve.defaultInrSovereignCurve());
    }
}
