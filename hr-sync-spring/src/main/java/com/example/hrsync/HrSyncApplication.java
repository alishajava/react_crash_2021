package com.example.hrsync;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * HR sync batch.
 *   hr-sync.run-once=true  : run one sync and exit (exit code 0 = ok, 1 = failed) - for Windows Task Scheduler / cron
 *   otherwise              : stays up and runs on hr-sync.cron
 */
@SpringBootApplication
@EnableScheduling
@ConfigurationPropertiesScan
public class HrSyncApplication {
    public static void main(String[] args) {
        SpringApplication.run(HrSyncApplication.class, args);
    }
}
