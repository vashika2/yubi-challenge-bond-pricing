package com.yubi.bondpricing.domain;

/**
 * Supported bond coupon structures in term sheets.
 */
public enum CouponType {
    FIXED,
    ZERO_COUPON,
    STEP_UP,
    FLOATING,
    AMORTIZING
}
