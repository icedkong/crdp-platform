package com.crdp.server.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.crdp.framework.crypto.CryptoProperties;
import com.crdp.platform.module.ModuleRegistry;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.env.MockEnvironment;

/**
 * F3 / ADR 0010：已有随访库的升级路径。租户全量迁移不按租户裁剪，科研的表、基表加列和 legacy 视图随发版进入每个租户库。
 * 这里先把一个临时库迁到科研之前的最后一个版本（目录里没有科研），写入普通随访数据，再走应用启动时的同一个入口 （{@link
 * TenantSchemaMigrator#migrateTenant}）升级，验证：
 *
 * <ol>
 *   <li>升级成功，迁移历史没有失败记录，版本追平模块登记的全部脚本；
 *   <li>已有数据仍能经 legacy 视图读到，视图的列与基表一致（加列之后视图重建过，没有失效的定义）；
 *   <li>科研的表已建好且为空，普通数据不会被当成研究数据；
 *   <li>之后再跑一次全量迁移（应用重启，带完整校验）和开通时的按模块迁移都通过。
 * </ol>
 *
 * <p>门控 CRDP_IT_MYSQL_PORT；临时库用完即删。全部数据为虚构。
 */
@EnabledIfEnvironmentVariable(named = "CRDP_IT_MYSQL_PORT", matches = "\\d+")
class TenantExistingDatabaseUpgradeMySqlIT {

    /** 不用 t_ 前缀：那是有租户登记的库才用的命名，临时库不应当被当成租户库。 */
    private static final String SCHEMA = "crdp_it_upgrade";

    /** 科研之前的最后一个租户迁移版本。底座、随访目录里再有新脚本不受它影响；改这个数等于改变「已有库」的起点。 */
    private static final String BEFORE_RESEARCH = "147";

    /** 夹具行的主键：避开种子数据的编号。 */
    private static final long ID = 900_001L;

    private static final java.sql.Date DAY = java.sql.Date.valueOf("2026-01-01");

    /** 普通视图 → 基表。 */
    private static final List<List<String>> LEGACY_VIEWS =
            List.of(
                    List.of("fu_legacy_enrollment", "fu_enrollment"),
                    List.of("fu_legacy_task", "fu_task"),
                    List.of("fu_legacy_record", "fu_record"),
                    List.of("rpt_legacy_report", "rpt_report"),
                    List.of("rpt_legacy_report_link", "rpt_report_link"),
                    List.of("rpt_legacy_report_file", "rpt_report_file"),
                    List.of("rpt_legacy_indicator_value", "rpt_indicator_value"));

    private static DataSource tenant;
    private static JdbcTemplate root;
    private static JdbcTemplate db;

