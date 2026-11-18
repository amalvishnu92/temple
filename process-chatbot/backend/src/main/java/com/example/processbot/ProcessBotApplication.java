package com.example.processbot;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class ProcessBotApplication {

    public static void main(String[] args) {
        SpringApplication.run(ProcessBotApplication.class, args);
    }
}
