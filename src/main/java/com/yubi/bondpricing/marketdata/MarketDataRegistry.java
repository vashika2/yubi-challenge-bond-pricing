package com.yubi.bondpricing.marketdata;

import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Thread-safe atomic market data snapshot registry ensuring tear-free reads across worker threads.
 */
@Component
public class MarketDataRegistry {

    private final AtomicReference<MarketDataSnapshot> currentSnapshot;

    public MarketDataRegistry() {
        MarketDataSnapshot initial = new MarketDataSnapshot(
                "SNAP-DEFAULT-001",
                LocalDate.of(2026, 12, 1),
                Map.of("INR", YieldCurve.defaultInrSovereignCurve())
        );
        this.currentSnapshot = new AtomicReference<>(initial);
    }

    public MarketDataSnapshot current() {
        return currentSnapshot.get();
    }

    public MarketDataSnapshot updateSnapshot(MarketDataSnapshot newSnapshot) {
        currentSnapshot.set(newSnapshot);
        return newSnapshot;
    }
}
