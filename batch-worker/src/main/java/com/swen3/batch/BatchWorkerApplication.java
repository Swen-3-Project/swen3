package com.swen3.batch;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@EnableScheduling
@SpringBootApplication
public class BatchWorkerApplication {
    public static void main(String[] args) {
        SpringApplication.run(BatchWorkerApplication.class, args);
    }
}
