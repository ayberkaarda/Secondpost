package dev.secondpost.carrier;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/** Sends requests to endpoints. Knows no secrets (docs/adr/0003). */
@SpringBootApplication
@ConfigurationPropertiesScan
public class CarrierApplication {

    public static void main(String[] args) {
        SpringApplication.run(CarrierApplication.class, args);
    }
}
