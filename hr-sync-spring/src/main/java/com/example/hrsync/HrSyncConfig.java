package com.example.hrsync;

import javax.sql.DataSource;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration
public class HrSyncConfig {

    @Bean
    HrSource hrSource(HrSyncProperties p) {
        String mode = p.getSource() == null ? "rest" : p.getSource().trim().toLowerCase();
        if ("rest".equals(mode)) return new RestHrSource(p.getRest());
        if ("view".equals(mode)) {
            HrSyncProperties.View v = p.getView();
            if (v.getUrl().isEmpty()) throw new IllegalStateException("hr-sync.view.url (JDBC URL of the HR database) is required");
            DataSourceBuilder<?> b = DataSourceBuilder.create().url(v.getUrl()).username(v.getUsername()).password(v.getPassword());
            if (!v.getDriverClassName().isEmpty()) b.driverClassName(v.getDriverClassName());
            return new ViewHrSource(b.build(), v.getName(), v.getQueryTimeoutSeconds());
        }
        throw new IllegalStateException("hr-sync.source must be rest or view");
    }

    /** the main spring.datasource = the database the business systems read (hr_employee) */
    @Bean
    HrSyncService hrSyncService(HrSource source, HrSyncProperties p, DataSource targetDb, PlatformTransactionManager txm) {
        return new HrSyncService(source, new HrMapper(p.getFieldMap(), p.getActiveValues()),
            new HrEmployeeRepository(targetDb), new TransactionTemplate(txm), p.getMinRatio());
    }
}
