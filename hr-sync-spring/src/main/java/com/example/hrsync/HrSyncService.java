package com.example.hrsync;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * One sync run, the same rules for REST and view:
 *  - new employee -> insert, changed -> update, missing from the source -> active = 0 (row kept)
 *  - empty source, or fewer than min-ratio of the known active employees -> FAIL, nothing changed
 *  - rows without employee id, duplicates -> skipped
 *  - the whole run is one transaction: any error -> rollback
 */
public class HrSyncService {
    private static final Logger log = LoggerFactory.getLogger(HrSyncService.class);

    private final HrSource source;
    private final HrMapper mapper;
    private final HrEmployeeRepository repo;
    private final TransactionTemplate tx;
    private final double minRatio;

    public HrSyncService(HrSource source, HrMapper mapper, HrEmployeeRepository repo, TransactionTemplate tx, double minRatio) {
        this.source = source;
        this.mapper = mapper;
        this.repo = repo;
        this.tx = tx;
        this.minRatio = minRatio;
    }

    public Map<String, Integer> syncOnce() throws Exception {
        List<Map<String, Object>> raw = source.readAll();
        List<HrRecord> records = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        int skipped = 0;
        for (Map<String, Object> row : raw) {
            HrRecord r = mapper.toRecord(row);
            if (r == null || !seen.add(r.employeeId)) { skipped++; continue; }
            records.add(r);
        }

        // Safety: a broken answer (empty list, wrong grant, error page) must never deactivate everybody.
        int known = repo.knownActiveCount();
        if (records.isEmpty()) {
            throw new IllegalStateException("HR source returned no usable employees. Nothing was changed.");
        }
        if (known > 0 && records.size() < known * minRatio) {
            throw new IllegalStateException("HR source returned " + records.size() + " employees but " + known
                + " are known (< " + Math.round(minRatio * 100) + "%). Nothing was changed.");
        }

        Map<String, Integer> summary = tx.execute(status -> apply(records, seen));
        summary.put("fetched", raw.size());
        summary.put("skipped", skipped);
        log.info("[hr-sync] {} {}", source.describe(), summary);
        return summary;
    }

    private Map<String, Integer> apply(List<HrRecord> records, Set<String> seen) {
        Timestamp now = new Timestamp(System.currentTimeMillis());
        Map<String, HrRecord> before = repo.loadAll();
        int inserted = 0, updated = 0, deactivated = 0;
        for (HrRecord r : records) {
            HrRecord old = before.get(r.employeeId);
            if (old == null) { repo.insert(r, now); inserted++; }
            else if (r.differsFrom(old) || !java.util.Objects.equals(r.status, old.status)) {
                repo.update(r, now);
                if (r.differsFrom(old)) updated++;
            }
        }
        for (HrRecord old : before.values()) {
            if (old.active && !seen.contains(old.employeeId)) { repo.deactivate(old.employeeId, now); deactivated++; }
        }
        Map<String, Integer> m = new LinkedHashMap<>();
        m.put("inserted", inserted);
        m.put("updated", updated);
        m.put("deactivated", deactivated);
        m.put("applied", records.size());
        return m;
    }
}
