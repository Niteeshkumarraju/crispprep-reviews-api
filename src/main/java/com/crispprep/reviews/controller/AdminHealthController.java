package com.crispprep.reviews.controller;

import com.crispprep.reviews.entity.ActivityEvent.Type;
import com.crispprep.reviews.repository.ActivityRepository;
import com.crispprep.reviews.security.RateLimitFilter;
import com.crispprep.reviews.service.AdminGuard;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryUsage;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Admin "Server health" card: how close the free plans are to their limits.
 * Database size and biggest tables, the server's memory, uptime and request counts, and today's traffic.
 * Read-only and cheap (a few small queries), so it can be loaded with the dashboard.
 */
@RestController
public class AdminHealthController {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private final JdbcTemplate jdbc;
    private final ActivityRepository events;
    private final AdminGuard guard;
    private final long dbLimitMb, ramMb, kvWritesPerDay;

    public AdminHealthController(JdbcTemplate jdbc, ActivityRepository events, AdminGuard guard,
                                 @Value("${app.health.db-limit-mb:512}") long dbLimitMb,          // Neon free: 0.5 GB
                                 @Value("${app.health.ram-mb:512}") long ramMb,                   // Render free: 512 MB
                                 @Value("${app.health.kv-writes-per-day:1000}") long kvWritesPerDay) {   // Cloudflare KV free
        this.jdbc = jdbc;
        this.events = events;
        this.guard = guard;
        this.dbLimitMb = dbLimitMb;
        this.ramMb = ramMb;
        this.kvWritesPerDay = kvWritesPerDay;
    }

    @GetMapping("/api/admin/health")
    public Map<String, Object> health(@AuthenticationPrincipal Jwt jwt) {
        guard.require(jwt);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("database", database());
        out.put("server", server());

        Instant today = LocalDate.now(IST).atStartOfDay(IST).toInstant();
        Map<String, Object> t = new LinkedHashMap<>();
        t.put("activeUsers", events.activeUsersSince(today));
        t.put("downloads", events.countByTypeAndCreatedAtGreaterThanEqual(Type.DOWNLOAD, today));
        t.put("newDownloads", events.distinctUserSlugSince(Type.DOWNLOAD, today));   // ≈ Cloudflare KV writes today
        t.put("kvWriteLimit", kvWritesPerDay);
        out.put("today", t);
        out.put("checkedAt", Instant.now().toString());
        return out;
    }

    private Map<String, Object> database() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("limitBytes", dbLimitMb * 1024 * 1024);
        try {
            String product = jdbc.execute((java.sql.Connection c) -> c.getMetaData().getDatabaseProductName());
            boolean pg = product != null && product.toLowerCase(Locale.ROOT).contains("postgres");
            m.put("engine", product);
            Long size = pg
                    ? jdbc.queryForObject("SELECT pg_database_size(current_database())", Long.class)
                    : jdbc.queryForObject("SELECT COALESCE(SUM(data_length + index_length), 0) FROM information_schema.tables WHERE table_schema = DATABASE()", Long.class);
            m.put("sizeBytes", size == null ? 0 : size);
            String tables = pg
                    ? "SELECT relname AS name, n_live_tup AS row_count, pg_total_relation_size(relid) AS bytes FROM pg_stat_user_tables ORDER BY bytes DESC LIMIT 6"
                    : "SELECT table_name AS name, table_rows AS row_count, data_length + index_length AS bytes FROM information_schema.tables WHERE table_schema = DATABASE() ORDER BY bytes DESC LIMIT 6";
            List<Map<String, Object>> rows = jdbc.query(tables, (rs, i) -> {
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("name", rs.getString("name"));
                r.put("rows", rs.getLong("row_count"));
                r.put("bytes", rs.getLong("bytes"));
                return r;
            });
            m.put("tables", rows);
        } catch (RuntimeException e) {
            m.put("error", "Could not read the database size");
        }
        return m;
    }

    private Map<String, Object> server() {
        Map<String, Object> m = new LinkedHashMap<>();
        var mem = ManagementFactory.getMemoryMXBean();
        MemoryUsage heap = mem.getHeapMemoryUsage(), other = mem.getNonHeapMemoryUsage();
        m.put("heapUsedBytes", heap.getUsed());
        m.put("heapMaxBytes", heap.getMax());
        m.put("otherUsedBytes", other.getUsed());                       // class data, compiled code, threads' metadata
        m.put("ramLimitBytes", ramMb * 1024 * 1024);
        long rss = residentBytes();
        if (rss > 0) m.put("ramUsedBytes", rss);                       // what the whole process really uses (Linux)
        m.put("cpus", Runtime.getRuntime().availableProcessors());
        if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os) {
            double load = os.getProcessCpuLoad();                        // 0..1 over the last moment, -1 if unknown
            if (load >= 0) m.put("cpuLoad", Math.round(load * 1000) / 1000.0);
        }
        m.put("threads", ManagementFactory.getThreadMXBean().getThreadCount());
        long up = ManagementFactory.getRuntimeMXBean().getUptime();
        m.put("uptimeSeconds", up / 1000);
        m.put("startedAt", Instant.now().minusMillis(up).toString());
        m.put("requests", RateLimitFilter.requests());
        m.put("blocked", RateLimitFilter.blocked());
        m.put("java", System.getProperty("java.version"));
        return m;
    }

    /** Resident memory of this process from /proc (Linux, as on Render); -1 elsewhere. */
    static long residentBytes() {
        try {
            for (String line : java.nio.file.Files.readAllLines(java.nio.file.Path.of("/proc/self/status"))) {
                if (line.startsWith("VmRSS:")) return Long.parseLong(line.replaceAll("\\D", "")) * 1024;
            }
        } catch (Exception e) { /* not Linux */ }
        return -1;
    }
}
