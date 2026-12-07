package com.crdp.server.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.crdp.platform.module.ModuleRegistry;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ActiveProfiles;

/**
 * RS-18（验收「示例环境恢复后可重新升级；保留患者和其他既有对象，旧基线和报告无需归属回填」）：在示例环境里演练存量库升级、 升级中途失败后的恢复、恢复出来的旧库再升级。
 *
 * <p>每个用例各建一个临时库，都从科研发布之前的最后一个版本（V147，目录里没有科研）起，写入同一条普通随访链路：患者、患者级基线、计划、入组、任务、记录、报告单。
 *
 * <ol>
 *   <li>存量库原地升级：走应用启动时的同一个入口（{@link TenantSchemaMigrator#migrateTenant}）升级成功；升级前有的表一行不少，夹具行原有的列值不变；
 *       旧基线仍是患者级数据、报告单仍按患者读取（legacy 视图里读得到），没有被归到任何研究；
 *   <li>升级中途失败：库里先有一张同名的 {@code rs_protocol}，科研的第二个脚本建表时失败。MySQL 的 DDL 不能回滚，失败会留下半套结构和一条失败的迁移记录。
 *       只排除原因重跑仍被校验拦下；排除原因 → 清掉失败记录 → 重跑后升级成功，既有数据不受影响；
 *   <li>恢复出来的旧库：升级前做的备份，库里的结构和迁移历史都停在旧版本，恢复到新库后再用同一个入口升级成功；
 *   <li>一个坑：用 flyway repair
 *       清失败记录时目录与应用不一致（这里演示漏掉种子目录），已应用但不在这些目录里的版本会被标成已删除，下次启动重跑并失败（所以恢复步骤写的是直接删失败记录）。
 * </ol>
 *
 * <p>门控 CRDP_IT_MYSQL_PORT。临时库经开通用的特权连接创建、用完即删；连接参数取自应用配置，只在本类内存里使用。全部数据为虚构。
 */
