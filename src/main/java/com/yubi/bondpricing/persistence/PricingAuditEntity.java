package com.yubi.bondpricing.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * Relational audit log entity for persisted bond valuations.
 */
@Entity
@Table(
        name = "pricing_audit_log",
        indexes = @Index(name = "idx_audit_instrument_ts", columnList = "instrument_id, priced_at")
)
public class PricingAuditEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "instrument_id", nullable = false, length = 64)
    private String instrumentId;

    @Column(name = "settlement_date", nullable = false)
    private LocalDate settlementDate;

    @Column(name = "dirty_price", nullable = false, precision = 20, scale = 6)
    private BigDecimal dirtyPrice;

    @Column(name = "clean_price", nullable = false, precision = 20, scale = 6)
    private BigDecimal cleanPrice;

    @Column(name = "accrued_interest", nullable = false, precision = 20, scale = 6)
    private BigDecimal accruedInterest;

    @Column(name = "yield_to_maturity", nullable = false, precision = 18, scale = 8)
    private BigDecimal yieldToMaturity;

    @Column(name = "dv01", nullable = false, precision = 20, scale = 6)
    private BigDecimal dv01;

    @Column(name = "compute_nanos", nullable = false)
    private long computeNanos;

    @Column(name = "priced_at", nullable = false)
    private Instant pricedAt;

    protected PricingAuditEntity() {
    }

    public PricingAuditEntity(
            String instrumentId,
            LocalDate settlementDate,
            BigDecimal dirtyPrice,
            BigDecimal cleanPrice,
            BigDecimal accruedInterest,
            BigDecimal yieldToMaturity,
            BigDecimal dv01,
            long computeNanos,
            Instant pricedAt
    ) {
        this.instrumentId = instrumentId;
        this.settlementDate = settlementDate;
        this.dirtyPrice = dirtyPrice;
        this.cleanPrice = cleanPrice;
        this.accruedInterest = accruedInterest;
        this.yieldToMaturity = yieldToMaturity;
        this.dv01 = dv01;
        this.computeNanos = computeNanos;
        this.pricedAt = pricedAt;
    }

    public Long getId() {
        return id;
    }

    public String getInstrumentId() {
        return instrumentId;
    }

    public LocalDate getSettlementDate() {
        return settlementDate;
    }

    public BigDecimal getDirtyPrice() {
        return dirtyPrice;
    }

    public BigDecimal getCleanPrice() {
        return cleanPrice;
    }

    public BigDecimal getAccruedInterest() {
        return accruedInterest;
    }

    public BigDecimal getYieldToMaturity() {
        return yieldToMaturity;
    }

    public BigDecimal getDv01() {
        return dv01;
    }

    public long getComputeNanos() {
        return computeNanos;
    }

    public Instant getPricedAt() {
        return pricedAt;
    }
}
