package com.example.hrsync;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class HrSyncRunner implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(HrSyncRunner.class);
    private final HrSyncService service;
    private final HrSyncProperties props;
    private final ConfigurableApplicationContext ctx;

    public HrSyncRunner(HrSyncService service, HrSyncProperties props, ConfigurableApplicationContext ctx) {
        this.service = service;
        this.props = props;
        this.ctx = ctx;
    }

    /** returns true on success; failures are logged with "[hr-sync] FAILED:" for monitoring */
    public boolean runSafely() {
        try {
            service.syncOnce();
            return true;
        } catch (Exception e) {
            log.error("[hr-sync] FAILED: {}", e.getMessage());
            return false;
        }
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!props.isRunOnce()) return;
        boolean ok = runSafely();
        int code = SpringApplication.exit(ctx, () -> ok ? 0 : 1);
        System.exit(code);
    }

    /** scheduler mode (hr-sync.run-once=false). Default: every hour at minute 7 */
    @Scheduled(cron = "${hr-sync.cron:0 7 * * * *}")
    public void scheduled() {
        if (!props.isRunOnce()) runSafely();
    }
}
