package com.yubi.bondpricing.domain;

/**
 * Unchecked domain exception raised for invalid term sheets, infeasible yields,
 * or violations of financial invariants.
 */
public class DomainException extends RuntimeException {

    public DomainException(String message) {
        super(message);
    }

    public DomainException(String message, Throwable cause) {
        super(message, cause);
    }
}
