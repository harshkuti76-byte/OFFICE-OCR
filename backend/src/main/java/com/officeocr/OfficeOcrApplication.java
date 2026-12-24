package com.officeocr;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class OfficeOcrApplication {

    public static void main(String[] args) {
        SpringApplication.run(OfficeOcrApplication.class, args);
    }
}