    @BeforeAll
    static void setUp() {
        String base = "jdbc:mysql://127.0.0.1:" + System.getenv("CRDP_IT_MYSQL_PORT");
        String params = "?useSSL=false&allowPublicKeyRetrieval=true";
        root =
                new JdbcTemplate(
                        new DriverManagerDataSource(
                                base + "/" + params, "root", "DevOnly#root2026"));
        root.execute("DROP DATABASE IF EXISTS " + SCHEMA);
        root.execute(
                "CREATE DATABASE " + SCHEMA + " CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
        tenant =
                new DriverManagerDataSource(
                        base + "/" + SCHEMA + params, "root", "DevOnly#root2026");
        db = new JdbcTemplate(tenant);
    }

    @AfterAll
    static void tearDown() {
        if (root != null) {
            root.execute("DROP DATABASE IF EXISTS " + SCHEMA);
        }
    }

    @Test
    void existingFollowupDatabaseUpgradesInPlace() {
        // 已有随访库：迁到科研之前的版本，目录里没有科研
        Flyway.configure()
                .dataSource(tenant)
                .locations(
                        "classpath:db/tenant/base",
                        "classpath:db/tenant/followup",
                        "classpath:db/tenant/seed")
                .outOfOrder(true)
                .target(BEFORE_RESEARCH)
                .load()
                .migrate();
        // 一条普通随访链路：患者 → 计划与节点 → 计划入组 → 任务 → 记录，外加一份报告单
        db.update(
                "INSERT INTO pt_patient(id, mrn_cipher, mrn_blind, name_cipher, name_blind, gender,"
                        + " ward_id) VALUES (?,?,?,?,?,'F',1)",
                ID,
                "c",
                "UPGIT-MRN-1",
                "c",
                "升级患者（示例）");
        db.update(
                "INSERT INTO fu_plan(id, code, name, version, start_date_field) VALUES (?,?,?,?,?)",
                ID,
                "UPGIT-PLAN",
                "升级计划（示例）",
                1,
                "SURGERY_DATE");
        db.update(
                "INSERT INTO fu_plan_node(id, plan_id, node_type, name) VALUES (?,?,?,?)",
                ID,
                ID,
                "NODE",
                "升级节点（示例）");
        db.update(
                "INSERT INTO fu_enrollment(id, patient_id, plan_id, plan_code) VALUES (?,?,?,?)",
                ID,
                ID,
                ID,
                "UPGIT-PLAN");
        db.update(
                "INSERT INTO fu_task(id, enrollment_id, patient_id, plan_id, node_id, occurrence,"
                        + " plan_date, remind_start, window_start, window_end, open_date,"
                        + " created_logical_date) VALUES (?,?,?,?,?,1,?,?,?,?,?,?)",
                ID,
                ID,
                ID,
                ID,
                ID,
                DAY,
                DAY,
                DAY,
                DAY,
                DAY,
                DAY);
        db.update(
                "INSERT INTO fu_record(id, patient_id, form_code, template_version)"
                        + " VALUES (?,?,?,?)",
                ID,
                ID,
                "A_BASELINE",
                1);
        db.update(
                "INSERT INTO rpt_report(id, patient_id, type_code, type_name, report_date)"
                        + " VALUES (?,?,?,?,?)",
                ID,
                ID,
                "UPGIT-TYPE",
                "升级报告（示例）",
                DAY);
        // 升级前各基表的行数（含种子数据）：升级后 legacy 视图必须一行不少
        Map<String, Integer> rowsBefore = new HashMap<>();
        for (List<String> pair : LEGACY_VIEWS) {
            rowsBefore.put(pair.get(1), count("SELECT COUNT(*) FROM " + pair.get(1)));
        }

        // 应用启动 / 租户数据源注册 / 升级批次用的是同一个入口（local profile 会带上种子目录）
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles("local");
        TenantSchemaMigrator migrator =
                new TenantSchemaMigrator(environment, new CryptoProperties());
        migrator.migrateTenant(tenant);

        // 1. 迁移历史：没有失败，版本追平模块登记
        assertMigrationHistoryComplete();

        // 2. 已有数据仍经 legacy 视图可读：一行不少，视图的列与基表一致
        for (List<String> pair : LEGACY_VIEWS) {
            String view = pair.get(0);
            assertEquals(
                    rowsBefore.get(pair.get(1)),
                    count("SELECT COUNT(*) FROM " + view),
                    view + " 应包含升级前的全部普通数据");
            assertEquals(
                    columns(pair.get(1)), columns(view), "视图 " + view + " 的列应与基表一致（加列后未重建就会缺列）");
        }
        for (String view : List.of("fu_legacy_enrollment", "fu_legacy_task", "fu_legacy_record")) {
            assertEquals(1, count("SELECT COUNT(*) FROM " + view + " WHERE id = " + ID), view);
        }
        assertEquals(1, count("SELECT COUNT(*) FROM rpt_legacy_report WHERE id = " + ID));

        // 3. 科研的表已建好且为空：普通数据不会被当成研究数据
        for (String table :
                List.of(
                        "rs_project",
                        "rs_project_member",
                        "rs_protocol",
                        "rs_enrollment",
                        "rs_baseline_section",
                        "rs_contact_log",
                        "rs_import_job",
                        "rs_stats_export")) {
            assertEquals(0, count("SELECT COUNT(*) FROM " + table), table);
        }
        assertEquals(
                0,
                count(
                        "SELECT COUNT(*) FROM fu_task WHERE research_enrollment_id IS NOT NULL"
                                + " OR research_project_id IS NOT NULL"));

        // 4. 应用重启时的全量迁移（带完整校验）与开通时的按模块迁移（幂等兜底）都能重跑
        migrator.migrateTenant(tenant);
        migrator.migrateTenantModule(tenant, "db/tenant/research");
        assertMigrationHistoryComplete();
        assertEquals(1, count("SELECT COUNT(*) FROM fu_legacy_task WHERE id = " + ID));
    }

    private static void assertMigrationHistoryComplete() {
        assertEquals(
                0,
                count("SELECT COUNT(*) FROM flyway_schema_history WHERE success = 0"),
                "迁移历史里有失败记录");
        Set<Long> applied = new HashSet<>();
        for (String version :
                db.queryForList(
                        "SELECT version FROM flyway_schema_history WHERE version IS NOT NULL",
                        String.class)) {
            applied.add(Long.parseLong(version));
        }
        Set<Long> expected = new HashSet<>();
        for (String version : ModuleRegistry.tenantMigrationVersions()) {
            expected.add(Long.parseLong(version));
        }
        Set<Long> missing = new HashSet<>(expected);
        missing.removeAll(applied);
        assertTrue(missing.isEmpty(), () -> "迁移历史缺少版本：" + missing);
    }

    private static int count(String sql) {
        return db.queryForObject(sql, Integer.class);
    }

    private static List<String> columns(String table) {
        return new ArrayList<>(
                db.queryForList(
                        "SELECT column_name FROM information_schema.columns"
                                + " WHERE table_schema = ? AND table_name = ? ORDER BY ordinal_position",
                        String.class,
                        SCHEMA,
                        table));
    }
}
