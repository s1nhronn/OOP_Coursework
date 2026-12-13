package com.aggregator;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class AggregatorApplication {

    static void main(String[] args) {
        SpringApplication.run(AggregatorApplication.class, args);
    }
}
