package com.yubi.bondpricing;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import java.util.Arrays;

/**
 * Main Spring Boot entrypoint supporting REST server mode and `--eval=<file>` batch evaluation mode.
 */
@SpringBootApplication
public class BondPricingApplication {

    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(BondPricingApplication.class);
        boolean isEvalMode = Arrays.stream(args).anyMatch(arg -> arg.startsWith("--eval"));
        if (isEvalMode) {
            app.setWebApplicationType(WebApplicationType.NONE);
        }
        app.run(args);
    }
}
