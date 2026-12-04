package com.yubi.bondpricing.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * Spring Data JPA repository for bond valuation audit trail.
 */
public interface PricingAuditRepository extends JpaRepository<PricingAuditEntity, Long> {

    List<PricingAuditEntity> findTop50ByOrderByPricedAtDesc();

    List<PricingAuditEntity> findByInstrumentIdOrderByPricedAtDesc(String instrumentId);
}
