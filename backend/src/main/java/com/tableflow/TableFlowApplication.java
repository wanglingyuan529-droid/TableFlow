package com.tableflow;

import java.time.Clock;
import java.time.ZoneId;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class TableFlowApplication {

    public static void main(String[] args) {
        SpringApplication.run(TableFlowApplication.class, args);
    }

    @Bean
    Clock storeClock() {
        return Clock.system(ZoneId.of("Asia/Shanghai"));
    }
}