@ActiveProfiles("local")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "server.port=0")
@EnabledIfEnvironmentVariable(named = "CRDP_IT_MYSQL_PORT", matches = "\\d+")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ResearchUpgradeRecoveryMySqlIT {

    /** 科研之前的最后一个租户迁移版本：与 TenantExistingDatabaseUpgradeMySqlIT 相同的「已有库」起点。 */
    private static final String BEFORE_RESEARCH = "147";

    /** 夹具行的主键：避开种子数据的编号。 */
    private static final long ID = 918_001L;

    private static final java.sql.Date DAY = java.sql.Date.valueOf("2026-01-01");

    /** 写入夹具的表：升级后逐表核对行数与夹具行原有的列值。 */
    private static final List<String> FIXTURE_TABLES =
            List.of(
                    "pt_patient",
                    "pt_baseline_section",
                    "pt_baseline_lock",
                    "fu_plan",
                    "fu_plan_node",
                    "fu_enrollment",
                    "fu_task",
                    "fu_record",
                    "rpt_report");

    /** legacy 视图 → 基表：升级前的普通数据升级后仍经视图可读。 */
    private static final List<List<String>> LEGACY_VIEWS =
            List.of(
                    List.of("fu_legacy_enrollment", "fu_enrollment"),
                    List.of("fu_legacy_task", "fu_task"),
                    List.of("fu_legacy_record", "fu_record"),
                    List.of("rpt_legacy_report", "rpt_report"),
                    List.of("rpt_legacy_report_link", "rpt_report_link"),
                    List.of("rpt_legacy_report_file", "rpt_report_file"),
                    List.of("rpt_legacy_indicator_value", "rpt_indicator_value"));

    @Autowired private TenantSchemaMigrator migrator;

    @Autowired private ProvisioningProperties provisioning;

    @Autowired private ProvisioningDatabase provisioningDatabase;

    /** 本类建过的临时库，结束时删除。 */
    private final List<String> schemas = new ArrayList<>();

    @AfterAll
    void dropSchemas() {
        for (String schema : schemas) {
            provisioningDatabase.execute("DROP DATABASE IF EXISTS `" + schema + "`");
        }
    }

    @Test
    @Order(1)
    void existingDatabaseUpgradesKeepingEveryObject() {
        PreReleaseDatabase database = preReleaseDatabase();

        migrator.migrateTenant(database.dataSource);

        assertUpgraded(database);
    }

    @Test
    @Order(2)
    void failedMigrationIsRecoveredThenUpgraded() {
        PreReleaseDatabase database = preReleaseDatabase();

        // 障碍：库里已经有一张同名的 rs_protocol，科研的第二个脚本（V154）建表时撞上
        database.db.execute("CREATE TABLE rs_protocol (id INT PRIMARY KEY)");

        assertThrows(FlywayException.class, () -> migrator.migrateTenant(database.dataSource));

        // 半套结构（V153 已应用）加一条失败记录；既有数据原样
        assertEquals(List.of("154"), failedVersions(database.db));
        assertTrue(tableExists(database.db, "rs_project"), "失败之前的脚本已经生效");
        assertTrue(!tableExists(database.db, "rs_enrollment"), "失败之后的脚本没有执行");
        assertDataIntact(database);

        // 排除原因、不清失败记录：重跑被校验拦下，提示先清掉半套改动和失败记录
        database.db.execute("DROP TABLE rs_protocol");
        FlywayException blocked =
                assertThrows(
                        FlywayException.class, () -> migrator.migrateTenant(database.dataSource));
        assertTrue(
                blocked.getMessage().contains("Detected failed migration to version 154"),
                blocked.getMessage());
        assertEquals(List.of("154"), failedVersions(database.db));

        // 清掉失败记录后重跑：升级成功，与原地升级的结果一致（不用 flyway repair，见最后一个用例）
        database.db.update("DELETE FROM flyway_schema_history WHERE success = 0");
        migrator.migrateTenant(database.dataSource);
        assertUpgraded(database);
    }

    @Test
    @Order(3)
    void restoredPreReleaseDatabaseUpgradesAgain() {
        // 升级前做的备份：库里的结构与迁移历史都停在旧版本；恢复到新库后就是这个样子
        PreReleaseDatabase database = preReleaseDatabase();

        migrator.migrateTenant(database.dataSource);

        assertUpgraded(database);
    }

    @Test
    @Order(4)
    void repairWithoutTheSeedLocationRerunsTheSeedOnNextStart() {
        // 一个坑：清失败记录如果用 flyway repair，而目录与应用不一致，已应用、不在这些目录里、且版本号不高于这些目录里最高版本的脚本
        // 会被标成「已删除」（历史表里多出一行 type = DELETE，原来的行还在）；应用下次启动把它们重跑一遍，撞上已经存在的数据或对象。
        // 演练里踩到过：漏掉种子目录后 V100 被重跑、唯一键冲突。所以恢复步骤写的是直接删失败记录，不用 repair。
        PreReleaseDatabase database = preReleaseDatabase();
        migrator.migrateTenant(database.dataSource);
        List<String> appliedBefore =
                database.db.queryForList(
                        "SELECT version FROM flyway_schema_history WHERE version IS NOT NULL AND success = 1 ORDER BY installed_rank",
                        String.class);
        assertTrue(appliedBefore.contains("100"), "种子版本应在迁移历史里：" + appliedBefore.size());

        // 目录带全部模块、唯独漏掉种子目录（种子只在本地 / 演示环境启用）
        Flyway.configure().dataSource(database.dataSource).locations(locations()).load().repair();

        List<String> marked =
                database.db.queryForList(
                        "SELECT version FROM flyway_schema_history WHERE type = 'DELETE' ORDER BY installed_rank",
                        String.class);
        List<String> expected = new ArrayList<>(appliedBefore);
        expected.removeAll(ModuleRegistry.tenantMigrationVersions());
        assertFalse(expected.isEmpty(), "种子目录里的版本应在迁移历史里：" + appliedBefore.size());
        assertEquals(expected, marked, "不在传入目录里的已应用版本（种子目录）应被标成已删除");
        assertEquals(
                appliedBefore,
                database.db.queryForList(
                        "SELECT version FROM flyway_schema_history WHERE version IS NOT NULL AND success = 1 AND type <> 'DELETE' ORDER BY installed_rank",
                        String.class),
                "原来的行还在，只是多出删除标记");
        FlywayException rerun =
                assertThrows(
                        FlywayException.class, () -> migrator.migrateTenant(database.dataSource));
        assertTrue(rerun.getMessage().contains("V100__seed_tenant.sql"), rerun.getMessage());
    }

    // ---------------------------------------------------------------- 夹具

    /** 停在科研发布前版本的临时库：升级前各基表的行数与夹具行留作对照。 */
    private record PreReleaseDatabase(
            DataSource dataSource,
            JdbcTemplate db,
            Map<String, Integer> rowsBefore,
            Map<String, Map<String, Object>> fixtureBefore) {}

    private PreReleaseDatabase preReleaseDatabase() {
        String schema = "crdp_it_rs18_" + UUID.randomUUID().toString().replace("-", "");
        provisioningDatabase.execute(
                "CREATE DATABASE `"
                        + schema
                        + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
        schemas.add(schema);
        DataSource dataSource = dataSource(schema);
        JdbcTemplate db = new JdbcTemplate(dataSource);
        Flyway.configure()
                .dataSource(dataSource)
                .locations(
                        "classpath:db/tenant/base",
                        "classpath:db/tenant/followup",
                        "classpath:db/tenant/seed")
                .outOfOrder(true)
                .target(BEFORE_RESEARCH)
                .load()
                .migrate();
        insertFixture(db);
        return new PreReleaseDatabase(dataSource, db, rowCounts(db), fixtureRows(db));
    }

    private static String[] locations() {
        List<String> all = new ArrayList<>();
        ModuleRegistry.tenantMigrationLocations()
                .forEach(location -> all.add("classpath:" + location));
        return all.toArray(String[]::new);
    }

    /** 临时库的数据源：地址按开通编排给租户库拼 URL 的同一个模板，账号取自开通用的特权连接配置。 */
    private DataSource dataSource(String schema) {
        return new DriverManagerDataSource(
                provisioning.getTenantJdbcUrlTemplate().replace("{db}", schema),
                provisioning.getUsername(),
                provisioning.getPassword());
    }

    private static void insertFixture(JdbcTemplate db) {
        db.update(
                "INSERT INTO pt_patient(id, mrn_cipher, mrn_blind, name_cipher, name_blind, gender,"
                        + " ward_id) VALUES (?,?,?,?,?,'F',1)",
                ID,
                "c",
                "RS18-MRN-1",
                "c",
                "升级演练患者（示例）");
        // 患者级基线：已锁定，一个分类分节
        db.update(
                "INSERT INTO pt_baseline_section(id, patient_id, form_code, category_key,"
                        + " template_version, data) VALUES (?,?,'A_BASELINE','case',1,?)",
                ID,
                ID,
                "{\"f101\":\"升级前基线（示例）\"}");
        db.update("INSERT INTO pt_baseline_lock(id, patient_id, locked) VALUES (?,?,1)", ID, ID);
        db.update(
                "INSERT INTO fu_plan(id, code, name, version, start_date_field) VALUES (?,?,?,?,?)",
                ID,
                "RS18-PLAN",
                "升级演练计划（示例）",
                1,
                "SURGERY_DATE");
        db.update(
                "INSERT INTO fu_plan_node(id, plan_id, node_type, name) VALUES (?,?,?,?)",
                ID,
                ID,
                "NODE",
                "升级演练节点（示例）");
        db.update(
                "INSERT INTO fu_enrollment(id, patient_id, plan_id, plan_code) VALUES (?,?,?,?)",
                ID,
                ID,
                ID,
                "RS18-PLAN");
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
                "RS18-TYPE",
                "升级演练报告（示例）",
                DAY);
    }

    // ---------------------------------------------------------------- 断言

    /** 升级成功的样子：迁移历史完整、既有对象都在、普通数据仍按普通入口可读、科研的表为空。 */
    private void assertUpgraded(PreReleaseDatabase database) {
        JdbcTemplate db = database.db;

        // 迁移历史：没有失败，版本追平模块登记
        assertTrue(failedVersions(db).isEmpty(), "迁移历史里有失败记录：" + failedVersions(db));
        Set<Long> applied = new HashSet<>();
        for (String version :
                db.queryForList(
                        "SELECT version FROM flyway_schema_history WHERE version IS NOT NULL AND success = 1",
                        String.class)) {
            applied.add(Long.parseLong(version));
        }
        Set<Long> missing = new HashSet<>();
        for (String version : ModuleRegistry.tenantMigrationVersions()) {
            missing.add(Long.parseLong(version));
        }
        missing.removeAll(applied);
        assertTrue(missing.isEmpty(), () -> "迁移历史缺少版本：" + missing);

        assertDataIntact(database);

        // 旧基线、报告单无需归属回填：仍是患者级数据，经普通入口（legacy 视图）读得到
        for (List<String> pair : LEGACY_VIEWS) {
            assertEquals(
                    count(db, "SELECT COUNT(*) FROM " + pair.get(1)),
                    count(db, "SELECT COUNT(*) FROM " + pair.get(0)),
                    pair.get(0) + " 应包含全部普通数据");
        }
        assertEquals(1, count(db, "SELECT COUNT(*) FROM rpt_legacy_report WHERE id = " + ID));
        assertEquals(1, count(db, "SELECT COUNT(*) FROM fu_legacy_task WHERE id = " + ID));
        assertEquals(1, count(db, "SELECT COUNT(*) FROM pt_baseline_section WHERE id = " + ID));

        // 科研的表都已建好且为空：普通数据没有被归到任何研究
        List<String> researchTables =
                db.queryForList(
                        "SELECT table_name FROM information_schema.tables"
                                + " WHERE table_schema = DATABASE() AND table_type = 'BASE TABLE'"
                                + " AND table_name LIKE 'rs\\_%'",
                        String.class);
        assertTrue(researchTables.size() >= 10, "科研的表应已建好：" + researchTables);
        for (String table : researchTables) {
            assertEquals(0, count(db, "SELECT COUNT(*) FROM `" + table + "`"), table);
        }
        for (String owned :
                List.of(
                        "SELECT COUNT(*) FROM fu_task WHERE research_enrollment_id IS NOT NULL"
                                + " OR research_project_id IS NOT NULL",
                        "SELECT COUNT(*) FROM fu_record WHERE research_enrollment_id IS NOT NULL",
                        "SELECT COUNT(*) FROM fu_enrollment WHERE research_enrollment_id IS NOT NULL",
                        "SELECT COUNT(*) FROM rpt_report WHERE research_enrollment_id IS NOT NULL")) {
            assertEquals(0, count(db, owned), owned);
        }

        // 再跑一次全量迁移（应用重启）与开通时的按模块迁移都通过
        migrator.migrateTenant(database.dataSource);
        migrator.migrateTenantModule(database.dataSource, "db/tenant/research");
        assertTrue(failedVersions(db).isEmpty());
    }

    /** 既有对象都在：升级前有的表一行不少（配置表可以因新菜单、新开关多出行），夹具行原有的列值不变。 */
    private static void assertDataIntact(PreReleaseDatabase database) {
        JdbcTemplate db = database.db;
        for (Map.Entry<String, Integer> entry : database.rowsBefore.entrySet()) {
            String table = entry.getKey();
            if ("flyway_schema_history".equals(table)) {
                continue;
            }
            int after = count(db, "SELECT COUNT(*) FROM `" + table + "`");
            if (FIXTURE_TABLES.contains(table)) {
                assertEquals(entry.getValue(), after, table + " 的行数在升级后应不变");
            } else {
                assertTrue(
                        after >= entry.getValue(),
                        table + " 在升级后少了 " + (entry.getValue() - after) + " 行");
            }
        }
        for (Map.Entry<String, Map<String, Object>> entry : fixtureRows(db).entrySet()) {
            Map<String, Object> before = database.fixtureBefore.get(entry.getKey());
            for (Map.Entry<String, Object> column : before.entrySet()) {
                assertEquals(
                        column.getValue(),
                        entry.getValue().get(column.getKey()),
                        entry.getKey() + "." + column.getKey() + " 的值在升级后应不变");
            }
        }
    }

    private static Map<String, Map<String, Object>> fixtureRows(JdbcTemplate db) {
        Map<String, Map<String, Object>> rows = new TreeMap<>();
        for (String table : FIXTURE_TABLES) {
            rows.put(table, db.queryForMap("SELECT * FROM " + table + " WHERE id = ?", ID));
        }
        return rows;
    }

    /** 库里全部基表及行数（含种子数据）。 */
    private static Map<String, Integer> rowCounts(JdbcTemplate db) {
        Map<String, Integer> rows = new TreeMap<>();
        for (String table :
                db.queryForList(
                        "SELECT table_name FROM information_schema.tables"
                                + " WHERE table_schema = DATABASE() AND table_type = 'BASE TABLE'",
                        String.class)) {
            rows.put(table, count(db, "SELECT COUNT(*) FROM `" + table + "`"));
        }
        return rows;
    }

    private static List<String> failedVersions(JdbcTemplate db) {
        return db.queryForList(
                "SELECT version FROM flyway_schema_history WHERE success = 0 ORDER BY installed_rank",
                String.class);
    }

    private static boolean tableExists(JdbcTemplate db, String table) {
        return count(
                        db,
                        "SELECT COUNT(*) FROM information_schema.tables"
                                + " WHERE table_schema = DATABASE() AND table_name = '"
                                + table
                                + "'")
                == 1;
    }

    private static int count(JdbcTemplate db, String sql) {
        return db.queryForObject(sql, Integer.class);
    }
}
