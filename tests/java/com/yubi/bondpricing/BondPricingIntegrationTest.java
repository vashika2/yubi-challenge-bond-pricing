package com.yubi.bondpricing;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class BondPricingIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void priceEndpointPersistsAuditAndSolvesYtm() throws Exception {
        String priceRequest = """
                {
                  "bond": {
                    "instrumentId": "INT-TEST-01",
                    "isin": "INE123A07011",
                    "issuer": "Yubi Capital",
                    "currency": "INR",
                    "faceValue": 100000,
                    "couponRate": 0.08,
                    "couponType": "FIXED",
                    "frequency": "SEMI_ANNUAL",
                    "dayCountConvention": "ACT_365F",
                    "businessDayConvention": "MODIFIED_FOLLOWING",
                    "issueDate": "2025-06-01",
                    "maturityDate": "2030-06-01"
                  },
                  "settlementDate": "2026-12-01",
                  "yield": 0.075
                }
                """;

        mockMvc.perform(post("/api/v1/bonds/price")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(priceRequest))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.instrumentId").value("INT-TEST-01"))
                .andExpect(jsonPath("$.dirtyPrice").isNumber())
                .andExpect(jsonPath("$.cleanPrice").isNumber())
                .andExpect(jsonPath("$.dv01").isNumber());

        mockMvc.perform(get("/api/v1/audit"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].instrumentId").value("INT-TEST-01"));
    }

    @Test
    void elasticityAndCurveUpdateEndpointsWorkEndToEnd() throws Exception {
        String curveRequest = """
                {
                  "snapshotId": "SNAP-TEST-99",
                  "valuationDate": "2026-12-01",
                  "currency": "INR",
                  "curveId": "TEST-INR-CURVE",
                  "knots": [
                    {"tenorYears": 1.0, "zeroRate": 0.070},
                    {"tenorYears": 5.0, "zeroRate": 0.075},
                    {"tenorYears": 10.0, "zeroRate": 0.079}
                  ]
                }
                """;

        mockMvc.perform(put("/api/v1/market-data/curve")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(curveRequest))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.snapshotId").value("SNAP-TEST-99"));

        String elasticityRequest = """
                {
                  "bond": {
                    "instrumentId": "ELAST-INT-01",
                    "faceValue": 100000,
                    "couponRate": 0.08,
                    "couponType": "FIXED",
                    "frequency": "SEMI_ANNUAL",
                    "dayCountConvention": "ACT_365F",
                    "issueDate": "2026-12-01",
                    "maturityDate": "2031-12-01"
                  },
                  "settlementDate": "2026-12-01",
                  "demandQuotes": [
                    {"cleanPricePer100": 99.0, "demandNotional": 130000000},
                    {"cleanPricePer100": 100.0, "demandNotional": 100000000},
                    {"cleanPricePer100": 101.0, "demandNotional": 77000000}
                  ],
                  "targetIssuanceNotional": 100000000
                }
                """;

        mockMvc.perform(post("/api/v1/elasticity/analyze")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(elasticityRequest))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clearingCleanPricePer100").isNumber())
                .andExpect(jsonPath("$.clearingYieldToMaturity").isNumber());
    }

    @Test
    void invalidTermSheetReturnsStructuredBadRequest() throws Exception {
        String invalidRequest = """
                {
                  "bond": {
                    "instrumentId": "BAD-BOND",
                    "faceValue": 100000,
                    "couponRate": 0.08,
                    "couponType": "FIXED",
                    "frequency": "SEMI_ANNUAL",
                    "dayCountConvention": "ACT_365F",
                    "issueDate": "2030-06-01",
                    "maturityDate": "2025-06-01"
                  },
                  "settlementDate": "2026-12-01",
                  "yield": 0.08
                }
                """;

        mockMvc.perform(post("/api/v1/bonds/price")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidRequest))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("DOMAIN_VALIDATION_ERROR"));
    }

    @Test
    void webUiAndHealthEndpointAreServed() throws Exception {
        mockMvc.perform(get("/"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }
}
