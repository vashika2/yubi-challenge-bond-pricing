package com.yubi.bondpricing.api;

import com.yubi.bondpricing.marketdata.MarketDataRegistry;
import com.yubi.bondpricing.marketdata.MarketDataSnapshot;
import com.yubi.bondpricing.marketdata.YieldCurve;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

/**
 * REST endpoints for inspecting and atomically updating market data yield curves.
 */
@RestController
@RequestMapping("/api/v1/market-data")
public class MarketDataController {

    private final MarketDataRegistry registry;

    public MarketDataController(MarketDataRegistry registry) {
        this.registry = registry;
    }

    @GetMapping("/snapshot")
    public MarketDataSnapshot getSnapshot() {
        return registry.current();
    }

    @PutMapping("/curve")
    public MarketDataSnapshot updateCurve(@Valid @RequestBody ApiDtos.UpdateCurveRequest request) {
        MarketDataSnapshot current = registry.current();
        Map<String, YieldCurve> updated = new HashMap<>(current.curvesByCurrency());
        updated.put(request.currency(), new YieldCurve(request.curveId(), request.knots()));
        MarketDataSnapshot next = new MarketDataSnapshot(request.snapshotId(), request.valuationDate(), updated);
        return registry.updateSnapshot(next);
    }
}
