package com.yubi.bondpricing.schedule;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Single deterministic cash-flow entry in a bond's payment schedule.
 */
public record CashFlow(
        int periodIndex,
        LocalDate accrualStart,
        LocalDate accrualEnd,
        LocalDate paymentDate,
        BigDecimal dayCountFraction,
        BigDecimal applicableCouponRate,
        BigDecimal couponAmount,
        BigDecimal principalAmount,
        BigDecimal remainingNotional
) {
    public BigDecimal totalAmount() {
        return couponAmount.add(principalAmount);
    }
}
