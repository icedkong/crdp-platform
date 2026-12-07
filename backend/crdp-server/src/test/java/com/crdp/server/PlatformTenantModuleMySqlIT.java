package com.crdp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ActiveProfiles;

/**
 * E05-T05 端到端（验收原文：开通后菜单可见，关闭后接口拒绝）。场景按序：
 *
 * <ol>
 *   <li>关闭 followup → 医院端在线会话下一次请求即被拒（40301，/followup/ping 走 @RequireModule）且菜单收回；
 *   <li>重新开通 → 同一会话菜单恢复、接口放行（租户库角色授权保留，重开自动恢复）；
 *   <li>依赖校验：依赖未开通时开通 40901、被已开通模块依赖时关闭 40901（含依赖说明）；
 *   <li>模块级配置：默认取模块定义、租户覆盖、未知配置项 40001、未开通 40901；
 *   <li>开通记录（PLT-MOD-009）与权限控制（无 platform:tenant:module:open 40300）；
 *   <li>新建向导带 modules：base + followup 落 OPEN、配置初始化、菜单可见。
 *   <li>科研模块（F2 拆分后的 20 个按序场景，见「科研场景链」；验收场景与用例的对应见
 *       docs/testing/research-pilot-matrix.md）：开通与建项、成员授权、方案版本、入组、基线、排期与范围、通知、记录、联系、导入（在普通导入开关
 *       wide_import
 *       关闭的情况下跑通，RS-16a）、对比、统计与导出（敏感权限，须平台放开）、不同方案排期与普通批量入口看不到研究数据（RS-17）、跨租户不混读（RS-17）、报告、方案基线用途校验、移除成员、关闭影响评估带在组人数（RS-16a）、关闭模块后
 *       40301（RS-17）；停用后数据仍在、重新开通后可读（RS-18，场景 12d）。
 * </ol>
 *
 * <p>门控 CRDP_IT_MYSQL_PORT（docker compose 的 MySQL 与 Redis），自建自清（恢复模块状态、删除本 IT 的 开通记录 / 审计 /
 * 配置、临时模块与角色、向导租户库）。
 */
@ActiveProfiles("local")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "server.port=0")
@EnabledIfEnvironmentVariable(named = "CRDP_IT_MYSQL_PORT", matches = "\\d+")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PlatformTenantModuleMySqlIT {

    private static final String DEMO_PASSWORD = "Demo@2026";
    private static final long TENANT_A = 1L; // demoa，种子已开通 followup
    private static final long TENANT_B = 2L; // demob

    private static JdbcTemplate platform;
    private static JdbcTemplate root;
    private static boolean viewerCreated;
    private static String wizardCode;

    @Autowired private TestRestTemplate rest;
    @Autowired private com.crdp.framework.crypto.CryptoService crypto;
    @Autowired private com.crdp.followup.task.app.ResearchTaskSchedulingService researchScheduling;

    @Autowired private com.crdp.followup.notice.app.NotifyEventSubscriber notifyEvents;
    @Autowired private com.crdp.followup.notice.app.ResearchNoticeService researchNotices;

    private static JdbcTemplate connect() {
        if (platform == null) {
            String base = "jdbc:mysql://127.0.0.1:" + System.getenv("CRDP_IT_MYSQL_PORT");
            String params = "?useSSL=false&allowPublicKeyRetrieval=true";
            platform =
                    new JdbcTemplate(
                            new DriverManagerDataSource(
                                    base + "/crdp_platform" + params,
                                    "crdp_app",
                                    "DevOnly#app2026"));
            root =
                    new JdbcTemplate(
                            new DriverManagerDataSource(
                                    base + "/" + params, "root", "DevOnly#root2026"));
        }
        return platform;
    }

    @AfterAll
    static void cleanUp() {
        if (platform == null) {
            return;
        }
        // 两个演示租户的 followup / base 恢复 OPEN（V16 已回填迁移版本与开通时间）
        platform.update(
                "UPDATE plt_tenant_module SET status = 'OPEN', closed_at = NULL, reason = NULL,"
                        + " operator_id = NULL WHERE module_code IN ('base', 'followup')");
        // 本 IT 产生的开通记录、配置与审计
        platform.update("DELETE FROM plt_tenant_module_log");
        platform.update("DELETE FROM plt_tenant_module_config");
        AuditTableMaintenance.delete(
                platform,
                "DELETE FROM plt_audit_log WHERE event_type IN"
                        + " ('MODULE_OPEN', 'MODULE_CLOSE', 'MODULE_CONFIG')");
        // 临时依赖模块 rct（IT 内插入）
        platform.update("DELETE FROM plt_tenant_module WHERE module_code = 'rct'");
        platform.update("DELETE FROM plt_module WHERE code = 'rct'");
        if (viewerCreated) {
            platform.update(
                    "DELETE ar FROM plt_account_role ar JOIN plt_account a ON a.id = ar.account_id"
                            + " WHERE a.username = 'platform.module.viewer2.it'");
            platform.update(
                    "DELETE FROM plt_account WHERE username = 'platform.module.viewer2.it'");
            platform.update(
                    "DELETE rm FROM plt_role_menu rm JOIN plt_role r ON r.id = rm.role_id"
                            + " WHERE r.code = 'PLATFORM_TENANT_MODULE_VIEWER_IT'");
            platform.update("DELETE FROM plt_role WHERE code = 'PLATFORM_TENANT_MODULE_VIEWER_IT'");
        }
        if (wizardCode != null) {
            root.execute("DROP DATABASE IF EXISTS t_" + wizardCode);
            root.execute("DROP USER IF EXISTS `t_" + wizardCode + "`@'%'");
            List<Long> ids =
                    platform.queryForList(
                            "SELECT id FROM plt_tenant WHERE code = ?", Long.class, wizardCode);
            for (Long id : ids) {
                platform.update("DELETE FROM plt_provision_step WHERE tenant_id = ?", id);
                platform.update("DELETE FROM plt_tenant_resource WHERE tenant_id = ?", id);
                platform.update("DELETE FROM plt_tenant_module WHERE tenant_id = ?", id);
                platform.update("DELETE FROM plt_tenant WHERE id = ?", id);
            }
        }
    }

    // ---------------------------------------------------------------- 基础设施

    private String loginHospital(String tenantCode) {
        return token(
                post(
                        Map.of(
                                "tenantCode", tenantCode,
                                "username", "nurse.demo",
                                "password", DEMO_PASSWORD),
                        "/api/hospital/auth/login",
                        null));
    }

    private String loginPlatform(String username) {
        return token(
                post(
                        Map.of("username", username, "password", DEMO_PASSWORD),
                        "/api/platform/auth/login",
                        null));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> post(Map<String, Object> body, String path, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.setBearerAuth(token);
        }
        return (Map<String, Object>)
                rest.postForEntity(path, new HttpEntity<>(body, headers), Map.class).getBody();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> request(
            HttpMethod method, String path, String token, Map<String, Object> body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.setBearerAuth(token);
        }
        HttpEntity<?> entity =
                body == null ? new HttpEntity<>(headers) : new HttpEntity<>(body, headers);
        return (Map<String, Object>)
                rest.exchange(URI.create(path), method, entity, Map.class).getBody();
    }

    private static int code(Map<?, ?> response) {
        Object value = response == null ? null : response.get("code");
        return value == null ? -1 : Integer.parseInt(value.toString());
    }

    private static String token(Map<?, ?> response) {
        Object data = response.get("data");
        return data == null ? null : ((Map<?, ?>) data).get("token").toString();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> dataItems(Map<?, ?> response) {
        return (List<Map<String, Object>>) response.get("data");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Map<?, ?> response) {
        return (Map<String, Object>) response.get("data");
    }

    private static String moduleStatus(Map<?, ?> modulesView, String code) {
        List<Map<String, Object>> modules = (List<Map<String, Object>>) modulesView.get("modules");
        return modules.stream()
                .filter(m -> code.equals(m.get("code")))
                .map(m -> String.valueOf(m.get("status")))
                .findFirst()
                .orElse(null);
    }

    private static List<String> menuTitles(Map<?, ?> menusResponse) {
        return dataItems(menusResponse).stream().flatMap(node -> flatten(node).stream()).toList();
    }

    @SuppressWarnings("unchecked")
    private static List<String> flatten(Map<String, Object> node) {
        List<String> titles = new java.util.ArrayList<>();
        Object meta = node.get("meta");
        if (meta instanceof Map<?, ?> metaMap && metaMap.get("title") != null) {
            titles.add(String.valueOf(metaMap.get("title")));
        }
        Object childNodes = node.get("children");
        if (childNodes instanceof List<?> list) {
            for (Object child : list) {
                titles.addAll(flatten((Map<String, Object>) child));
            }
        }
        return titles;
    }

    // ---------------------------------------------------------------- 用例

    @Test
    @Order(1)
    void closeThenOpenDrivesMenusAndInterfaceImmediately() {
        connect();
        // 前置：followup 对 demoa 已开通（种子）
        assertEquals(
                "OPEN",
                moduleStatus(getModules(loginPlatform("platform.admin"), TENANT_A), "followup"));

        String hospitalToken = loginHospital("demoa");
        // 开通态：菜单可见 + 模块接口放行
        List<String> before =
                menuTitles(request(HttpMethod.GET, "/api/hospital/menus", hospitalToken, null));
        assertTrue(before.contains("随访"), "开通后菜单应可见：" + before);
        assertEquals(
                0,
                code(request(HttpMethod.GET, "/api/hospital/followup/ping", hospitalToken, null)));

        // 关闭：影响评估 → 原因必填 → 收回菜单与接口
        String platformToken = loginPlatform("platform.admin");
        Map<String, Object> impact =
                data(
                        request(
                                HttpMethod.GET,
                                "/api/platform/tenants/"
                                        + TENANT_A
                                        + "/modules/followup/close-impact",
                                platformToken,
                                null));
        assertEquals("followup", impact.get("moduleCode"));
        assertTrue(((List<?>) impact.get("dependentModules")).isEmpty());

        Map<String, Object> close =
                post(
                        Map.of("reason", "合同暂停（示例）"),
                        "/api/platform/tenants/" + TENANT_A + "/modules/followup/close",
                        platformToken);
        assertEquals(0, code(close));
        assertEquals("CLOSED", data(close).get("status"));
        assertEquals("OPEN", data(close).get("previousStatus"));

        // 同一在线会话：下一次请求即被拒（权限版本递增触发会话重算）且菜单收回
        assertEquals(
                40301,
                code(request(HttpMethod.GET, "/api/hospital/followup/ping", hospitalToken, null)),
                "关闭后模块接口应立即拒绝（40301）");
        List<String> closed =
                menuTitles(request(HttpMethod.GET, "/api/hospital/menus", hospitalToken, null));
        assertFalse(closed.contains("随访"), "关闭后菜单应收回：" + closed);
        // E19-T02（平台库 V59）：医院端首页菜单改名「首页」（pages.md §1）
        assertTrue(closed.contains("首页"), "基础模块菜单不受影响：" + closed);

        // 关闭后的痕迹：状态、关闭时间与原因；数据保留（租户库角色授权不动）
        assertEquals(
                1,
                platform.queryForObject(
                        "SELECT COUNT(*) FROM plt_tenant_module WHERE tenant_id = ?"
                                + " AND module_code = 'followup' AND status = 'CLOSED'"
                                + " AND closed_at IS NOT NULL AND reason = '合同暂停（示例）'",
                        Integer.class,
                        TENANT_A));
        assertEquals(
                1,
                root.queryForObject(
                        "SELECT COUNT(*) FROM t_demoa.sys_role_menu rm JOIN t_demoa.sys_role r ON"
                                + " r.id = rm.role_id WHERE r.code = 'TENANT_ADMIN' AND rm.menu_id = 21",
                        Integer.class),
                "关闭不删数据：租户库角色授权保留（重新开通自动恢复）");
        // 已关闭再查影响面 → 40901
        assertEquals(
                40901,
                code(
                        request(
                                HttpMethod.GET,
                                "/api/platform/tenants/"
                                        + TENANT_A
                                        + "/modules/followup/close-impact",
                                platformToken,
                                null)));

        // 重新开通：接口放行、菜单恢复（授权保留自动恢复）
        Map<String, Object> reopen =
                post(
                        Map.of("reason", "续签（示例）"),
                        "/api/platform/tenants/" + TENANT_A + "/modules/followup/open",
                        platformToken);
        assertEquals(0, code(reopen));
        assertEquals("OPEN", data(reopen).get("status"));
        assertEquals("CLOSED", data(reopen).get("previousStatus"));
        assertEquals(
                0,
                code(request(HttpMethod.GET, "/api/hospital/followup/ping", hospitalToken, null)));
        List<String> reopened =
                menuTitles(request(HttpMethod.GET, "/api/hospital/menus", hospitalToken, null));
        assertTrue(reopened.contains("随访"), "重新开通后菜单自动恢复：" + reopened);
    }

    @Test
    @Order(2)
    void openAndCloseValidateDependencies() {
        connect();
        String token = loginPlatform("platform.admin");

        // 基础模块必选不可关闭
        assertEquals(
                40901,
                code(
                        post(
                                Map.of("reason", "误操作（示例）"),
                                "/api/platform/tenants/" + TENANT_B + "/modules/base/close",
                                token)));

        // 依赖未开通：直接把 base 置 CLOSED（IT 内），开通 followup 应 40901 并带依赖说明
        platform.update(
                "UPDATE plt_tenant_module SET status = 'CLOSED' WHERE tenant_id = ? AND module_code = 'base'",
                TENANT_B);
        platform.update(
                "UPDATE plt_tenant_module SET status = 'CLOSED' WHERE tenant_id = ? AND module_code = 'followup'",
                TENANT_B);
        Map<String, Object> blocked =
                post(
                        Map.of(),
                        "/api/platform/tenants/" + TENANT_B + "/modules/followup/open",
                        token);
        assertEquals(40901, code(blocked));
        assertTrue(
                String.valueOf(blocked.get("message")).contains("base"),
                blocked.get("message").toString());
        assertEquals(
                "CLOSED", moduleStatus(getModules(token, TENANT_B), "followup"), "依赖校验失败不应改状态");

        // 恢复 base 后可开通
        platform.update(
                "UPDATE plt_tenant_module SET status = 'OPEN' WHERE tenant_id = ? AND module_code = 'base'",
                TENANT_B);
        assertEquals(
                0,
                code(
                        post(
                                Map.of(),
                                "/api/platform/tenants/" + TENANT_B + "/modules/followup/open",
                                token)));

        // 被已开通模块依赖时不能关闭：插入临时 rct 模块（依赖 followup）并开通
        platform.update(
                "INSERT INTO plt_module (code, name, description, base_module, status,"
                        + " feature_version, migration_version, depends_on)"
                        + " VALUES ('rct', 'RCT 随访（IT 临时）', '依赖校验用例', 0, 'ON', '0.1.0', '', 'followup')");
        platform.update(
                "INSERT INTO plt_tenant_module (tenant_id, module_code, status) VALUES (?, 'rct', 'OPEN')",
                TENANT_B);
        Map<String, Object> dependent =
                post(
                        Map.of("reason", "误关（示例）"),
                        "/api/platform/tenants/" + TENANT_B + "/modules/followup/close",
                        token);
        assertEquals(40901, code(dependent));
        assertTrue(
                String.valueOf(dependent.get("message")).contains("rct"),
                dependent.get("message").toString());
        // 影响面同样列出依赖方
        Map<String, Object> impact =
                data(
                        request(
                                HttpMethod.GET,
                                "/api/platform/tenants/"
                                        + TENANT_B
                                        + "/modules/followup/close-impact",
                                token,
                                null));
        assertEquals(List.of("rct"), impact.get("dependentModules"));
        // 关掉依赖方后即可关闭
        platform.update(
                "UPDATE plt_tenant_module SET status = 'CLOSED' WHERE tenant_id = ? AND module_code = 'rct'",
                TENANT_B);
        assertEquals(
                0,
                code(
                        post(
                                Map.of("reason", "暂停（示例）"),
                                "/api/platform/tenants/" + TENANT_B + "/modules/followup/close",
                                token)));
    }

    @Test
    @Order(3)
    void moduleConfigUsesDefinitionDefaultsAndTenantOverrides() {
        connect();
        String token = loginPlatform("platform.admin");

        // 开通时初始化默认值（Order(2) 里 demob 的 followup 已关，先重开）
        assertEquals(
                0,
                code(
                        post(
                                Map.of(),
                                "/api/platform/tenants/" + TENANT_B + "/modules/followup/open",
                                token)));
        Map<String, Object> config =
                data(
                        request(
                                HttpMethod.GET,
                                "/api/platform/tenants/" + TENANT_B + "/modules/followup/config",
                                token,
                                null));
        List<Map<String, Object>> items = (List<Map<String, Object>>) config.get("items");
        assertEquals(1, items.size());
        assertEquals("defaultNotifyChannel", items.get(0).get("code"));
        assertEquals("站内信", items.get(0).get("defaultValue"));
        assertEquals("站内信", items.get(0).get("effectiveValue"));

        // 租户覆盖：effective 取覆盖值；未知配置项 40001；未开通 40901
        Map<String, Object> updated =
                request(
                        HttpMethod.PUT,
                        "/api/platform/tenants/" + TENANT_B + "/modules/followup/config",
                        token,
                        Map.of("values", Map.of("defaultNotifyChannel", "短信（示例）")));
        assertEquals(0, code(updated));
        assertEquals(
                "短信（示例）",
                ((List<Map<String, Object>>) data(updated).get("items"))
                        .get(0)
                        .get("effectiveValue"));

        Map<String, Object> unknown =
                request(
                        HttpMethod.PUT,
                        "/api/platform/tenants/" + TENANT_B + "/modules/followup/config",
                        token,
                        Map.of("values", Map.of("noSuchItem", "x")));
        assertEquals(40001, code(unknown));

        assertEquals(
                0,
                code(
                        post(
                                Map.of("reason", "配置用例关闭（示例）"),
                                "/api/platform/tenants/" + TENANT_B + "/modules/followup/close",
                                token)));
        Map<String, Object> closedConfig =
                request(
                        HttpMethod.PUT,
                        "/api/platform/tenants/" + TENANT_B + "/modules/followup/config",
                        token,
                        Map.of("values", Map.of("defaultNotifyChannel", "站内信")));
        assertEquals(40901, code(closedConfig));
    }

    @Test
    @Order(4)
    void openLogsRecordOperationsAndPermissionIsEnforced() {
        connect();
        String token = loginPlatform("platform.admin");

        // PLT-MOD-009：倒序（最新在前），reason / detail 留痕
        Map<String, Object> logs =
                request(
                        HttpMethod.GET,
                        "/api/platform/modules/followup/open-logs?tenantId=" + TENANT_B,
                        token,
                        null);
        assertEquals(0, code(logs));
        List<Map<String, Object>> entries = dataItems(logs);
        assertFalse(entries.isEmpty());
        assertTrue(
                entries.stream()
                        .anyMatch(e -> "CLOSE".equals(e.get("action")) && e.get("reason") != null),
                "应有带原因的关闭记录：" + entries);
        assertEquals("demob", entries.get(0).get("tenantCode"));
        for (int i = 1; i < entries.size(); i++) {
            assertTrue(
                    ((Number) entries.get(i).get("id")).longValue()
                            < ((Number) entries.get(i - 1).get("id")).longValue(),
                    "开通记录应倒序（最新在前）");
        }

        // 权限：只读角色（platform:tenant:view）能看模块视图，开通 / 关闭 40300
        createViewer();
        String viewer = loginPlatform("platform.module.viewer2.it");
        assertEquals(
                0,
                code(
                        request(
                                HttpMethod.GET,
                                "/api/platform/tenants/" + TENANT_A + "/modules",
                                viewer,
                                null)));
        assertEquals(
                40300,
                code(
                        post(
                                Map.of(),
                                "/api/platform/tenants/" + TENANT_A + "/modules/followup/close",
                                viewer)));
        assertEquals(
                40300,
                code(
                        post(
                                Map.of(),
                                "/api/platform/tenants/" + TENANT_A + "/modules/followup/open",
                                viewer)));
    }

    @Test
    @Order(5)
    void wizardOpensSelectedModulesWithConfigAndMenus() {
        connect();
        String token = loginPlatform("platform.admin");
        wizardCode =
                "tmodu"
                        + Long.toString(System.currentTimeMillis(), 36)
                                .toLowerCase()
                                .replaceAll("[^a-z0-9]", "");

        Map<String, Object> created =
                post(
                        Map.of(
                                "name", "虚构模块向导医院",
                                "code", wizardCode,
                                "adminUsername", "wizard.admin",
                                "adminDisplayName", "向导管理员（示例）",
                                "adminInitialPassword", "Init@2026#",
                                "modules", List.of("followup")),
                        "/api/platform/tenants",
                        token);
        assertEquals(0, code(created), () -> "向导开通失败：" + created);
        long tenantId = ((Number) data(created).get("tenantId")).longValue();

        // base + followup 都在册且 OPEN；配置默认值已初始化；开通记录留痕
        Map<String, Object> modules = getModules(token, tenantId);
        assertEquals("OPEN", moduleStatus(modules, "base"));
        assertEquals("OPEN", moduleStatus(modules, "followup"));
        assertEquals(
                1,
                platform.queryForObject(
                        "SELECT COUNT(*) FROM plt_tenant_module_config WHERE tenant_id = ?"
                                + " AND module_code = 'followup' AND config_code = 'defaultNotifyChannel'"
                                + " AND config_value = '站内信'",
                        Integer.class,
                        tenantId));
        assertEquals(
                2,
                platform.queryForObject(
                        "SELECT COUNT(*) FROM plt_tenant_module_log WHERE tenant_id = ? AND action = 'OPEN'",
                        Integer.class,
                        tenantId),
                "base 与 followup 各一条开通记录");

        // 新租户管理员登录即见随访菜单（TENANT_ADMIN 已随开通获得模块菜单）。
        // 首次登录强制改密（E04-T05）：改密成功后当前会话继续可用。
        String adminToken = loginHospital2(wizardCode, "wizard.admin", "Init@2026#");
        assertNotNull(adminToken);
        assertEquals(
                0,
                code(
                        post(
                                Map.of("oldPassword", "Init@2026#", "newPassword", "Changed@2026#"),
                                "/api/hospital/auth/password",
                                adminToken)));
        List<String> titles =
                menuTitles(request(HttpMethod.GET, "/api/hospital/menus", adminToken, null));
        assertTrue(titles.contains("随访"), "向导勾选的模块菜单应可见：" + titles);
        assertEquals(
                0, code(request(HttpMethod.GET, "/api/hospital/followup/ping", adminToken, null)));
    }

    @Test
    void existingTenantUpgradesToResearchSchemaWithoutAnImplicitProject() {
        connect();
        String schema = "rs03_it_" + java.util.UUID.randomUUID().toString().replace("-", "");
        DriverManagerDataSource admin = (DriverManagerDataSource) root.getDataSource();
        var database =
                new DriverManagerDataSource(
                        admin.getUrl().replace("/?", "/" + schema + "?"),
                        admin.getUsername(),
                        admin.getPassword());
        String[] previous = {
            "classpath:db/tenant/base", "classpath:db/tenant/followup", "classpath:db/tenant/seed"
        };
        root.execute(
                "CREATE DATABASE " + schema + " CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
        try {
            org.flywaydb.core.Flyway.configure()
                    .dataSource(database)
                    .locations(previous)
                    .target("147")
                    .load()
                    .migrate();
            JdbcTemplate tenant = new JdbcTemplate(database);
            int users = tenant.queryForObject("SELECT COUNT(*) FROM sys_user", Integer.class);
            var upgrade =
                    org.flywaydb.core.Flyway.configure()
                            .dataSource(database)
                            .locations(
                                    previous[0],
                                    previous[1],
                                    previous[2],
                                    "classpath:db/tenant/research")
                            .load();
            assertEquals(12, upgrade.migrate().migrationsExecuted);
            assertEquals(0, upgrade.migrate().migrationsExecuted);
            assertEquals(
                    users, tenant.queryForObject("SELECT COUNT(*) FROM sys_user", Integer.class));
            assertEquals(
                    0,
                    tenant.queryForObject("SELECT COUNT(*) FROM rs_project_member", Integer.class));
            assertEquals(
                    0, tenant.queryForObject("SELECT COUNT(*) FROM rs_project", Integer.class));
        } finally {
            root.execute("DROP DATABASE " + schema);
        }
    }

    // ---------------------------------------------------------------- 科研场景链（F2）
    //
    // 原先是一条约 2100 行的用例，把当时的 15 个场景层层嵌套在一个方法里；RS-16a～RS-18 追加了 5 个（16、12b、12c、12d、16b）。
    // 拆分后各场景按 @Order 顺序执行、在两个演示租户上各跑一遍，共用 ResearchFlow 里保存的前置状态：前一个场景写入，
    // 后一个场景读取。原有场景的先后不变（方案场景尾部的基线校验排在入组 → 报告之后），断言原样保留；追加的场景
    // 按各自用到的夹具插在中间（12b、12c、12d 用入组层的夹具，排在清掉它的 13、14 之前；16b 关闭模块，排最后）。
    //
    // 每一层的清理仍在原先 finally 的位置：场景 12 之后收回放开的导出权限、场景 13 之后清入组数据、场景 14 之后
    // 清方案夹具、场景 15 之后清菜单授权，所以后面的场景看到的状态与原先相同（例如场景 15 里管理员按项目编码
    // 搜索只会命中项目 A——项目 B 的编码也含这个关键字，但它已经删掉了）。追加的场景各自在 finally 里清掉自己的
    // 夹具（第二名患者、两份计划与方案、临时改的项目名），12d 关闭模块后当场重新开通。中途失败没执行到的清理、关闭模块和删项目由
    // cleanResearchData 兜底：清理都按主键删除，重复执行没有副作用。

    /** 科研场景链的前置状态（每个演示租户一份），字段按产出它的场景分组。 */
    private static final class ResearchFlow {
        final String tenant;
        final long tenantId;
        final String schema;
        final String prefix;

        /** 在哪个场景失败；之后的场景对该租户直接报告「前置场景失败」而不再执行。 */
        String brokenAt;

        // 场景 1 开通与建项
        String admin;
        String path;
        String projectId;
        long lead;
        // 场景 2 项目成员授权
        String doctor;
        String detail;
        String search;
        String target;
        long role;
        // 场景 3 方案版本
        String fixture;
        long plan;
        Object protocolA;
        Map<String, Object> draft;
        String node;
        // 场景 4 研究入组
        String projectB;
        String a;
        String b;
        long patient;
        String marker;
        String history;
        Map<String, Object> payload;
        String a1;
        String joinedB;
        String baselineA;
        String baselineB;
        // 场景 6 入组排期与范围
        java.time.LocalDate today;
        String rejoined;
        // 场景 7 候选任务
        String day;
        Object aTask;
        Object bTask;
        // 场景 8 研究记录
        String record;
        String backfillPath;
        String extraRecord;
        String form;
        // 场景 12 研究统计与导出（F5）：平台放开过的导出权限与放开前的可分配范围
        boolean exportReleased;
        List<Object> assignableBefore;
        long scopeLogMaxId;

        /** 开通科研模块前 TENANT_ADMIN 是否已持有「导出研究统计」（9622）的授权；没有的那条是开通时服务端直授的，结束时清掉。 */
        boolean exportGrantedBefore;

        ResearchFlow(String tenant, long tenantId) {
            this.tenant = tenant;
            this.tenantId = tenantId;
            this.schema = "t_" + tenant;
            this.prefix = schema + ".";
        }
    }

    /** 两个演示租户的前置状态（场景 1 开始时建立）。 */
    private static final Map<String, ResearchFlow> FLOWS = new java.util.LinkedHashMap<>();

    private static String researchProjectCode;

    /** 对每个租户执行一个场景。单个租户失败不中断另一个租户：失败汇总后抛出，并记下在该场景中断； 之后的场景对这个租户直接报告「前置场景失败」。 */
    private void forEachFlow(String scenario, java.util.function.Consumer<ResearchFlow> step) {
        List<Throwable> failures = new java.util.ArrayList<>();
        for (ResearchFlow f : FLOWS.values()) {
            if (f.brokenAt != null) {
                failures.add(new AssertionError(f.tenant + "：前置场景「" + f.brokenAt + "」失败，本场景未执行"));
                continue;
            }
            try {
                step.accept(f);
            } catch (Throwable ex) {
                f.brokenAt = scenario;
                failures.add(ex);
            }
        }
        if (failures.isEmpty()) {
            return;
        }
        Throwable first = failures.getFirst();
        for (Throwable other : failures.subList(1, failures.size())) {
            first.addSuppressed(other);
        }
        if (first instanceof RuntimeException runtime) {
            throw runtime;
        }
        if (first instanceof Error error) {
            throw error;
        }
        throw new AssertionError(first);
    }

    /** 场景 1：开通前 40301、菜单不含科研项目；开通后菜单可见；建项校验与首位负责人。 */
    @Test
    @Order(10)
    void research01_openModuleAndCreateProject() {
        connect();
        FLOWS.clear();
        researchProjectCode = "RS03-" + java.util.UUID.randomUUID();
        for (String tenant : List.of("demoa", "demob")) {
            FLOWS.put(
                    tenant, new ResearchFlow(tenant, tenant.equals("demoa") ? TENANT_A : TENANT_B));
        }
        forEachFlow(
                "场景 1 开通与建项",
                f -> {
                    String tenant = f.tenant;
                    long tenantId = f.tenantId;
                    String schema = f.schema;
                    String path = "/api/hospital/research/projects";
                    String platformToken = loginPlatform("platform.admin");
                    String projectCode = researchProjectCode;
                    // 同组的依赖校验用例会关闭随访。通过正常开通流程建立科研模块的前置状态。
                    if (!"OPEN"
                            .equals(
                                    moduleStatus(
                                            getModules(platformToken, tenantId), "followup"))) {
                        assertEquals(
                                0,
                                code(
                                        post(
                                                Map.of("reason", "科研试点依赖（示例）"),
                                                "/api/platform/tenants/"
                                                        + tenantId
                                                        + "/modules/followup/open",
                                                platformToken)));
                    }
                    String module = "/api/platform/tenants/" + tenantId + "/modules/research/";
                    long lead =
                            root.queryForObject(
                                    "SELECT id FROM "
                                            + schema
                                            + ".sys_user WHERE username='doctor.demo'",
                                    Long.class);
                    Map<String, Object> project =
                            Map.of(
                                    "code",
                                    projectCode,
                                    "name",
                                    "科研项目（示例）",
                                    "leadUserId",
                                    String.valueOf(lead));
                    String admin = loginHospital(tenant);
                    assertEquals(40301, code(post(project, path, admin)));
                    assertEquals(
                            40301,
                            code(request(HttpMethod.GET, path + "/1/protocols", admin, null)));
                    assertFalse(
                            menuTitles(request(HttpMethod.GET, "/api/hospital/menus", admin, null))
                                    .contains("科研项目"));

                    // 开通时服务端把模块的全部医院端菜单直授给 TENANT_ADMIN（OQ-46 ① 的兜底），包括敏感的 9622，
                    // 不可分配时不生效。记下开通前它有没有这条授权：结束时只清掉本 IT 带来的那条，场景链中断时也一样
                    f.exportGrantedBefore = adminHoldsExport(f);
                    assertEquals(
                            0,
                            code(
                                    post(
                                            Map.of("reason", "科研开通（示例）"),
                                            module + "open",
                                            platformToken)));
                    admin = loginHospital(tenant);
                    assertTrue(
                            menuTitles(request(HttpMethod.GET, "/api/hospital/menus", admin, null))
                                    .contains("科研项目"));
                    assertEquals(
                            40001,
                            code(
                                    post(
                                            Map.of(
                                                    "code",
                                                    projectCode,
                                                    "name",
                                                    "科研项目（示例）",
                                                    "leadUserId",
                                                    "999999999"),
                                            path,
                                            admin)));
                    assertEquals(
                            40300,
                            code(
                                    post(
                                            project,
                                            path,
                                            loginHospital2(tenant, "doctor.demo", DEMO_PASSWORD))));
                    Map<String, Object> result = post(project, path, admin);
                    assertEquals(0, code(result), () -> "建项失败：" + code(result));
                    Object id = data(result).get("id");
                    assertEquals(
                            List.of(lead),
                            root.queryForList(
                                    "SELECT user_id FROM "
                                            + schema
                                            + ".rs_project_member WHERE project_id=? AND member_role='LEAD'",
                                    Long.class,
                                    id));
                    assertEquals(
                            1,
                            root.queryForObject(
                                    "SELECT COUNT(*) FROM "
                                            + schema
                                            + ".rs_project_member WHERE project_id=?",
                                    Integer.class,
                                    id));
                    assertEquals(40902, code(post(project, path, admin)));
                    f.admin = admin;
                    f.path = path;
                    f.projectId = String.valueOf(id);
                    f.lead = lead;
                });
    }

    /** 场景 2：未授权看不到项目；加为成员后可见，管理员（非成员）反而 40400。 */
    @Test
    @Order(11)
    void research02_memberGrantedCanReadProject() {
        forEachFlow(
                "场景 2 项目成员授权",
                f -> {
                    String tenant = f.tenant;
                    String schema = f.schema;
                    String projectCode = researchProjectCode;
                    String admin = f.admin;
                    String path = f.path;
                    String projectId = f.projectId;
                    long doctorId = f.lead;
                    String detail = path + "/" + projectId;
                    String search = path + "?keyword=" + projectCode;
                    String doctor = loginHospital2(tenant, "doctor.demo", DEMO_PASSWORD);
                    assertEquals(40300, code(request(HttpMethod.GET, detail, doctor, null)));
                    assertEquals(
                            40300,
                            code(request(HttpMethod.GET, detail + "/protocols", doctor, null)));
                    long role =
                            root.queryForObject(
                                    "SELECT id FROM "
                                            + schema
                                            + ".sys_role WHERE code='FOLLOWUP_DOCTOR'",
                                    Long.class);
                    long nurse =
                            root.queryForObject(
                                    "SELECT id FROM "
                                            + schema
                                            + ".sys_user WHERE username='nurse.demo'",
                                    Long.class);
                    String target = detail + "/members/" + nurse;

                    f.detail = detail;
                    f.search = search;
                    f.role = role;
                    f.target = target;
                    root.update(
                            "INSERT INTO "
                                    + schema
                                    + ".sys_role_menu(role_id,menu_id) VALUES(?,9600),(?,9602),(?,9603),(?,9604),(?,9605)",
                            role,
                            role,
                            role,
                            role,
                            role);
                    doctor = loginHospital2(tenant, "doctor.demo", DEMO_PASSWORD);
                    assertEquals(0, code(request(HttpMethod.GET, detail, doctor, null)));
                    assertEquals(
                            1, data(request(HttpMethod.GET, search, doctor, null)).get("total"));
                    assertEquals(
                            0, data(request(HttpMethod.GET, search, admin, null)).get("total"));
                    assertEquals(40400, code(request(HttpMethod.GET, detail, admin, null)));
                    assertEquals(
                            40400,
                            code(request(HttpMethod.PUT, target, admin, Map.of("baseVersion", 1))));
                    assertEquals(
                            40901,
                            code(
                                    request(
                                            HttpMethod.DELETE,
                                            detail + "/members/" + doctorId + "?baseVersion=1",
                                            doctor,
                                            null)));
                    assertEquals(
                            40001,
                            code(
                                    request(
                                            HttpMethod.PUT,
                                            target,
                                            doctor,
                                            Map.of("baseVersion", 0))));
                    assertEquals(
                            2,
                            data(request(HttpMethod.PUT, target, doctor, Map.of("baseVersion", 1)))
                                    .get("version"));
                    assertEquals(0, code(request(HttpMethod.GET, detail, admin, null)));

                    f.doctor = doctor;
                });
    }

    /** 场景 3：同一计划的多个方案版本、发布与成员可见性（尾部的基线用途校验排在场景 14）。 */
    @Test
    @Order(12)
    void research03_protocolVersions() {
        forEachFlow(
                "场景 3 方案版本",
                f -> {
                    String schema = f.schema;
                    String code = researchProjectCode;
                    String projectId = f.projectId;
                    String path = f.detail + "/protocols";
                    String lead = f.doctor;
                    String member = f.admin;
                    String prefix = schema + ".";
                    String fixture = "RS05-" + code;
                    root.update(
                            "INSERT INTO "
                                    + prefix
                                    + "fu_plan(code,name,version,status,start_date_field) VALUES(?,'研究计划（示例）',1,'PUBLISHED','SURGERY_DATE')",
                            fixture);
                    long plan =
                            root.queryForObject(
                                    "SELECT id FROM " + prefix + "fu_plan WHERE code=?",
                                    Long.class,
                                    fixture);

                    f.fixture = fixture;
                    f.plan = plan;
                    root.update(
                            "INSERT INTO "
                                    + prefix
                                    + "fu_plan_node(plan_id,node_type,name,repeat_mode,repeat_count) VALUES(?,'SUBPLAN','科研子计划（示例）','FIXED',1)",
                            plan);
                    long parent =
                            root.queryForObject(
                                    "SELECT id FROM " + prefix + "fu_plan_node WHERE plan_id=?",
                                    Long.class,
                                    plan);
                    root.update(
                            "INSERT INTO "
                                    + prefix
                                    + "fu_plan_node(plan_id,parent_id,node_type,name,task_type) VALUES(? ,?,'NODE','首次采集（示例）','FORM'),(?,?,'NODE','第二采集（示例）','FORM'),(?,?,'NODE','提醒（示例）','REMINDER')",
                            plan,
                            parent,
                            plan,
                            parent,
                            plan,
                            parent);
                    List<String> ids =
                            root.queryForList(
                                    "SELECT id FROM "
                                            + prefix
                                            + "fu_plan_node WHERE plan_id=? AND node_type='NODE' ORDER BY id",
                                    String.class,
                                    plan);
                    root.update(
                            "INSERT INTO "
                                    + prefix
                                    + "fe_form(code,name,usage_type) VALUES(?,'随访表（示例）','FOLLOWUP')",
                            fixture);
                    root.update(
                            "INSERT INTO "
                                    + prefix
                                    + "fe_form_version(form_code,version) VALUES(?,1)",
                            fixture);
                    insertResearchFormField(prefix, fixture, 1, "f901");

                    Map<String, Object> first =
                            Map.of(
                                    "nodeId",
                                    ids.get(0),
                                    "form",
                                    Map.of("formCode", fixture, "formVersion", 1));
                    Map<String, Object> second =
                            Map.of(
                                    "nodeId",
                                    ids.get(1),
                                    "form",
                                    Map.of("formCode", "C_PROGRAM_FU", "formVersion", 1));
                    Map<String, Object> draft =
                            new java.util.HashMap<>(
                                    Map.of(
                                            "planId",
                                            String.valueOf(plan),
                                            "baseline",
                                            Map.of("formCode", "A_BASELINE", "formVersion", 1),
                                            "nodes",
                                            List.of(first),
                                            "baseVersion",
                                            0));
                    assertEquals(40400, code(post(draft, path, member)));
                    Map<String, Object> created = post(draft, path, lead);
                    assertEquals(0, code(created));
                    String target = path + "/" + data(created).get("id");
                    assertEquals(
                            40400, code(request(HttpMethod.GET, path + "/options", member, null)));
                    var options = request(HttpMethod.GET, path + "/options", lead, null);
                    assertEquals(0, code(options));
                    assertTrue(hasResearchOption(options, "plans", "id", Long.toString(plan)));
                    assertTrue(hasResearchOption(options, "nodes", "id", ids.get(2)));
                    assertTrue(hasResearchOption(options, "forms", "formCode", fixture));
                    assertEquals(
                            40400,
                            code(request(HttpMethod.GET, target + "/preview", member, null)));
                    var draftPreview = request(HttpMethod.GET, target + "/preview", lead, null);
                    assertEquals(0, code(draftPreview));
                    assertEquals(3, ((List<?>) data(draftPreview).get("nodes")).size());
                    assertEquals(
                            "REMINDER",
                            ((Map<?, ?>) ((List<?>) data(draftPreview).get("nodes")).getLast())
                                    .get("taskType"));
                    assertEquals(0, data(request(HttpMethod.GET, path, member, null)).get("total"));
                    assertEquals(
                            40001, code(post(Map.of("baseVersion", 1), target + "/publish", lead)));
                    assertEquals(
                            "DRAFT",
                            firstPageItem(request(HttpMethod.GET, path, lead, null)).get("status"));
                    draft.put(
                            "nodes",
                            List.of(
                                    first,
                                    second,
                                    Map.of("nodeId", ids.get(2), "form", first.get("form"))));
                    draft.put("baseVersion", 1);
                    assertEquals(0, code(request(HttpMethod.PUT, target, lead, draft)));
                    assertEquals(
                            40001, code(post(Map.of("baseVersion", 2), target + "/publish", lead)));
                    draft.put("nodes", List.of(first, second));
                    assertEquals(40900, code(request(HttpMethod.PUT, target, lead, draft)));
                    draft.put("baseVersion", 2);
                    assertEquals(0, code(request(HttpMethod.PUT, target, lead, draft)));
                    assertEquals(
                            40400,
                            code(post(Map.of("baseVersion", 3), target + "/publish", member)));
                    assertEquals(
                            "PUBLISHED",
                            data(post(Map.of("baseVersion", 3), target + "/publish", lead))
                                    .get("status"));
                    var publishedPreview =
                            request(HttpMethod.GET, target + "/preview", member, null);
                    assertEquals(0, code(publishedPreview));
                    assertEquals(
                            "PUBLISHED",
                            ((Map<?, ?>) data(publishedPreview).get("protocol")).get("status"));
                    assertEquals(40901, code(request(HttpMethod.PUT, target, lead, draft)));
                    root.update(
                            "INSERT INTO "
                                    + prefix
                                    + "fe_form_version(form_code,version) VALUES(?,2)",
                            fixture);
                    insertResearchFormField(prefix, fixture, 2, "f902");

                    root.update(
                            "UPDATE " + prefix + "fe_form SET current_version=2 WHERE code=?",
                            fixture);
                    draft.put("baseVersion", 0);
                    draft.put(
                            "nodes",
                            List.of(
                                    Map.of(
                                            "nodeId",
                                            ids.get(0),
                                            "form",
                                            Map.of("formCode", fixture, "formVersion", 2)),
                                    second));
                    var next = post(draft, path, lead);
                    assertEquals(0, code(next));
                    var visible = request(HttpMethod.GET, path, member, null);
                    assertEquals(1, data(visible).get("total"));
                    assertEquals(List.of(first, second), firstPageItem(visible).get("nodes"));
                    assertEquals(2, data(request(HttpMethod.GET, path, lead, null)).get("total"));
                    String nextTarget = path + "/" + data(next).get("id");
                    assertEquals(
                            0, code(post(Map.of("baseVersion", 1), nextTarget + "/publish", lead)));
                    var latest = request(HttpMethod.GET, path, member, null);
                    assertEquals(2, data(latest).get("total"));
                    assertEquals(draft.get("nodes"), firstPageItem(latest).get("nodes"));
                    var historical =
                            request(HttpMethod.GET, path + "?pageNo=2&pageSize=1", member, null);
                    assertEquals(data(created).get("id"), firstPageItem(historical).get("id"));
                    assertEquals(List.of(first, second), firstPageItem(historical).get("nodes"));

                    // 原先在这里进入入组场景；现在只把入组场景需要的东西交给共享状态
                    f.protocolA = data(created).get("id");
                    f.node = ids.getFirst();
                    f.draft = draft;
                });
    }

    /** 场景 4：两个项目共用同族计划、并发入组、跨项目 40400。 */
    @Test
    @Order(13)
    void research04_enrollIntoTwoProjects() {
        forEachFlow(
                "场景 4 研究入组",
                f -> {
                    String schema = f.schema;
                    String code = researchProjectCode;
                    String projectA = f.projectId;
                    String admin = f.admin;
                    String doctor = f.doctor;
                    Object protocolA = f.protocolA;
                    Map<String, Object> draft = f.draft;
                    long plan = f.plan;
                    String node = f.node;
                    String prefix = schema + ".";
                    String projects = "/api/hospital/research/projects";
                    long lead =
                            root.queryForObject(
                                    "SELECT id FROM "
                                            + prefix
                                            + "sys_user WHERE username='nurse.demo'",
                                    Long.class);
                    var projectResult =
                            post(
                                    Map.of(
                                            "code",
                                            "RS06-" + code,
                                            "name",
                                            "第二研究（示例）",
                                            "leadUserId",
                                            String.valueOf(lead)),
                                    projects,
                                    admin);
                    assertEquals(0, code(projectResult));
                    String projectB = data(projectResult).get("id").toString();
                    String b = projects + "/" + projectB;

                    f.projectB = projectB;
                    String a = projects + "/" + projectA + "/enrollments";
                    String marker = "RS06-" + code;
                    var cipher =
                            com.crdp.framework.tenant.TenantContext.callAsTenant(
                                    schema.endsWith("demoa") ? TENANT_A : TENANT_B,
                                    schema.substring(2),
                                    () ->
                                            List.of(
                                                    crypto.encrypt("pt-patient-mrn", "研究病案（示例）"),
                                                    crypto.encrypt("pt-patient-name", "研究患者（示例）")));
                    root.update(
                            "INSERT INTO "
                                    + prefix
                                    + "pt_patient(mrn_cipher,mrn_blind,name_cipher,name_blind,gender,ward_id,surgery_date) VALUES(?,?,?,?,'F',1,CURRENT_DATE)",
                            cipher.get(0),
                            marker,
                            cipher.get(1),
                            marker);
                    long patient =
                            root.queryForObject(
                                    "SELECT id FROM " + prefix + "pt_patient WHERE mrn_blind=?",
                                    Long.class,
                                    marker);
                    String history = "/api/hospital/research/patients/" + patient + "/enrollments";

                    f.patient = patient;
                    f.marker = marker;
                    f.history = history;
                    var vb = post(draft, b + "/protocols", admin);
                    Object protocolB = data(vb).get("id");
                    assertEquals(
                            0,
                            code(
                                    post(
                                            Map.of("baseVersion", 1),
                                            b + "/protocols/" + protocolB + "/publish",
                                            admin)));
                    Map<String, Object> payload =
                            Map.of("protocolId", protocolA, "patientId", patient);
                    assertEquals(
                            40400,
                            code(
                                    post(
                                            Map.of("protocolId", protocolB, "patientId", patient),
                                            a,
                                            admin)));
                    assertEquals(
                            40400,
                            code(
                                    post(
                                            Map.of(
                                                    "protocolId",
                                                    protocolA,
                                                    "patientId",
                                                    Long.MAX_VALUE),
                                            a,
                                            admin)));
                    // 同一患者的普通计划与两个使用同族计划的研究同时存在。
                    root.update(
                            "INSERT INTO "
                                    + prefix
                                    + "fu_enrollment(patient_id,plan_id,plan_code) SELECT ?,id,code FROM "
                                    + prefix
                                    + "fu_plan WHERE id=?",
                            patient,
                            plan);
                    var simultaneous =
                            java.util.concurrent.CompletableFuture.supplyAsync(
                                    () -> post(payload, a, admin));
                    var second = post(payload, a, admin);
                    var first = simultaneous.join();
                    assertEquals(
                            java.util.Set.of(0, 40902),
                            java.util.Set.of(code(first), code(second)));
                    String a1 = data(code(first) == 0 ? first : second).get("id").toString();
                    var joinedB =
                            post(
                                    Map.of("patientId", patient, "protocolId", protocolB),
                                    b + "/enrollments",
                                    admin);
                    assertEquals(0, code(joinedB));
                    String baselineA = history + "/" + a1 + "/baseline";
                    String baselineB = history + "/" + data(joinedB).get("id") + "/baseline";

                    f.a = a;
                    f.b = b;
                    f.payload = payload;
                    f.a1 = a1;
                    f.joinedB = data(joinedB).get("id").toString();
                    f.baselineA = baselineA;
                    f.baselineB = baselineB;
                    // RS-16a：平台端关闭模块的影响评估带研究在组人数（此时两项目各有一条在组入组）
                    assertCloseImpactCountsActiveEnrollments(f, 2);
                });
    }

    /** RS-16a：平台端关闭模块的影响评估带研究在组人数，与租户库一致（调用时至少有 atLeast 条在组入组）。 */
    private void assertCloseImpactCountsActiveEnrollments(ResearchFlow f, long atLeast) {
        Map<String, Object> impact =
                data(
                        request(
                                HttpMethod.GET,
                                "/api/platform/tenants/"
                                        + f.tenantId
                                        + "/modules/research/close-impact",
                                loginPlatform("platform.admin"),
                                null));
        assertEquals("research", impact.get("moduleCode"));
        long active =
                root.queryForObject(
                        "SELECT COUNT(*) FROM " + f.prefix + "rs_enrollment WHERE status='ACTIVE'",
                        Long.class);
        assertTrue(active >= atLeast, "在组入组应不少于 " + atLeast + " 条：" + active);
        assertEquals(active, ((Number) impact.get("activeEnrollmentCount")).longValue());
    }

    /** 场景 5：两次入组的基线互相隔离、锁定、正式保存、版本冲突。 */
    @Test
    @Order(14)
    void research05_baseline() {
        forEachFlow(
                "场景 5 研究基线",
                f -> verifyResearchBaseline(f.baselineA, f.baselineB, f.admin, f.doctor));
    }

    /** 场景 6：退出与再入组、任务排期与逾期事件、普通入组隔离、院内范围与项目授权同时生效。 */
    @Test
    @Order(15)
    void research06_enrollmentSchedulingAndScope() {
        forEachFlow(
                "场景 6 入组排期与范围",
                f -> {
                    String schema = f.schema;
                    String prefix = f.prefix;
                    String admin = f.admin;
                    String doctor = f.doctor;
                    long patient = f.patient;
                    String history = f.history;
                    String projectA = f.projectId;
                    String projectB = f.projectB;
                    String a = f.a;
                    String b = f.b;
                    String baselineA = f.baselineA;
                    String baselineB = f.baselineB;
                    String a1 = f.a1;
                    String marker = f.marker;
                    String node = f.node;
                    long plan = f.plan;
                    Map<String, Object> payload = f.payload;
                    String projects = "/api/hospital/research/projects";

                    assertEquals(
                            2, data(request(HttpMethod.GET, history, admin, null)).get("total"));
                    assertEquals(
                            1,
                            root.queryForObject(
                                    "SELECT COUNT(*) FROM "
                                            + prefix
                                            + "fu_legacy_enrollment WHERE patient_id=?",
                                    Integer.class,
                                    patient));
                    assertEquals(
                            6,
                            root.queryForObject(
                                    "SELECT COUNT(*) FROM "
                                            + prefix
                                            + "fu_task WHERE patient_id=? AND research_project_id IS NOT NULL",
                                    Integer.class,
                                    patient));
                    assertEquals(
                            0,
                            root.queryForObject(
                                    "SELECT COUNT(*) FROM "
                                            + prefix
                                            + "fu_legacy_task WHERE patient_id=?",
                                    Integer.class,
                                    patient));
                    assertEquals(
                            List.of(1, 2),
                            root.queryForList(
                                    "SELECT form_version FROM "
                                            + prefix
                                            + "fu_task WHERE patient_id=? AND node_id=? ORDER BY id",
                                    Integer.class,
                                    patient,
                                    node));
                    assertEquals(
                            2,
                            root.queryForObject(
                                    "SELECT COUNT(*) FROM "
                                            + prefix
                                            + "fu_task WHERE patient_id=? AND task_type='REMINDER' AND form_code IS NULL AND form_version IS NULL",
                                    Integer.class,
                                    patient));
                    assertEquals(
                            40400,
                            code(
                                    post(
                                            Map.of("baseVersion", 1),
                                            b + "/enrollments/" + a1 + "/exit",
                                            admin)));
                    assertEquals(
                            40900,
                            code(post(Map.of("baseVersion", 2), a + "/" + a1 + "/exit", admin)));
                    assertEquals(
                            "EXITED",
                            data(post(Map.of("baseVersion", 1), a + "/" + a1 + "/exit", admin))
                                    .get("status"));
                    assertEquals(
                            List.of(
                                    "PENDING",
                                    "PENDING",
                                    "PENDING",
                                    "TERMINATED",
                                    "TERMINATED",
                                    "TERMINATED"),
                            root.queryForList(
                                    "SELECT status FROM "
                                            + prefix
                                            + "fu_task WHERE patient_id=? ORDER BY status",
                                    String.class,
                                    patient));
                    java.time.LocalDate today =
                            com.crdp.followup.plan.domain.PlanDateCalculator.businessToday(
                                    java.time.Instant.now());
                    root.update(
                            "UPDATE " + prefix + "pt_patient SET surgery_date=? WHERE id=?",
                            today.minusDays(1),
                            patient);
                    for (int attempt = 0; attempt < 2; attempt++) {
                        assertTrue(
                                researchScheduling.runForDate(today).stream()
                                        .allMatch(com.crdp.framework.job.TenantJobResult::success));
                        assertEquals(
                                3,
                                root.queryForObject(
                                        "SELECT COUNT(*) FROM "
                                                + prefix
                                                + "fu_task WHERE patient_id=? AND research_project_id=? AND plan_date=?",
                                        Integer.class,
                                        patient,
                                        projectB,
                                        today.minusDays(1)));
                        assertEquals(
                                3,
                                root.queryForObject(
                                        "SELECT COUNT(*) FROM "
                                                + prefix
                                                + "fu_task WHERE patient_id=? AND research_project_id=? AND plan_date=?",
                                        Integer.class,
                                        patient,
                                        projectA,
                                        today));
                    }
                    assertTrue(
                            root.queryForObject(
                                            "SELECT COUNT(*) FROM "
                                                    + prefix
                                                    + "sys_outbox "
                                                    + "WHERE event_type='ResearchTaskOverdue' AND CAST(JSON_UNQUOTE(JSON_EXTRACT(payload,'$.taskId')) AS UNSIGNED) IN "
                                                    + "(SELECT id FROM "
                                                    + prefix
                                                    + "fu_task WHERE patient_id=? AND research_project_id=?)",
                                            Integer.class,
                                            patient,
                                            projectB)
                                    > 0,
                            "过期的研究采集任务产生逾期事件");
                    root.update(
                            "UPDATE " + prefix + "pt_patient SET surgery_date=? WHERE id=?",
                            today,
                            patient);
                    String optionsPath =
                            "/api/hospital/research/patients/" + patient + "/enrollment-options";
                    var available = request(HttpMethod.GET, optionsPath, admin, null);
                    assertEquals(0, code(available));
                    assertTrue(
                            dataItems(available).stream()
                                    .anyMatch(item -> projectA.equals(item.get("projectId"))));
                    assertFalse(
                            dataItems(available).stream()
                                    .anyMatch(item -> projectB.equals(item.get("projectId"))));
                    assertEquals(40300, code(request(HttpMethod.GET, optionsPath, doctor, null)));
                    var rejoined = post(payload, a, admin);
                    assertEquals(0, code(rejoined));
                    assertFalse(a1.equals(data(rejoined).get("id")));
                    assertTrue(data(rejoined).get("projectName") instanceof String);
                    assertFalse(
                            dataItems(request(HttpMethod.GET, optionsPath, admin, null)).stream()
                                    .anyMatch(item -> projectA.equals(item.get("projectId"))));

                    assertEquals(
                            40901,
                            code(
                                    request(
                                            HttpMethod.PUT,
                                            baselineA + "/sections/case/draft",
                                            admin,
                                            Map.of(
                                                    "baseVersion",
                                                    1,
                                                    "changes",
                                                    Map.of("f034", "结束后（示例）")))));
                    assertEquals(
                            null,
                            baselineValue(
                                    request(
                                            HttpMethod.GET,
                                            history + "/" + data(rejoined).get("id") + "/baseline",
                                            admin,
                                            null)));

                    assertEquals(
                            3, data(request(HttpMethod.GET, history, admin, null)).get("total"));
                    assertEquals(40300, code(request(HttpMethod.GET, history, doctor, null)));
                    long role =
                            root.queryForObject(
                                    "SELECT id FROM "
                                            + prefix
                                            + "sys_role WHERE code='FOLLOWUP_DOCTOR'",
                                    Long.class);
                    root.update(
                            "INSERT INTO "
                                    + prefix
                                    + "sys_role_menu(role_id,menu_id) VALUES(?,9606),(?,9609),(?,9612)",
                            role,
                            role,
                            role);
                    try {
                        String scopedDoctor =
                                loginHospital2(schema.substring(2), "doctor.demo", DEMO_PASSWORD);
                        assertEquals(
                                0, code(request(HttpMethod.GET, baselineA, scopedDoctor, null)));
                        assertEquals(
                                40400,
                                code(request(HttpMethod.GET, baselineB, scopedDoctor, null)));
                        String recordsA = baselineA.replace("/baseline", "/records");
                        String recordsB = baselineB.replace("/baseline", "/records");
                        assertEquals(
                                0, code(request(HttpMethod.GET, recordsA, scopedDoctor, null)));
                        assertEquals(
                                40400, code(request(HttpMethod.GET, recordsB, scopedDoctor, null)));

                        assertEquals(
                                40300,
                                code(
                                        request(
                                                HttpMethod.GET,
                                                recordsA.replace("/records", "/contacts"),
                                                scopedDoctor,
                                                null)));
                        assertEquals(
                                40300,
                                code(
                                        request(
                                                HttpMethod.GET,
                                                projects + "/" + projectA + "/imports/1",
                                                scopedDoctor,
                                                null)));

                        var scopedHistory = request(HttpMethod.GET, history, scopedDoctor, null);
                        assertEquals(0, code(scopedHistory));
                        assertEquals(2, data(scopedHistory).get("total"));
                        assertEquals(projectA, firstPageItem(scopedHistory).get("projectId"));
                        root.update(
                                "INSERT INTO "
                                        + prefix
                                        + "ward(code,name,status) VALUES(?,'其他病区（示例）','ENABLED')",
                                marker);
                        try {
                            root.update(
                                    "UPDATE "
                                            + prefix
                                            + "pt_patient SET ward_id=(SELECT id FROM "
                                            + prefix
                                            + "ward WHERE code=?) WHERE id=?",
                                    marker,
                                    patient);
                            assertEquals(
                                    40400,
                                    code(request(HttpMethod.GET, history, scopedDoctor, null)));
                            assertEquals(
                                    40400,
                                    code(request(HttpMethod.GET, baselineA, scopedDoctor, null)));
                            assertEquals(
                                    40400,
                                    code(request(HttpMethod.GET, recordsA, scopedDoctor, null)));
                        } finally {
                            root.update(
                                    "UPDATE " + prefix + "pt_patient SET ward_id=1 WHERE id=?",
                                    patient);
                            root.update("DELETE FROM " + prefix + "ward WHERE code=?", marker);
                        }
                    } finally {
                        root.update(
                                "DELETE FROM "
                                        + prefix
                                        + "sys_role_menu WHERE role_id=? AND menu_id IN (9606,9609,9612)",
                                role);
                    }

                    assertEquals(
                            2,
                            root.queryForObject(
                                    "SELECT COUNT(*) FROM "
                                            + prefix
                                            + "fu_enrollment WHERE plan_id=? AND patient_id=? AND status='ACTIVE' AND research_enrollment_id IS NOT NULL",
                                    Integer.class,
                                    plan,
                                    patient));
                    assertTrue(
                            researchScheduling.runForDate(today).stream()
                                    .allMatch(com.crdp.framework.job.TenantJobResult::success));
                    f.today = today;
                    f.rejoined = data(rejoined).get("id").toString();
                });
    }

    /** 场景 7：两次在组入组的候选任务；通知按项目授权投递，撤权后旧通知不透露参与事实。 */
    @Test
    @Order(16)
    void research07_candidateTasksAndNotices() {
        forEachFlow(
                "场景 7 研究通知",
                f -> {
                    String a = f.history + "/" + f.rejoined;
                    String b = f.history + "/" + f.joinedB;
                    String token = f.admin;
                    String node = f.node;
                    java.time.LocalDate today = f.today;
                    String prefix = f.prefix;
                    String day = today.toString();
                    String query =
                            "/records/backfill-candidates?nodeId=" + node + "&visitDate=" + day;
                    var aCandidates = dataItems(request(HttpMethod.GET, a + query, token, null));
                    var bCandidates = dataItems(request(HttpMethod.GET, b + query, token, null));
                    assertEquals(1, aCandidates.size());
                    assertEquals(1, bCandidates.size());
                    Object aTask = aCandidates.getFirst().get("id");
                    Object bTask = bCandidates.getFirst().get("id");

                    f.a = a;
                    f.b = b;
                    f.day = day;
                    f.aTask = aTask;
                    f.bTask = bTask;

                    verifyResearchNotices(a, b, aTask, bTask, prefix, token);
                });
    }

    /** 场景 8：任务开记录、草稿、提交、补录、临时任务，以及普通随访入口的隔离。 */
    @Test
    @Order(17)
    void research08_records() {
        forEachFlow(
                "场景 8 研究记录",
                f -> {
                    String a = f.a;
                    String b = f.b;
                    String token = f.admin;
                    String node = f.node;
                    String day = f.day;
                    Object aTask = f.aTask;
                    Object bTask = f.bTask;

                    assertEquals(
                            40400,
                            code(
                                    post(
                                            Map.of(
                                                    "nodeId",
                                                    node,
                                                    "visitDate",
                                                    day,
                                                    "taskId",
                                                    aTask),
                                            b + "/records/backfill",
                                            token)));
                    assertEquals(
                            40400, code(post(Map.of(), b + "/tasks/" + aTask + "/record", token)));

                    var opened = post(Map.of(), a + "/tasks/" + aTask + "/record", token);
                    assertEquals(0, code(opened));
                    String recordId = data(opened).get("id").toString();
                    assertEquals(1, data(opened).get("formVersion"));
                    assertEquals(
                            recordId,
                            data(post(Map.of(), a + "/tasks/" + aTask + "/record", token))
                                    .get("id"));
                    assertEquals(
                            40400,
                            code(request(HttpMethod.GET, b + "/records/" + recordId, token, null)));
                    String record = a + "/records/" + recordId;
                    assertEquals(
                            40001,
                            code(
                                    request(
                                            HttpMethod.PUT,
                                            record + "/draft",
                                            token,
                                            Map.of(
                                                    "baseVersion",
                                                    0,
                                                    "changes",
                                                    Map.of("f902", "新版答案（示例）")))));
                    Map<String, Object> oldAnswer = Map.of("f901", "旧版答案（示例）");
                    assertEquals(
                            1,
                            data(request(
                                            HttpMethod.PUT,
                                            record + "/draft",
                                            token,
                                            Map.of("baseVersion", 0, "changes", oldAnswer)))
                                    .get("version"));
                    assertEquals(
                            40900,
                            code(
                                    request(
                                            HttpMethod.PUT,
                                            record + "/draft",
                                            token,
                                            Map.of("baseVersion", 0, "changes", oldAnswer))));
                    Map<String, Object> submission =
                            Map.of("baseVersion", 1, "visitDate", day, "data", oldAnswer);
                    var submitted = post(submission, record + "/submit", token);
                    assertEquals(0, code(submitted));
                    assertEquals(
                            data(submitted).get("record"),
                            data(post(submission, record + "/submit", token)).get("record"));
                    var detail = data(request(HttpMethod.GET, record, token, null));
                    assertEquals(oldAnswer, detail.get("data"));
                    assertEquals(true, detail.get("active"));
                    assertTrue(detail.get("projectName") instanceof String);
                    assertEquals("首次采集（示例）", ((Map<?, ?>) detail.get("record")).get("nodeName"));

                    // RS-REQ-02：患者概览的项目标签与最近研究活动只从获授权入组计算——项目成员看得到；
                    // 有患者范围但不是成员的医生看不到（不能从摘要或数量推断参与），时间轴也不含研究记录
                    String patientPath = "/api/hospital/followup/patients/" + f.patient;
                    String summaryPath = patientPath + "/summary";
                    Map<?, ?> memberResearch =
                            (Map<?, ?>)
                                    data(request(HttpMethod.GET, summaryPath, token, null))
                                            .get("research");
                    assertTrue(
                            ((List<?>) memberResearch.get("projects"))
                                    .stream()
                                            .map(x -> (Map<?, ?>) x)
                                            .anyMatch(
                                                    x ->
                                                            f.projectId.equals(
                                                                    String.valueOf(
                                                                            x.get("projectId")))),
                            "项目成员的概览带该患者的项目标签");
                    assertEquals(
                            day,
                            String.valueOf(
                                    ((Map<?, ?>) memberResearch.get("latest")).get("visitDate")));
                    Map<?, ?> outsiderResearch =
                            (Map<?, ?>)
                                    data(request(HttpMethod.GET, summaryPath, f.doctor, null))
                                            .get("research");
                    assertEquals(0, ((List<?>) outsiderResearch.get("projects")).size());
                    assertEquals(null, outsiderResearch.get("latest"));
                    assertTrue(
                            ((List<?>)
                                            data(request(
                                                            HttpMethod.GET,
                                                            patientPath + "/followup-timeline",
                                                            f.doctor,
                                                            null))
                                                    .get("items"))
                                    .stream()
                                            .map(x -> (Map<?, ?>) x)
                                            .noneMatch(
                                                    x ->
                                                            recordId.equals(
                                                                    String.valueOf(
                                                                            x.get("recordId")))),
                            "普通时间轴不出现研究记录");

                    assertEquals(
                            "COMPLETED",
                            ((List<?>)
                                            data(request(HttpMethod.GET, a + "/tasks", token, null))
                                                    .get("items"))
                                    .stream()
                                            .map(x -> (Map<?, ?>) x)
                                            .filter(x -> aTask.equals(x.get("id")))
                                            .findFirst()
                                            .orElseThrow()
                                            .get("status"));

                    var backfill =
                            post(
                                    Map.of("nodeId", node, "visitDate", day, "taskId", bTask),
                                    b + "/records/backfill",
                                    token);
                    assertEquals(0, code(backfill));
                    assertEquals(2, data(backfill).get("formVersion"));
                    assertEquals(bTask, data(backfill).get("taskId"));
                    String backfillPath = b + "/records/" + data(backfill).get("id");
                    assertEquals(
                            null,
                            data(request(HttpMethod.GET, backfillPath + "/previous", token, null)));
                    assertEquals(
                            0,
                            code(
                                    post(
                                            Map.of(
                                                    "baseVersion",
                                                    0,
                                                    "data",
                                                    Map.of("f902", "本项目补录（示例）")),
                                            backfillPath + "/submit",
                                            token)));
                    var temporary =
                            post(
                                    Map.of("nodeId", node, "planDate", day),
                                    b + "/tasks/temporary",
                                    token);
                    assertEquals(0, code(temporary));
                    assertEquals(2, data(temporary).get("formVersion"));
                    var extra =
                            post(
                                    Map.of(),
                                    b + "/tasks/" + data(temporary).get("id") + "/record",
                                    token);
                    assertEquals(0, code(extra));
                    assertEquals(
                            Map.of("f902", "本项目补录（示例）"),
                            data(request(
                                            HttpMethod.GET,
                                            b + "/records/" + data(extra).get("id") + "/previous",
                                            token,
                                            null))
                                    .get("data"));
                    assertEquals(
                            40400,
                            code(
                                    request(
                                            HttpMethod.GET,
                                            "/api/hospital/followup/records/" + recordId,
                                            token,
                                            null)));

                    f.record = record;
                    f.backfillPath = backfillPath;
                    f.extraRecord = b + "/records/" + data(extra).get("id");
                    f.form = String.valueOf(data(extra).get("formCode"));
                });
    }

    /** 场景 9：研究联系记录与患者级联系资料分开。 */
    @Test
    @Order(18)
    void research09_contacts() {
        forEachFlow("场景 9 研究联系记录", f -> verifyResearchContacts(f.a, f.b, f.aTask, f.admin));
    }

    /** 场景 10：研究记录导入的校验、重试与回滚（RS-16a：在普通导入开关 wide_import 关闭的情况下跑通，两者已解绑）。 */
    @Test
    @Order(19)
    void research10_imports() {
        forEachFlow(
                "场景 10 研究记录导入",
                f -> verifyResearchImports(f.a, f.b, f.node, f.day, f.prefix, f.patient, f.admin));
    }

    /** 场景 11：两个项目的上次访视值互不可见。 */
    @Test
    @Order(20)
    void research11_comparison() {
        forEachFlow(
                "场景 11 研究对比",
                f ->
                        verifyResearchComparison(
                                f.backfillPath, f.extraRecord, f.form, f.prefix, f.admin));
    }

    /** 场景 12：统计口径、钻取、筛选项与导出；导出是敏感权限，须平台放开后才能授予角色（F5）。 */
    @Test
    @Order(21)
    void research12_statisticsAndExport() {
        forEachFlow(
                "场景 12 研究统计与导出",
                f -> {
                    try {
                        // 场景里放开导出权限后管理员重新登录；之后的场景用新会话
                        f.admin =
                                verifyResearchStatistics(f.a, f.b, f.prefix, f.patient, f.admin, f);
                    } finally {
                        restoreResearchExport(f);
                    }
                });
    }

    /**
     * 场景 12d（RS-18，验收「停用后已写研究数据仍可恢复」）：平台端关闭科研模块后数据一条不动、医院端读不到、排期作业的闸门关上；
     * 重新开通后不做任何补录，项目成员看到的入组历史、任务、记录、基线、项目与方案同关闭前一致，闸门重新打开。 须排在方案 13
     * 之前：那一场景结束时清掉入组层的夹具，这里正要用它们证明「数据还在」。
     */
    @Test
    @Order(24)
    void research12d_closeAndReopenKeepsResearchData() {
        forEachFlow(
                "场景 12d 停用后数据仍在",
                f -> {
                    // 管理员此时是两个项目的成员，有记录与基线权限；场景 15 才移除
                    String member = f.admin;
                    String prefix = f.prefix;
                    Map<String, Integer> rows = researchRows(prefix);
                    // 夹具此时有研究数据，下面的「行数不变」不是空转
                    assertTrue(rows.get("rs_enrollment") > 0, "入组层的夹具应在：" + rows);
                    assertTrue(rows.get("研究任务") > 0 && rows.get("研究记录") > 0, "研究任务与记录应在：" + rows);
                    Map<String, Object> seen = whatTheMemberSees(f, member);
                    assertTrue(jobGateOpen(f), "模块开通时排期作业的闸门是开的");

                    var closed =
                            post(
                                    Map.of("reason", "科研试点暂停（示例）"),
                                    "/api/platform/tenants/"
                                            + f.tenantId
                                            + "/modules/research/close",
                                    loginPlatform("platform.admin"));
                    assertEquals(0, code(closed), closed.toString());
                    assertEquals("CLOSED", data(closed).get("status"));
                    for (String path :
                            List.of(f.search, f.detail, f.detail + "/protocols", f.history)) {
                        assertEquals(
                                40301,
                                code(request(HttpMethod.GET, path, member, null)),
                                "模块关闭后科研接口应 40301：" + path);
                    }
                    assertFalse(jobGateOpen(f), "模块关闭时排期作业的闸门是关的");
                    assertTrue(
                            researchScheduling
                                    .runForDate(
                                            java.time.LocalDate.now(
                                                    java.time.ZoneId.of("Asia/Shanghai")))
                                    .stream()
                                    .allMatch(com.crdp.framework.job.TenantJobResult::success),
                            "闸门关着时作业按正常跳过记成功");
                    assertEquals(rows, researchRows(prefix), "关闭不动数据，作业也没有新增研究任务");

                    var reopened =
                            post(
                                    Map.of("reason", "科研试点恢复（示例）"),
                                    "/api/platform/tenants/"
                                            + f.tenantId
                                            + "/modules/research/open",
                                    loginPlatform("platform.admin"));
                    assertEquals(0, code(reopened), reopened.toString());
                    assertEquals("OPEN", data(reopened).get("status"));
                    assertEquals("CLOSED", data(reopened).get("previousStatus"));
                    assertTrue(jobGateOpen(f), "重新开通后排期作业的闸门重新打开");
                    assertEquals(rows, researchRows(prefix), "重新开通不补录、不改数据");
                    assertEquals(seen, whatTheMemberSees(f, member), "重新开通后项目成员看到的内容与关闭前一致");
                    assertTrue(
                            menuTitles(request(HttpMethod.GET, "/api/hospital/menus", member, null))
                                    .contains("科研项目"),
                            "重新开通后菜单恢复科研项目");
                });
    }

    /** 场景 13：研究报告与附件按研究隔离，上传、归档、映射、下载都校验授权；入组这一层到此结束。 */
    @Test
    @Order(25)
    void research13_reports() {
        forEachFlow(
                "场景 13 研究报告",
                f -> {
                    try {
                        verifyResearchReports(
                                f.record,
                                f.extraRecord,
                                f.admin,
                                f.prefix,
                                f.patient,
                                f.day,
                                f.form);
                    } finally {
                        cleanEnrollmentData(f);
                    }
                });
    }

    /** 场景 14：已存在但用途不同的表单、未发布的版本都不能作为方案基线（原方案场景的尾部）；方案这一层到此结束。 */
    @Test
    @Order(26)
    void research14_protocolBaselineGuard() {
        forEachFlow(
                "场景 14 方案基线用途校验",
                f -> {
                    String path = f.detail + "/protocols";
                    String lead = f.doctor;
                    String member = f.admin;
                    Map<String, Object> draft = f.draft;
                    try {

                        // 已存在但用途不同的表单、未发布的版本均不能作为基线。
                        for (var invalidBaseline :
                                List.of(
                                        Map.of("formCode", "C_PROGRAM_FU", "formVersion", 1),
                                        Map.of("formCode", "A_BASELINE", "formVersion", 999999))) {
                            draft.put("baseline", invalidBaseline);
                            var invalid = post(draft, path, lead);
                            assertEquals(0, code(invalid));
                            assertEquals(
                                    40001,
                                    code(
                                            post(
                                                    Map.of("baseVersion", 1),
                                                    path
                                                            + "/"
                                                            + data(invalid).get("id")
                                                            + "/publish",
                                                    lead)));
                        }
                        assertEquals(
                                2, data(request(HttpMethod.GET, path, member, null)).get("total"));
                    } finally {
                        cleanProtocolFixture(f);
                    }
                });
    }

    /**
     * 场景 12b（RS-17，验收「不同方案」）：A 按年度随访、B 按术后 30 / 90 天排期，采集题目不同。
     * 用第二名患者检查计划日期、表单版本与落库的研究入组；起算日设在一年多以前，入组前已结束窗口的次数按补录建任务，结果不依赖调度作业的执行时机。
     * 顺带固化并发提交只落一次（验收「再入组与并发」）与普通批量入口看不到研究数据（RS-16 入口核对时只靠 legacy 视图结构保证的两处之一）。 须在方案 13
     * 之前执行：那一场景结束时清掉入组层的夹具（第一名患者、第二研究）；方案 14 结束时清掉方案夹具的表单。
     */
    @Test
    @Order(22)
    void research12b_differentPlansAreScheduledIndependently() {
        forEachFlow(
                "场景 12b 不同方案排期",
                f -> {
                    String prefix = f.prefix;
                    String code = researchProjectCode;
                    String admin = f.admin;
                    String fixture = f.fixture;
                    String projects = "/api/hospital/research/projects";
                    List<Long> plans = new java.util.ArrayList<>();
                    long patient = 0;
                    try {
                        long yearly =
                                insertResearchPlan(
                                        prefix,
                                        "RS17-Y-" + code,
                                        "年度随访（示例）",
                                        List.of(new PlanOffset(1, "YEAR")));
                        long postOp =
                                insertResearchPlan(
                                        prefix,
                                        "RS17-D-" + code,
                                        "术后随访（示例）",
                                        List.of(
                                                new PlanOffset(30, "DAY"),
                                                new PlanOffset(90, "DAY")));
                        plans.add(yearly);
                        plans.add(postOp);
                        List<String> yearlyNodes = planNodes(prefix, yearly);
                        List<String> postOpNodes = planNodes(prefix, postOp);

                        // A：年度随访，采集第 2 版表单（字段 f902）；B：术后 30 天采程控表单、90 天采第 1 版表单（字段 f901）
                        String aPath = projects + "/" + f.projectId;
                        String bPath = projects + "/" + f.projectB;
                        var yearlyProtocol =
                                post(
                                        Map.of(
                                                "planId",
                                                String.valueOf(yearly),
                                                "baseline",
                                                Map.of("formCode", "A_BASELINE", "formVersion", 1),
                                                "nodes",
                                                List.of(binding(yearlyNodes.get(0), fixture, 2)),
                                                "baseVersion",
                                                0),
                                        aPath + "/protocols",
                                        f.doctor);
                        assertEquals(0, code(yearlyProtocol), yearlyProtocol.toString());
                        assertEquals(
                                0,
                                code(
                                        post(
                                                Map.of("baseVersion", 1),
                                                aPath
                                                        + "/protocols/"
                                                        + data(yearlyProtocol).get("id")
                                                        + "/publish",
                                                f.doctor)));
                        var postOpProtocol =
                                post(
                                        Map.of(
                                                "planId",
                                                String.valueOf(postOp),
                                                "baseline",
                                                Map.of("formCode", "A_BASELINE", "formVersion", 1),
                                                "nodes",
                                                List.of(
                                                        binding(
                                                                postOpNodes.get(0),
                                                                "C_PROGRAM_FU",
                                                                1),
                                                        binding(postOpNodes.get(1), fixture, 1)),
                                                "baseVersion",
                                                0),
                                        bPath + "/protocols",
                                        admin);
                        assertEquals(0, code(postOpProtocol), postOpProtocol.toString());
                        assertEquals(
                                0,
                                code(
                                        post(
                                                Map.of("baseVersion", 1),
                                                bPath
                                                        + "/protocols/"
                                                        + data(postOpProtocol).get("id")
                                                        + "/publish",
                                                admin)));

                        // 第二名患者：手术日（起算日）= 今天 − 400 天，三个节点在入组前都已过窗口
                        String marker = "RS17-" + code;
                        var cipher =
                                com.crdp.framework.tenant.TenantContext.callAsTenant(
                                        f.tenantId,
                                        f.tenant,
                                        () ->
                                                List.of(
                                                        crypto.encrypt(
                                                                "pt-patient-mrn", "不同方案病案（示例）"),
                                                        crypto.encrypt(
                                                                "pt-patient-name", "不同方案患者（示例）")));
                        root.update(
                                "INSERT INTO "
                                        + prefix
                                        + "pt_patient(mrn_cipher,mrn_blind,name_cipher,name_blind,gender,ward_id,surgery_date)"
                                        + " VALUES(?,?,?,?,'F',1,?)",
                                cipher.get(0),
                                marker,
                                cipher.get(1),
                                marker,
                                java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"))
                                        .minusDays(400));
                        patient =
                                root.queryForObject(
                                        "SELECT id FROM " + prefix + "pt_patient WHERE mrn_blind=?",
                                        Long.class,
                                        marker);
                        var enrolledA =
                                post(
                                        Map.of(
                                                "protocolId",
                                                data(yearlyProtocol).get("id"),
                                                "patientId",
                                                patient),
                                        aPath + "/enrollments",
                                        admin);
                        assertEquals(0, code(enrolledA), enrolledA.toString());
                        var enrolledB =
                                post(
                                        Map.of(
                                                "protocolId",
                                                data(postOpProtocol).get("id"),
                                                "patientId",
                                                patient),
                                        bPath + "/enrollments",
                                        admin);
                        assertEquals(0, code(enrolledB), enrolledB.toString());

                        // 计划日期各按各的计划；表单版本取方案绑定的版本；窗口在入组前已结束，建为补录任务
                        java.time.LocalDate surgery =
                                java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"))
                                        .minusDays(400);
                        List<Map<String, Object>> tasks =
                                root.queryForList(
                                        "SELECT t.id,t.research_project_id AS projectId,t.research_enrollment_id AS enrollmentId,"
                                                + "DATE(t.plan_date) AS planDate,t.form_code AS formCode,"
                                                + "t.form_version AS formVersion,t.create_type AS createType,"
                                                + "t.node_id AS nodeId,t.assignee_id AS assigneeId FROM "
                                                + prefix
                                                + "fu_task t WHERE t.patient_id=? ORDER BY t.plan_date,t.id",
                                        patient);
                        assertEquals(
                                List.of(
                                        List.of(
                                                f.projectB,
                                                surgery.plusDays(30).toString(),
                                                "C_PROGRAM_FU",
                                                "1",
                                                "BACKFILL"),
                                        List.of(
                                                f.projectB,
                                                surgery.plusDays(90).toString(),
                                                fixture,
                                                "1",
                                                "BACKFILL"),
                                        List.of(
                                                f.projectId,
                                                surgery.plusYears(1).toString(),
                                                fixture,
                                                "2",
                                                "BACKFILL")),
                                tasks.stream()
                                        .map(
                                                row ->
                                                        List.of(
                                                                String.valueOf(
                                                                        row.get("projectId")),
                                                                String.valueOf(row.get("planDate")),
                                                                String.valueOf(row.get("formCode")),
                                                                String.valueOf(
                                                                        row.get("formVersion")),
                                                                String.valueOf(
                                                                        row.get("createType"))))
                                        .toList(),
                                "两个研究各按自己的计划排期");
                        String enrollmentA = String.valueOf(data(enrolledA).get("id"));
                        String enrollmentB = String.valueOf(data(enrolledB).get("id"));
                        assertEquals(
                                List.of(enrollmentB, enrollmentB, enrollmentA),
                                tasks.stream()
                                        .map(row -> String.valueOf(row.get("enrollmentId")))
                                        .toList(),
                                "任务落在各自的研究入组上");
                        assertEquals(
                                2,
                                root.queryForObject(
                                        "SELECT COUNT(*) FROM "
                                                + prefix
                                                + "rs_enrollment WHERE patient_id=? AND status='ACTIVE'",
                                        Integer.class,
                                        patient));
                        for (String view : List.of("fu_legacy_task", "fu_legacy_enrollment")) {
                            assertEquals(
                                    0,
                                    root.queryForObject(
                                            "SELECT COUNT(*) FROM "
                                                    + prefix
                                                    + view
                                                    + " WHERE patient_id=?",
                                            Integer.class,
                                            patient),
                                    view + " 不含研究数据");
                        }

                        // 普通批量入口看不到研究数据：研究任务按不存在跳过且不被改派；研究入组不算普通计划的「已在组」
                        long researchTask = ((Number) tasks.get(0).get("id")).longValue();
                        long nurse =
                                root.queryForObject(
                                        "SELECT id FROM "
                                                + prefix
                                                + "sys_user WHERE username='nurse.demo'",
                                        Long.class);
                        var assign =
                                post(
                                        Map.of(
                                                "taskIds",
                                                List.of(researchTask),
                                                "assigneeId",
                                                nurse,
                                                "reason",
                                                "批量改派用例（示例）"),
                                        "/api/hospital/followup/tasks/batch-assign",
                                        admin);
                        assertEquals(0, code(assign), assign.toString());
                        Map<?, ?> assignItem =
                                (Map<?, ?>) ((List<?>) data(assign).get("items")).get(0);
                        assertEquals("SKIP", assignItem.get("outcome"));
                        assertEquals("TASK_NOT_FOUND", assignItem.get("reason"));
                        assertEquals(0, data(assign).get("succeeded"));
                        assertEquals(
                                tasks.get(0).get("assigneeId"),
                                root.queryForObject(
                                        "SELECT assignee_id FROM " + prefix + "fu_task WHERE id=?",
                                        Long.class,
                                        researchTask),
                                "研究任务的负责人不变");
                        var preview =
                                post(
                                        Map.of("patientIds", List.of(patient)),
                                        "/api/hospital/followup/plans/"
                                                + yearly
                                                + "/enrollments/batch-preview",
                                        admin);
                        assertEquals(0, code(preview), preview.toString());
                        Map<?, ?> previewItem =
                                (Map<?, ?>) ((List<?>) data(preview).get("items")).get(0);
                        assertEquals("ENROLL", previewItem.get("outcome"), "研究入组不算普通计划在组");

                        // 并发提交（验收「再入组与并发」）：同一条补录记录被两个请求同时提交，只落一次
                        long yearlyTask = ((Number) tasks.get(2).get("id")).longValue();
                        String yearlyEnrollment =
                                "/api/hospital/research/patients/"
                                        + patient
                                        + "/enrollments/"
                                        + enrollmentA;
                        var created =
                                post(
                                        Map.of(
                                                "nodeId",
                                                tasks.get(2).get("nodeId"),
                                                "visitDate",
                                                surgery.plusYears(1).toString(),
                                                "taskId",
                                                yearlyTask),
                                        yearlyEnrollment + "/records/backfill",
                                        admin);
                        assertEquals(0, code(created), created.toString());
                        String concurrentRecord =
                                yearlyEnrollment + "/records/" + data(created).get("id");
                        Map<String, Object> answer =
                                Map.of(
                                        "baseVersion",
                                        0,
                                        "visitDate",
                                        surgery.plusYears(1).toString(),
                                        "data",
                                        Map.of("f902", "并发提交用例（示例）"));
                        var concurrent =
                                java.util.concurrent.CompletableFuture.supplyAsync(
                                        () -> post(answer, concurrentRecord + "/submit", admin));
                        var direct = post(answer, concurrentRecord + "/submit", admin);
                        var deferred = concurrent.join();
                        for (var response : List.of(deferred, direct)) {
                            assertTrue(
                                    code(response) == 0 || code(response) == 40901,
                                    "并发提交只能成功或按已提交拒绝：" + response);
                            if (code(response) == 0) {
                                assertEquals(
                                        data(created).get("id"),
                                        ((Map<?, ?>) data(response).get("record")).get("id"),
                                        "重复提交返回同一条记录");
                            }
                        }
                        assertTrue(code(deferred) == 0 || code(direct) == 0, "并发提交至少成功一次");
                        assertEquals(
                                List.of("SUBMITTED"),
                                root.queryForList(
                                        "SELECT status FROM "
                                                + prefix
                                                + "fu_record WHERE research_enrollment_id=? AND task_id=?",
                                        String.class,
                                        Long.parseLong(enrollmentA),
                                        yearlyTask),
                                "并发提交只落一条记录");
                        assertEquals(
                                1,
                                root.queryForObject(
                                        "SELECT COUNT(*) FROM "
                                                + prefix
                                                + "fe_field_history WHERE record_type='FU_RECORD' AND record_id=?",
                                        Integer.class,
                                        Long.parseLong(String.valueOf(data(created).get("id")))),
                                "字段历史只记一次提交");
                        assertEquals(
                                "COMPLETED",
                                root.queryForObject(
                                        "SELECT status FROM " + prefix + "fu_task WHERE id=?",
                                        String.class,
                                        yearlyTask));
                    } finally {
                        if (patient > 0) {
                            cleanSecondPatient(prefix, patient);
                        }
                        if (!plans.isEmpty()) {
                            String ids =
                                    plans.stream()
                                            .map(String::valueOf)
                                            .collect(java.util.stream.Collectors.joining(","));
                            root.update(
                                    "DELETE FROM "
                                            + prefix
                                            + "rs_protocol WHERE plan_id IN ("
                                            + ids
                                            + ")");
                            root.update(
                                    "DELETE FROM "
                                            + prefix
                                            + "fu_plan_node WHERE plan_id IN ("
                                            + ids
                                            + ")");
                            root.update(
                                    "DELETE FROM " + prefix + "fu_plan WHERE id IN (" + ids + ")");
                        }
                    }
                });
    }

    /**
     * 场景 12c（RS-17，验收「跨租户」）：两个演示租户的项目编码相同、建项顺序相同，项目、患者、入组的数字编号在各院一样。
     * 给本院的两个项目名打上租户标记，再用本院会话按对方租户的编号去取：带名字的结果必须是本院的（带本院标记），列表的条数必须等于本院库里的条数， 本院没有这个编号的对象时
     * 40400；按编码检索只出本院的项目。 须在方案 13 之前执行：那一场景结束时清掉入组层的夹具。
     */
    @Test
    @Order(23)
    void research12c_otherTenantsObjectsAreInvisible() {
        forEachFlow(
                "场景 12c 跨租户不混读",
                f -> {
                    ResearchFlow other =
                            FLOWS.values().stream()
                                    .filter(o -> o.tenantId != f.tenantId)
                                    .findFirst()
                                    .orElseThrow();
                    // 对方租户的场景链中断时没有可比的对象编号，本租户无从核对
                    if (other.brokenAt != null
                            || other.patient <= 0
                            || other.projectB == null
                            || other.a1 == null) {
                        return;
                    }
                    String admin = f.admin;
                    String projects = "/api/hospital/research/projects";
                    String nameA = "科研项目 A·" + f.tenant + "（示例）";
                    String nameB = "科研项目 B·" + f.tenant + "（示例）";
                    String nameBefore = ownProjectName(f, f.projectId);
                    String nameBeforeB = ownProjectName(f, f.projectB);
                    try {
                        root.update(
                                "UPDATE " + f.prefix + "rs_project SET name=? WHERE id=?",
                                nameA,
                                f.projectId);
                        root.update(
                                "UPDATE " + f.prefix + "rs_project SET name=? WHERE id=?",
                                nameB,
                                f.projectB);

                        // 按对方租户的项目编号取详情、方案列表与成员：编号在本院对应哪个项目，取到的就是哪个
                        for (String id : List.of(other.projectId, other.projectB)) {
                            String expected = ownProjectName(f, id);
                            var detail = request(HttpMethod.GET, projects + "/" + id, admin, null);
                            if (expected == null) {
                                assertEquals(40400, code(detail), "本院没有这个编号的项目：" + id);
                                continue;
                            }
                            assertEquals(0, code(detail), detail.toString());
                            assertEquals(expected, data(detail).get("name"), "取到的是本院的项目，不是对方的");
                            for (List<String> listing :
                                    List.of(
                                            List.of("protocols", "rs_protocol WHERE project_id=?"),
                                            List.of(
                                                    "members",
                                                    "rs_project_member WHERE project_id=?"))) {
                                var page =
                                        request(
                                                HttpMethod.GET,
                                                projects + "/" + id + "/" + listing.get(0),
                                                admin,
                                                null);
                                assertTrue(code(page) == 0 || code(page) == 40400, page.toString());
                                if (code(page) == 0) {
                                    assertEquals(
                                            root.queryForObject(
                                                    "SELECT COUNT(*) FROM "
                                                            + f.prefix
                                                            + listing.get(1),
                                                    Integer.class,
                                                    Long.parseLong(id)),
                                            data(page).get("total"),
                                            listing.get(0) + " 列表是本院该项目的");
                                }
                            }
                        }

                        // 按对方租户的患者、入组编号取出组历史、任务与记录：取到的都是本院该患者、该入组的
                        String scoped =
                                "/api/hospital/research/patients/" + other.patient + "/enrollments";
                        var history = request(HttpMethod.GET, scoped, admin, null);
                        assertTrue(
                                code(history) == 0 || code(history) == 40400, history.toString());
                        if (code(history) == 0) {
                            List<?> rows = pageItems(history);
                            if (other.patient == f.patient) {
                                assertTrue(!rows.isEmpty(), "本院这个编号的患者有研究入组，入组历史不应为空");
                            }
                            for (Object row : rows) {
                                assertTrue(
                                        carriesOwnMark(f, ((Map<?, ?>) row).get("projectName")),
                                        "取到的入组挂在本院的项目上：" + row);
                            }
                        }
                        String enrollment = scoped + "/" + other.a1;
                        var tasks = request(HttpMethod.GET, enrollment + "/tasks", admin, null);
                        if (code(tasks) == 0) {
                            assertEquals(
                                    root.queryForObject(
                                            "SELECT COUNT(*) FROM "
                                                    + f.prefix
                                                    + "fu_task WHERE patient_id=? AND research_enrollment_id=?",
                                            Integer.class,
                                            other.patient,
                                            Long.parseLong(other.a1)),
                                    data(tasks).get("total"),
                                    "任务列表是本院该入组的");
                        } else {
                            assertEquals(40400, code(tasks), tasks.toString());
                        }
                        var recordList =
                                request(HttpMethod.GET, enrollment + "/records", admin, null);
                        if (code(recordList) == 0) {
                            assertEquals(
                                    root.queryForObject(
                                            "SELECT COUNT(*) FROM "
                                                    + f.prefix
                                                    + "fu_record WHERE research_enrollment_id=? AND deleted=0",
                                            Integer.class,
                                            Long.parseLong(other.a1)),
                                    data(recordList).get("total"),
                                    "记录列表是本院该入组的");
                        } else {
                            assertEquals(40400, code(recordList), recordList.toString());
                        }

                        // 两个租户的项目编码相同：按编码检索只出本院的项目
                        List<?> found = pageItems(request(HttpMethod.GET, f.search, admin, null));
                        assertTrue(!found.isEmpty(), "按编码应检索到本院的项目");
                        for (Object row : found) {
                            Map<?, ?> item = (Map<?, ?>) row;
                            assertTrue(carriesOwnMark(f, item.get("name")), "检索结果只含本院的项目：" + item);
                        }
                    } finally {
                        root.update(
                                "UPDATE " + f.prefix + "rs_project SET name=? WHERE id=?",
                                nameBefore,
                                f.projectId);
                        root.update(
                                "UPDATE " + f.prefix + "rs_project SET name=? WHERE id=?",
                                nameBeforeB,
                                f.projectB);
                    }
                });
    }

    /** 场景 15（最后执行，移除成员后其他场景都没法跑）：成员列表、移除成员、访问同步收窄。 */
    @Test
    @Order(27)
    void research15_memberRevokedAccessShrinks() {
        forEachFlow(
                "场景 15 移除项目成员",
                f -> {
                    String admin = f.admin;
                    String search = f.search;
                    String target = f.target;
                    String doctor = f.doctor;
                    String detail = f.detail;
                    try {
                        assertEquals(
                                2,
                                data(request(HttpMethod.GET, detail + "/members", doctor, null))
                                        .get("total"));
                        assertEquals(
                                40400,
                                code(request(HttpMethod.GET, detail + "/members", admin, null)));
                        assertEquals(
                                40900,
                                code(
                                        request(
                                                HttpMethod.DELETE,
                                                target + "?baseVersion=1",
                                                doctor,
                                                null)));
                        assertEquals(
                                3,
                                data(request(
                                                HttpMethod.DELETE,
                                                target + "?baseVersion=2",
                                                doctor,
                                                null))
                                        .get("version"));
                        assertEquals(40400, code(request(HttpMethod.GET, detail, admin, null)));
                        assertEquals(
                                0, data(request(HttpMethod.GET, search, admin, null)).get("total"));
                    } finally {
                        cleanAccessGrants(f);
                        cleanExportGrant(f);
                    }
                });
    }

    /** 场景 16（RS-16a）：场景链结束后再核对一次关闭影响评估的在组人数（退出、再入组的增减都要反映）。 */
    @Test
    @Order(28)
    void research16_moduleCloseImpactCountsActiveEnrollments() {
        forEachFlow(
                "场景 16 关闭影响评估带在组人数",
                f -> {
                    Map<String, Object> impact =
                            data(
                                    request(
                                            HttpMethod.GET,
                                            "/api/platform/tenants/"
                                                    + f.tenantId
                                                    + "/modules/research/close-impact",
                                            loginPlatform("platform.admin"),
                                            null));
                    assertEquals("research", impact.get("moduleCode"));
                    long active =
                            root.queryForObject(
                                    "SELECT COUNT(*) FROM "
                                            + f.prefix
                                            + "rs_enrollment WHERE status='ACTIVE'",
                                    Long.class);
                    // 场景 6 起有退出与再入组，这里不断言具体人数，只核对与租户库一致
                    assertEquals(
                            active, ((Number) impact.get("activeEnrollmentCount")).longValue());
                });
    }

    /** 场景 16b（RS-17，验收「开关关闭 40301」）：平台端关闭科研模块后，医院端科研接口一律 40301、菜单收回、排期作业的闸门关上；数据与角色授权保留。 */
    @Test
    @Order(29)
    void research16b_closedModuleRejectsHospitalAccess() {
        forEachFlow(
                "场景 16b 关闭科研模块",
                f -> {
                    String doctor = f.doctor;
                    // 入组层的数据已在前面的场景里清掉，这里还留着项目与成员
                    Map<String, Integer> rows = researchRows(f.prefix);
                    assertTrue(
                            rows.get("rs_project") > 0 && rows.get("rs_project_member") > 0,
                            "项目与成员应在：" + rows);
                    assertTrue(jobGateOpen(f));
                    var closed =
                            post(
                                    Map.of("reason", "科研试点暂停（示例）"),
                                    "/api/platform/tenants/"
                                            + f.tenantId
                                            + "/modules/research/close",
                                    loginPlatform("platform.admin"));
                    assertEquals(0, code(closed), closed.toString());
                    assertEquals("CLOSED", data(closed).get("status"));

                    for (String path :
                            List.of(f.search, f.detail, f.detail + "/protocols", f.history)) {
                        assertEquals(
                                40301,
                                code(request(HttpMethod.GET, path, doctor, null)),
                                "模块关闭后科研接口应 40301：" + path);
                    }
                    assertFalse(
                            menuTitles(request(HttpMethod.GET, "/api/hospital/menus", doctor, null))
                                    .contains("科研项目"),
                            "关闭后菜单应收回科研项目");
                    assertFalse(jobGateOpen(f), "模块关闭时排期作业的闸门是关的");
                    // 只收回菜单与接口：数据保留
                    assertEquals(rows, researchRows(f.prefix), "关闭不动数据");
                });
    }

    /** 方案节点的偏移（场景 12b 的计划夹具）。 */
    private record PlanOffset(int value, String unit) {}

    /**
     * 场景 12b 的计划夹具（RS-17）：PUBLISHED、起算字段 SURGERY_DATE、一个 FIXED 子计划，子计划下每个偏移一个采集节点；
     * 入组前已过窗口的次数补建为补录任务。
     */
    private long insertResearchPlan(
            String prefix, String code, String name, List<PlanOffset> offsets) {
        root.update(
                "INSERT INTO "
                        + prefix
                        + "fu_plan(code,name,version,status,start_date_field) VALUES(?,?,1,'PUBLISHED','SURGERY_DATE')",
                code,
                name);
        long plan =
                root.queryForObject(
                        "SELECT id FROM " + prefix + "fu_plan WHERE code=?", Long.class, code);
        root.update(
                "INSERT INTO "
                        + prefix
                        + "fu_plan_node(plan_id,node_type,name,repeat_mode,repeat_count) VALUES(?,'SUBPLAN','子计划（示例）','FIXED',1)",
                plan);
        long parent =
                root.queryForObject(
                        "SELECT id FROM " + prefix + "fu_plan_node WHERE plan_id=?",
                        Long.class,
                        plan);
        for (PlanOffset offset : offsets) {
            root.update(
                    "INSERT INTO "
                            + prefix
                            + "fu_plan_node(plan_id,parent_id,node_type,name,task_type,offset_value,offset_unit,passed_window_action)"
                            + " VALUES(?,?,'NODE',?,'FORM',?,?,'BACKFILL')",
                    plan,
                    parent,
                    name + " +" + offset.value() + " " + offset.unit() + "（示例）",
                    offset.value(),
                    offset.unit());
        }
        return plan;
    }

    /** 计划下的采集节点（NODE）编号，按 id 升序。 */
    private List<String> planNodes(String prefix, long plan) {
        return root.queryForList(
                "SELECT id FROM "
                        + prefix
                        + "fu_plan_node WHERE plan_id=? AND node_type='NODE' ORDER BY id",
                String.class,
                plan);
    }

    private static Map<String, Object> binding(String nodeId, String formCode, int formVersion) {
        return Map.of(
                "nodeId", nodeId, "form", Map.of("formCode", formCode, "formVersion", formVersion));
    }

    /** 场景 12b 的第二名患者：研究任务的通知与事件、研究记录及其字段历史、任务、研究入组，最后删患者。 */
    private void cleanSecondPatient(String prefix, long patient) {
        for (String table : List.of("ntf_message", "ntf_send_log")) {
            root.update(
                    "DELETE FROM "
                            + prefix
                            + table
                            + " WHERE research_task_id IN (SELECT id FROM "
                            + prefix
                            + "fu_task WHERE patient_id=?)",
                    patient);
        }
        root.update(
                "DELETE FROM "
                        + prefix
                        + "sys_outbox WHERE event_type IN ('ResearchTaskOpened','ResearchTaskOverdue')"
                        + " AND JSON_EXTRACT(payload,'$.taskId') IN (SELECT id FROM "
                        + prefix
                        + "fu_task WHERE patient_id=?)",
                patient);
        root.update(
                "DELETE FROM "
                        + prefix
                        + "fe_field_history WHERE record_type='FU_RECORD' AND record_id IN (SELECT id FROM "
                        + prefix
                        + "fu_record WHERE patient_id=?)",
                patient);
        root.update("DELETE FROM " + prefix + "fu_record WHERE patient_id=?", patient);
        root.update("DELETE FROM " + prefix + "fu_task WHERE patient_id=?", patient);
        root.update("DELETE FROM " + prefix + "fu_enrollment WHERE patient_id=?", patient);
        root.update("DELETE FROM " + prefix + "rs_enrollment WHERE patient_id=?", patient);
        root.update("DELETE FROM " + prefix + "pt_patient WHERE id=?", patient);
    }

    /** 场景 12c：本院库里这个项目编号的项目名；没有这个编号时返回 null。 */
    private String ownProjectName(ResearchFlow f, String id) {
        return root.query(
                "SELECT name FROM " + f.prefix + "rs_project WHERE id=?",
                rs -> rs.next() ? rs.getString(1) : null,
                Long.parseLong(id));
    }

    /** 场景 12c：项目名是否带本院的租户标记（场景里给本院项目临时改的名）。 */
    private static boolean carriesOwnMark(ResearchFlow f, Object name) {
        return name != null && String.valueOf(name).contains("·" + f.tenant + "（示例）");
    }

    /** 场景 12d：项目成员经医院端接口看到的研究内容（入组历史、任务、记录、基线、项目与方案），关闭前后逐项比对。 */
    private Map<String, Object> whatTheMemberSees(ResearchFlow f, String token) {
        Map<String, Object> seen = new java.util.TreeMap<>();
        Map<String, String> paths =
                Map.of(
                        "入组历史", f.history,
                        "任务", f.a + "/tasks",
                        "记录", f.a + "/records",
                        "基线", f.history + "/" + f.rejoined + "/baseline",
                        "项目", f.detail,
                        "方案", f.detail + "/protocols");
        for (Map.Entry<String, String> path : paths.entrySet()) {
            Map<String, Object> response = request(HttpMethod.GET, path.getValue(), token, null);
            assertEquals(0, code(response), path.getKey() + "：" + response);
            seen.put(path.getKey(), data(response));
        }
        return seen;
    }

    /** 场景 12d、16b：科研相关的行数——科研自己的表，以及基表里带研究归属的任务、记录、入组、报告单、附件和研究任务的站内信。 */
    private Map<String, Integer> researchRows(String prefix) {
        Map<String, Integer> rows = new java.util.TreeMap<>();
        for (String table :
                List.of(
                        "rs_project",
                        "rs_project_member",
                        "rs_protocol",
                        "rs_enrollment",
                        "rs_baseline_section",
                        "rs_baseline_lock",
                        "rs_contact_log")) {
            rows.put(
                    table,
                    root.queryForObject("SELECT COUNT(*) FROM " + prefix + table, Integer.class));
        }
        Map<String, String> owned =
                Map.of(
                        "研究任务", "fu_task WHERE research_enrollment_id IS NOT NULL",
                        "研究记录", "fu_record WHERE research_enrollment_id IS NOT NULL",
                        "研究入组", "fu_enrollment WHERE research_enrollment_id IS NOT NULL",
                        "研究报告单", "rpt_report WHERE research_enrollment_id IS NOT NULL",
                        "研究附件", "sys_file WHERE research_enrollment_id IS NOT NULL",
                        "研究站内信", "ntf_message WHERE research_task_id IS NOT NULL");
        for (Map.Entry<String, String> entry : owned.entrySet()) {
            rows.put(
                    entry.getKey(),
                    root.queryForObject(
                            "SELECT COUNT(*) FROM " + prefix + entry.getValue(), Integer.class));
        }
        return rows;
    }

    /** 排期作业的闸门（ResearchNoticeService.openForJob）：科研与随访两个模块都开通才开；作业体在租户上下文里读它。 */
    private boolean jobGateOpen(ResearchFlow f) {
        return Boolean.TRUE.equals(
                com.crdp.framework.tenant.TenantContext.callAsTenant(
                        f.tenantId, f.tenant, () -> researchNotices.openForJob()));
    }

    /** 场景链结束（或中断）后的兜底清理：顺序与原先各层 finally 由内到外一致，一个租户清理失败不影响其余租户。 */
    @AfterAll
    void cleanResearchData() {
        if (FLOWS.isEmpty()) {
            return;
        }
        String platformToken = loginPlatform("platform.admin");
        String projectCode = researchProjectCode;
        List<Throwable> failures = new java.util.ArrayList<>();
        for (ResearchFlow f : FLOWS.values()) {
            long tenantId = f.tenantId;
            String schema = f.schema;
            try {
                restoreResearchExport(f);
                cleanEnrollmentData(f);
                cleanProtocolFixture(f);
                cleanAccessGrants(f);
                cleanExportGrant(f);
                // 开通场景：关闭模块，删项目成员与项目
                post(
                        Map.of("reason", "科研试点结束（示例）"),
                        "/api/platform/tenants/" + tenantId + "/modules/research/close",
                        platformToken);
                root.update(
                        "DELETE FROM "
                                + schema
                                + ".rs_project_member WHERE project_id IN (SELECT id FROM "
                                + schema
                                + ".rs_project WHERE code=?)",
                        projectCode);
                root.update("DELETE FROM " + schema + ".rs_project WHERE code=?", projectCode);
            } catch (Throwable ex) {
                failures.add(ex);
            }
        }
        FLOWS.clear();
        if (!failures.isEmpty()) {
            AssertionError error = new AssertionError("科研场景链清理失败：" + failures);
            failures.forEach(error::addSuppressed);
            throw error;
        }
    }

    /** 收回场景 12 里平台放开的「导出研究统计」（F5）；保存时平台会自动收回各角色对它的授权。 */
    private void restoreResearchExport(ResearchFlow f) {
        if (!f.exportReleased) {
            return;
        }
        request(
                HttpMethod.PUT,
                "/api/platform/tenants/" + f.tenantId + "/scope",
                loginPlatform("platform.admin"),
                Map.of(
                        "assignableMenuIds",
                        f.assignableBefore,
                        "sensitiveReasons",
                        Map.of(),
                        "reason",
                        "收回研究统计导出（示例）"));
        platform.update(
                "DELETE FROM plt_scope_log WHERE tenant_id=? AND id>?",
                f.tenantId,
                f.scopeLogMaxId);
        f.exportReleased = false;
    }

    /** 入组这一层产生的数据（原先是 verifyResearchEnrollment 的 finally）：患者与两个项目的全部研究数据。 */
    private void cleanEnrollmentData(ResearchFlow f) {
        String prefix = f.prefix;
        if (f.patient > 0) {
            long patient = f.patient;
            for (String table :
                    List.of(
                            "rpt_report_file",
                            "rpt_report_link",
                            "rpt_indicator_value",
                            "rpt_report")) {
                root.update("DELETE FROM " + prefix + table + " WHERE patient_id=?", patient);
            }
            root.update(
                    "DELETE FROM "
                            + prefix
                            + "sys_file WHERE research_enrollment_id IN (SELECT id FROM "
                            + prefix
                            + "rs_enrollment WHERE patient_id=?)",
                    patient);
            String exportIds =
                    "SELECT x.export_id FROM "
                            + prefix
                            + "rs_stats_export x JOIN "
                            + prefix
                            + "rs_enrollment e ON e.project_id=x.project_id WHERE e.patient_id=?";
            root.update(
                    "DELETE FROM "
                            + prefix
                            + "job_export_approval WHERE export_id IN ("
                            + exportIds
                            + ")",
                    patient);
            root.update(
                    "DELETE FROM " + prefix + "job_export WHERE id IN (" + exportIds + ")",
                    patient);
            String importProjects =
                    "SELECT project_id FROM " + prefix + "rs_enrollment WHERE patient_id=?";
            root.update(
                    "DELETE FROM "
                            + prefix
                            + "rs_import_row WHERE job_id IN "
                            + "(SELECT id FROM "
                            + prefix
                            + "rs_import_job WHERE project_id IN ("
                            + importProjects
                            + "))",
                    patient);
            root.update(
                    "DELETE FROM "
                            + prefix
                            + "rs_import_job WHERE project_id IN ("
                            + importProjects
                            + ")",
                    patient);
            root.update("DELETE FROM " + prefix + "rs_contact_log WHERE patient_id=?", patient);
            root.update("DELETE FROM " + prefix + "fu_record WHERE patient_id=?", patient);
            for (String table : List.of("ntf_message", "ntf_send_log")) {
                root.update(
                        "DELETE FROM "
                                + prefix
                                + table
                                + " WHERE research_task_id IN "
                                + "(SELECT id FROM "
                                + prefix
                                + "fu_task WHERE patient_id=?)",
                        patient);
            }
            root.update(
                    "DELETE FROM "
                            + prefix
                            + "sys_outbox WHERE event_type IN ('ResearchTaskOpened','ResearchTaskOverdue')"
                            + " AND JSON_EXTRACT(payload,'$.taskId') IN (SELECT id FROM "
                            + prefix
                            + "fu_task WHERE patient_id=?)",
                    patient);
            root.update("DELETE FROM " + prefix + "fu_task WHERE patient_id=?", patient);
            root.update("DELETE FROM " + prefix + "fu_enrollment WHERE patient_id=?", patient);
            for (String table : List.of("rs_baseline_section", "rs_baseline_lock")) {
                root.update(
                        "DELETE FROM "
                                + prefix
                                + table
                                + " WHERE enrollment_id IN (SELECT id FROM "
                                + prefix
                                + "rs_enrollment WHERE patient_id=?)",
                        patient);
            }
            root.update("DELETE FROM " + prefix + "rs_enrollment WHERE patient_id=?", patient);
            root.update("DELETE FROM " + prefix + "pt_patient WHERE id=?", patient);
        }
        if (f.projectB != null) {
            String projectB = f.projectB;
            root.update("DELETE FROM " + prefix + "rs_protocol WHERE project_id=?", projectB);
            root.update("DELETE FROM " + prefix + "rs_project_member WHERE project_id=?", projectB);
            root.update("DELETE FROM " + prefix + "rs_project WHERE id=?", projectB);
        }
    }

    /** 方案这一层的夹具（原先是 verifyProtocolVersions 的 finally）：计划、节点与表单。 */
    private void cleanProtocolFixture(ResearchFlow f) {
        if (f.plan <= 0) {
            return;
        }
        long plan = f.plan;
        String fixture = f.fixture;
        String prefix = f.prefix;
        String projectId = f.projectId;
        root.update("DELETE FROM " + prefix + "rs_protocol WHERE project_id=?", projectId);
        root.update("DELETE FROM " + prefix + "fu_plan_node WHERE plan_id=?", plan);
        root.update("DELETE FROM " + prefix + "fu_plan WHERE id=?", plan);
        root.update("DELETE FROM " + prefix + "fe_form_version_field WHERE form_code=?", fixture);
        root.update("DELETE FROM " + prefix + "fe_form_version WHERE form_code=?", fixture);
        root.update("DELETE FROM " + prefix + "fe_form WHERE code=?", fixture);
    }

    /** 项目授权这一层的夹具（原先是 verifyProjectAccess 的 finally）：给医生角色加的菜单授权。 */
    private void cleanAccessGrants(ResearchFlow f) {
        if (f.role <= 0) {
            return;
        }
        long role = f.role;
        String schema = f.schema;
        root.update(
                "DELETE FROM "
                        + schema
                        + ".sys_role_menu WHERE role_id=? AND menu_id IN (9600,9602,9603,9604,9605)",
                role);
    }

    /**
     * 开通模块时直授给 TENANT_ADMIN 的「导出研究统计」：开通前没有的清掉。场景 12 的放开由 {@link
     * #restoreResearchExport(ResearchFlow)} 收回（收回时平台自动清掉角色授权）；场景链在场景 12 之前中断时没有人收回， 留在库里会让后面的用例（如
     * TenantBOnboardingMySqlIT 对比 A 与新开通租户的角色授权）对不上。
     */
    private void cleanExportGrant(ResearchFlow f) {
        if (!f.exportGrantedBefore) {
            // root 的连接没有默认库，带别名的多表 DELETE 会报 1046，所以用子查询
            root.update(
                    "DELETE FROM "
                            + f.prefix
                            + "sys_role_menu WHERE menu_id=9622 AND role_id IN"
                            + " (SELECT id FROM "
                            + f.prefix
                            + "sys_role WHERE code='TENANT_ADMIN')");
        }
    }

    /** TENANT_ADMIN 是否持有「导出研究统计」（9622）的授权。 */
    private boolean adminHoldsExport(ResearchFlow f) {
        return root.queryForObject(
                        "SELECT COUNT(*) FROM "
                                + f.prefix
                                + "sys_role_menu rm JOIN "
                                + f.prefix
                                + "sys_role r ON r.id = rm.role_id"
                                + " WHERE r.code='TENANT_ADMIN' AND rm.menu_id=9622",
                        Integer.class)
                > 0;
    }

    private static Map<?, ?> firstPageItem(Map<?, ?> response) {
        return (Map<?, ?>) ((List<?>) data(response).get("items")).getFirst();
    }

    private boolean hasResearchOption(
            Map<String, Object> result, String group, String key, String value) {
        return ((List<?>) data(result).get(group))
                .stream()
                        .map(item -> (Map<?, ?>) item)
                        .anyMatch(item -> value.equals(item.get(key)));
    }

    private void insertResearchFormField(String prefix, String form, int version, String key) {
        root.update(
                "INSERT INTO "
                        + prefix
                        + "fe_form_version_field(version_id,form_code,version,field_key,field_code,label,category_key,type) SELECT id,form_code,version,?,?,'研究问题（示例）','main','text' FROM "
                        + prefix
                        + "fe_form_version WHERE form_code=? AND version=?",
                key,
                key,
                form,
                version);
    }

    /** 统计与导出。返回管理员在此场景里重新登录后的会话（放开导出权限后旧会话不带新权限码）。 */
    private String verifyResearchStatistics(
            String a, String b, String prefix, long patient, String admin, ResearchFlow flow) {
        String tenant = prefix.substring(2, prefix.length() - 1);
        long aProject = enrollmentProject(a, prefix);
        long bProject = enrollmentProject(b, prefix);
        String rootPath = "/api/hospital/research/projects/";
        String aStats = rootPath + aProject + "/statistics";
        String bStats = rootPath + bProject + "/statistics";
        var aSummary = data(request(HttpMethod.GET, aStats, admin, null));
        var bSummary = data(request(HttpMethod.GET, bStats, admin, null));
        assertEquals(Map.of("patients", 1, "enrollments", 2, "visits", 1), aSummary);
        assertEquals(Map.of("patients", 1, "enrollments", 1, "visits", 2), bSummary);
        for (var metric : List.of("PATIENTS", "ENROLLMENTS", "VISITS")) {
            var drill = request(HttpMethod.GET, aStats + "/drill?metric=" + metric, admin, null);
            var items = pageItems(drill);
            assertEquals(
                    aSummary.get(metric.toLowerCase(java.util.Locale.ROOT)),
                    data(drill).get("total"));
            assertEquals(((Number) data(drill).get("total")).intValue(), items.size());
            // RS-16：明细行带显示用的标签；患者姓名与病案号按接收人的字段策略脱敏，不给明文
            Map<?, ?> row = (Map<?, ?>) items.getFirst();
            assertNotNull(row.get("patientName"), "明细行应带患者姓名（脱敏）");
            assertNotNull(row.get("mrn"), "明细行应带病案号（脱敏）");
            assertNotNull(row.get("wardLabel"), "明细行应带病区");
            assertNotNull(row.get("doctorLabel"), "明细行应带责任医生");
            assertFalse(row.get("patientName").toString().contains("研究患者（示例）"), "姓名不给明文");
            assertFalse(row.get("mrn").toString().contains("研究病案（示例）"), "病案号不给明文");
        }
        var enrollments =
                pageItems(
                        request(HttpMethod.GET, aStats + "/drill?metric=ENROLLMENTS", admin, null));
        assertEquals(
                java.util.Set.of("EXITED", "ACTIVE"),
                enrollments.stream()
                        .map(row -> ((Map<?, ?>) row).get("status"))
                        .collect(java.util.stream.Collectors.toSet()));
        var options = data(request(HttpMethod.GET, aStats + "/filters", admin, null));
        var workload = dataItems(request(HttpMethod.GET, aStats + "/doctor-workload", admin, null));
        assertEquals(1, workload.size());
        var doctorGroup = workload.getFirst();
        assertEquals(aSummary.get("patients"), doctorGroup.get("patients"));
        assertEquals(aSummary.get("visits"), doctorGroup.get("visits"));
        assertEquals(
                aSummary,
                data(
                        request(
                                HttpMethod.GET,
                                aStats + "?doctorId=" + doctorGroup.get("doctorId"),
                                admin,
                                null)));
        var protocols = (List<?>) options.get("protocols");
        assertEquals(1, protocols.size());
        String protocol = ((Map<?, ?>) protocols.getFirst()).get("id").toString();
        var bProtocols =
                (List<?>)
                        data(request(HttpMethod.GET, bStats + "/filters", admin, null))
                                .get("protocols");
        String bProtocol = ((Map<?, ?>) bProtocols.getFirst()).get("id").toString();
        assertEquals(
                aSummary,
                data(request(HttpMethod.GET, aStats + "?protocolId=" + protocol, admin, null)));
        assertEquals(
                Map.of("patients", 0, "enrollments", 0, "visits", 0),
                data(request(HttpMethod.GET, aStats + "?protocolId=" + bProtocol, admin, null)));
        assertEquals(
                40001,
                code(request(HttpMethod.GET, aStats + "/drill?metric=UNKNOWN", admin, null)));

        String doctor = loginHospital2(tenant, "doctor.demo", DEMO_PASSWORD);
        assertEquals(40300, code(request(HttpMethod.GET, aStats, doctor, null)));
        String export = aStats + "/exports";
        // F5（ADR 0010）：「导出研究统计」是敏感权限——默认不在可分配范围、也没有授给任何角色，租户管理员直接
        // 导出得到 40300；须平台端按租户放开（原因必填，PLT-SCOPE-004）后才能授予角色。
        assertEquals(40300, code(post(Map.of("metric", "VISITS"), export, admin)));
        String scope = "/api/platform/tenants/" + flow.tenantId + "/scope";
        String platformToken = loginPlatform("platform.admin");
        List<Object> assignableBefore = new java.util.ArrayList<>();
        for (Object group :
                (List<?>)
                        data(request(HttpMethod.GET, scope, platformToken, null)).get("modules")) {
            for (Object item : (List<?>) ((Map<?, ?>) group).get("items")) {
                Map<?, ?> entry = (Map<?, ?>) item;
                if ("ASSIGNABLE".equals(entry.get("state"))) {
                    assignableBefore.add(entry.get("id"));
                }
                if (((Number) entry.get("id")).longValue() == 9622L) {
                    assertEquals("NOT_RELEASED", entry.get("state"), "导出研究统计默认不可分配");
                    assertEquals(true, entry.get("sensitive"), "导出研究统计登记为敏感权限");
                }
            }
        }
        flow.assignableBefore = assignableBefore;
        flow.scopeLogMaxId =
                platform.queryForObject(
                        "SELECT COALESCE(MAX(id),0) FROM plt_scope_log", Long.class);
        Map<String, Object> released =
                data(
                        request(
                                HttpMethod.PUT,
                                scope,
                                platformToken,
                                Map.of(
                                        "assignableMenuIds",
                                        java.util.stream.Stream.concat(
                                                        assignableBefore.stream(),
                                                        java.util.stream.Stream.of(9622L))
                                                .toList(),
                                        "sensitiveReasons",
                                        Map.of("9622", "研究统计导出核对（示例）"),
                                        "reason",
                                        "放开研究统计导出（示例）")));
        assertEquals(
                List.of(9622L),
                ((List<?>) released.get("addedMenuIds"))
                        .stream().map(n -> ((Number) n).longValue()).toList());
        flow.exportReleased = true;
        // 在可分配范围内授予角色（同迁移脚本对 9621 / 9623 的默认授权写法）；重新登录后会话才带上新的权限码
        root.update(
                "INSERT IGNORE INTO "
                        + prefix
                        + "sys_role_menu(role_id,menu_id)"
                        + " SELECT r.id,9622 FROM "
                        + prefix
                        + "sys_role r"
                        + " WHERE r.built_in=1 AND r.code='TENANT_ADMIN'");
        admin = loginHospital(tenant);
        assertEquals(40304, code(post(Map.of("metric", "VISITS"), export, admin)));
        String direct = submitResearchExport(export, admin, "VISITS", protocol, "GENERATING");
        var generated = waitForResearchExport(export + "/" + direct, admin);
        assertEquals(1, generated.get("rowCount"));
        assertEquals(
                40400, code(request(HttpMethod.GET, bStats + "/exports/" + direct, admin, null)));
        var directFile =
                researchExportRequest(
                        HttpMethod.GET,
                        export + "/" + direct + "/download",
                        admin,
                        null,
                        byte[].class);
        assertEquals(200, directFile.getStatusCode().value());
        String body =
                new String(
                        java.util.Objects.requireNonNull(directFile.getBody()),
                        java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(
                body.contains("表单版本")
                        && body.contains("字段值和单位")
                        && body.contains("f901")
                        && body.contains("旧版答案（示例）"));
        assertFalse(body.contains("本项目补录（示例）"));
        assertFalse(body.contains("研究患者（示例）"));
        assertFalse(body.contains("研究病案（示例）"));

        long role =
                root.queryForObject(
                        "SELECT id FROM " + prefix + "sys_role WHERE code='FOLLOWUP_DOCTOR'",
                        Long.class);
        root.update(
                "INSERT INTO " + prefix + "sys_role_menu(role_id,menu_id) VALUES(?,9621),(?,9622)",
                role,
                role);
        try {
            String member = loginHospital2(tenant, "doctor.demo", DEMO_PASSWORD);
            assertEquals(aSummary, data(request(HttpMethod.GET, aStats, member, null)));
            assertEquals(40400, code(request(HttpMethod.GET, bStats + "/filters", member, null)));
            String pending =
                    submitResearchExport(
                            export, member, "ENROLLMENTS", protocol, "PENDING_APPROVAL");
            String approvals = aStats + "/export-approvals";
            assertTrue(
                    pageHasId(
                            request(HttpMethod.GET, approvals, admin, null),
                            Long.parseLong(pending)));
            assertEquals(
                    40901,
                    code(
                            researchExportRequest(
                                            HttpMethod.GET,
                                            export + "/" + pending + "/download",
                                            member,
                                            null,
                                            Map.class)
                                    .getBody()));
            var approved = post(Map.of(), approvals + "/" + pending + "/approve", admin);
            assertEquals(0, code(approved));
            assertEquals("GENERATING", data(approved).get("status"));
            assertEquals(2, waitForResearchExport(export + "/" + pending, member).get("rowCount"));
            assertEquals(40400, code(request(HttpMethod.GET, export + "/" + pending, admin, null)));
            String removedBeforeGeneration =
                    submitResearchExport(export, member, "VISITS", protocol, "PENDING_APPROVAL");
            String wardCode = "RS13-" + aProject;
            root.update(
                    "INSERT INTO "
                            + prefix
                            + "ward(code,name,status) VALUES(?,'其他病区（示例）','ENABLED')",
                    wardCode);
            try {
                root.update(
                        "UPDATE "
                                + prefix
                                + "pt_patient SET ward_id=(SELECT id FROM "
                                + prefix
                                + "ward WHERE code=?) WHERE id=?",
                        wardCode,
                        patient);
                assertEquals(
                        Map.of("patients", 0, "enrollments", 0, "visits", 0),
                        data(request(HttpMethod.GET, aStats, member, null)));
                assertEquals(
                        0,
                        code(
                                post(
                                        Map.of(),
                                        approvals + "/" + removedBeforeGeneration + "/approve",
                                        admin)));
                assertResearchExportFailed(prefix, removedBeforeGeneration);
                assertEquals(
                        Map.of("protocols", List.of(), "wards", List.of(), "doctors", List.of()),
                        data(request(HttpMethod.GET, aStats + "/filters", member, null)));
                assertEquals(
                        40400, code(request(HttpMethod.GET, export + "/" + pending, member, null)));
                assertEquals(
                        40400,
                        code(
                                researchExportRequest(
                                                HttpMethod.GET,
                                                export + "/" + pending + "/download",
                                                member,
                                                null,
                                                Map.class)
                                        .getBody()));
            } finally {
                root.update("UPDATE " + prefix + "pt_patient SET ward_id=1 WHERE id=?", patient);
                root.update("DELETE FROM " + prefix + "ward WHERE code=?", wardCode);
            }
        } finally {
            root.update(
                    "DELETE FROM "
                            + prefix
                            + "sys_role_menu WHERE role_id=? AND menu_id IN (9621,9622)",
                    role);
        }

        long adminId =
                root.queryForObject(
                        "SELECT id FROM " + prefix + "sys_user WHERE username='nurse.demo'",
                        Long.class);
        String memberRole =
                root.queryForObject(
                        "SELECT member_role FROM "
                                + prefix
                                + "rs_project_member WHERE project_id=? AND user_id=?",
                        String.class,
                        aProject,
                        adminId);
        root.update(
                "DELETE FROM " + prefix + "rs_project_member WHERE project_id=? AND user_id=?",
                aProject,
                adminId);
        try {
            assertEquals(40400, code(request(HttpMethod.GET, aStats, admin, null)));
            assertEquals(
                    40400,
                    code(
                            researchExportRequest(
                                            HttpMethod.GET,
                                            export + "/" + direct + "/download",
                                            admin,
                                            null,
                                            Map.class)
                                    .getBody()));
            assertEquals(bSummary, data(request(HttpMethod.GET, bStats, admin, null)));
        } finally {
            root.update(
                    "INSERT INTO "
                            + prefix
                            + "rs_project_member(project_id,user_id,member_role) VALUES(?,?,?)",
                    aProject,
                    adminId,
                    memberRole);
        }
        return admin;
    }

    private String submitResearchExport(
            String path, String actor, String metric, String protocol, String status) {
        var response =
                researchExportRequest(
                                HttpMethod.POST,
                                path,
                                actor,
                                Map.of(
                                        "metric",
                                        metric,
                                        "protocolId",
                                        protocol,
                                        "reason",
                                        "研究核对（示例）"),
                                Map.class)
                        .getBody();
        assertEquals(0, code(response));
        assertEquals(status, data(response).get("status"));
        return data(response).get("id").toString();
    }

    private Map<String, Object> waitForResearchExport(String path, String actor) {
        for (int attempt = 0; attempt < 80; attempt++) {
            var response = request(HttpMethod.GET, path, actor, null);
            assertEquals(0, code(response));
            var job = data(response);
            if ("READY".equals(job.get("status"))) return job;
            assertEquals("GENERATING", job.get("status"), () -> "导出状态：" + job);
            try {
                Thread.sleep(100);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new AssertionError(ex);
            }
        }
        throw new AssertionError("等待研究导出超时");
    }

    private void assertResearchExportFailed(String prefix, String id) {
        for (int attempt = 0; attempt < 80; attempt++) {
            String state =
                    root.queryForObject(
                            "SELECT status FROM " + prefix + "job_export WHERE id=?",
                            String.class,
                            id);
            if ("FAILED".equals(state)) return;
            assertEquals("GENERATING", state);
            try {
                Thread.sleep(100);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new AssertionError(ex);
            }
        }
        throw new AssertionError("等待研究导出授权失败超时");
    }

    private <T> org.springframework.http.ResponseEntity<T> researchExportRequest(
            HttpMethod method,
            String path,
            String token,
            Map<String, Object> body,
            Class<T> responseType) {
        var challenge = post(Map.of("password", DEMO_PASSWORD), "/api/hospital/auth/reauth", token);
        assertEquals(0, code(challenge));
        var headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.set("X-Reauth-Token", data(challenge).get("reauthToken").toString());
        if (body != null) headers.setContentType(MediaType.APPLICATION_JSON);
        return rest.exchange(path, method, new HttpEntity<>(body, headers), responseType);
    }

    private void verifyResearchNotices(
            String a, String b, Object aTask, Object bTask, String prefix, String token) {
        long user =
                root.queryForObject(
                        "SELECT id FROM " + prefix + "sys_user WHERE username='nurse.demo'",
                        Long.class);
        long aProject = enrollmentProject(a, prefix);
        long bProject = enrollmentProject(b, prefix);
        String work = "/api/hospital/research/projects/";
        String tasks = "/api/hospital/research/tasks/";
        String inbox = "/api/hospital/notify/messages";
        String logs = "/api/hospital/notify/send-logs";
        var oldOwners =
                root.query(
                        "SELECT assignee_id FROM "
                                + prefix
                                + "fu_task WHERE id IN (?,?) ORDER BY id",
                        (rs, n) -> rs.getObject(1, Long.class),
                        aTask,
                        bTask);
        String firstId =
                Long.parseLong(aTask.toString()) < Long.parseLong(bTask.toString())
                        ? aTask.toString()
                        : bTask.toString();
        String secondId = firstId.equals(aTask.toString()) ? bTask.toString() : aTask.toString();
        root.update(
                "UPDATE " + prefix + "fu_task SET assignee_id=? WHERE id IN (?,?)",
                user,
                aTask,
                bTask);
        try {
            assertTrue(
                    workHasTask(
                            request(
                                    HttpMethod.GET,
                                    work + aProject + "/dashboard/tasks",
                                    token,
                                    null),
                            aTask));
            assertTrue(
                    workHasTask(
                            request(
                                    HttpMethod.GET,
                                    work + bProject + "/dashboard/tasks",
                                    token,
                                    null),
                            bTask));
            assertEquals(0, code(request(HttpMethod.GET, tasks + aTask, token, null)));
            assertEquals(0, code(request(HttpMethod.GET, tasks + bTask, token, null)));
            long openEvents =
                    root.queryForObject(
                            "SELECT COUNT(*) FROM "
                                    + prefix
                                    + "sys_outbox"
                                    + " WHERE event_type='ResearchTaskOpened' AND CAST(JSON_UNQUOTE(JSON_EXTRACT(payload,'$.taskId')) AS UNSIGNED) IN (?,?)",
                            Long.class,
                            aTask,
                            bTask);
            assertTrue(openEvents >= 2, "排期创建两条研究任务开启事件");
            var eventA = dispatchResearchNotice(prefix, aTask);
            var eventB = dispatchResearchNotice(prefix, bTask);
            long messageA = noticeId(prefix, eventA, user, "ntf_message");
            long messageB = noticeId(prefix, eventB, user, "ntf_message");
            long logA = noticeId(prefix, eventA, user, "ntf_send_log");
            long logB = noticeId(prefix, eventB, user, "ntf_send_log");
            // 后台的 outbox 调度每 5 秒给本人投递一批站内信（含本场景入组产生的研究任务开启通知）。
            // 先等它把待投递的处理完再取基线：否则窗口里新到一条，「撤权后总数变少」就不成立（CI 机器慢时遇到过）
            awaitOutboxDrained(prefix);
            Map<Long, Map<?, ?>> before = inboxAll(inbox, token);
            assertTrue(before.containsKey(messageA));
            assertTrue(before.containsKey(messageB));
            long beforeTotal = inboxTotal(inbox, token);
            Set<Long> aTasks =
                    new HashSet<>(
                            root.queryForList(
                                    "SELECT id FROM "
                                            + prefix
                                            + "fu_task WHERE research_project_id=?",
                                    Long.class,
                                    aProject));
            var beforeLogs =
                    post(Map.of("pageSize", 100, "recipientId", user), logs + "/search", token);
            assertTrue(pageHasId(beforeLogs, logA));
            long beforeUnread = unreadCount(inbox, token);
            String originalRole =
                    root.queryForObject(
                            "SELECT member_role FROM "
                                    + prefix
                                    + "rs_project_member WHERE project_id=? AND user_id=?",
                            String.class,
                            aProject,
                            user);
            root.update(
                    "DELETE FROM " + prefix + "rs_project_member WHERE project_id=? AND user_id=?",
                    aProject,
                    user);
            try {
                Map<Long, Map<?, ?>> after = inboxAll(inbox, token);
                assertFalse(after.containsKey(messageA));
                assertTrue(after.containsKey(messageB));
                for (Long id : before.keySet()) {
                    // 消失的只能是 A 项目任务的站内信：另一项目和普通随访的都还在
                    if (!after.containsKey(id)) {
                        assertTrue(
                                aboutProject(before.get(id), aTasks),
                                "撤掉 A 的成员后消失的站内信 " + id + " 应属于 A 项目");
                    }
                }
                assertTrue(inboxTotal(inbox, token) < beforeTotal, "撤权后 A 项目任务的站内信不计入分页总数");
                assertTrue(unreadCount(inbox, token) < beforeUnread, "撤权后 A 项目任务的未读站内信不计入未读数");
                assertEquals(40400, code(post(Map.of(), inbox + "/" + messageA + "/read", token)));
                assertEquals(40400, code(request(HttpMethod.GET, tasks + aTask, token, null)));
                assertEquals(
                        40400,
                        code(
                                request(
                                        HttpMethod.GET,
                                        work + aProject + "/dashboard/tasks",
                                        token,
                                        null)));
                assertTrue(
                        workHasTask(
                                request(
                                        HttpMethod.GET,
                                        work + bProject + "/dashboard/tasks",
                                        token,
                                        null),
                                bTask));
                var afterLogs =
                        post(Map.of("pageSize", 100, "recipientId", user), logs + "/search", token);
                assertFalse(pageHasId(afterLogs, logA));
                assertTrue(pageHasId(afterLogs, logB));
                assertEquals(40400, code(post(Map.of(), logs + "/" + logA + "/retry", token)));
                var removedEvent = dispatchResearchNotice(prefix, aTask);
                assertEquals(
                        0,
                        root.queryForObject(
                                "SELECT COUNT(*) FROM " + prefix + "ntf_message WHERE dedup_key=?",
                                Integer.class,
                                removedEvent + ":" + user + ":INBOX"));
            } finally {
                root.update(
                        "INSERT INTO "
                                + prefix
                                + "rs_project_member(project_id,user_id,member_role) VALUES(?,?,?)",
                        aProject,
                        user,
                        originalRole);
            }
        } finally {
            root.update(
                    "UPDATE " + prefix + "fu_task SET assignee_id=? WHERE id=?",
                    oldOwners.get(0),
                    firstId);
            root.update(
                    "UPDATE " + prefix + "fu_task SET assignee_id=? WHERE id=?",
                    oldOwners.get(1),
                    secondId);
        }
    }

    private boolean workHasTask(Map<String, Object> response, Object task) {
        return pageItems(response).stream()
                .map(row -> (Map<?, ?>) row)
                .anyMatch(row -> task.toString().equals(String.valueOf(row.get("taskId"))));
    }

    private long dispatchResearchNotice(String prefix, Object task) {
        var key = new org.springframework.jdbc.support.GeneratedKeyHolder();
        String payload = "{\"taskId\":" + task + "}";
        root.update(
                c -> {
                    var insert =
                            c.prepareStatement(
                                    "INSERT INTO "
                                            + prefix
                                            + "sys_outbox(event_type,payload,status) VALUES(?,?,'DISPATCHED')",
                                    java.sql.Statement.RETURN_GENERATED_KEYS);
                    insert.setString(1, "ResearchTaskOpened");
                    insert.setString(2, payload);
                    return insert;
                },
                key);
        long id = java.util.Objects.requireNonNull(key.getKey()).longValue();
        String tenant = prefix.substring(2, prefix.length() - 1);
        com.crdp.framework.tenant.TenantContext.callAsTenant(
                tenant.equals("demoa") ? TENANT_A : TENANT_B,
                tenant,
                () -> {
                    var event =
                            new com.crdp.framework.outbox.OutboxEvent(
                                    id, "ResearchTaskOpened", payload, java.time.Instant.now());
                    notifyEvents.onEvent(event);
                    notifyEvents.onEvent(event);
                    return null;
                });
        return id;
    }

    private long noticeId(String prefix, long event, long recipient, String table) {
        return root.queryForObject(
                "SELECT id FROM " + prefix + table + " WHERE dedup_key=?",
                Long.class,
                event + ":" + recipient + ":INBOX");
    }

    /** 本人收件箱的全部站内信（id → 行），按页取完。收件箱按 id 倒序，逐页取不会错位；按键去重，中途新到的不影响。 */
    private Map<Long, Map<?, ?>> inboxAll(String inbox, String token) {
        Map<Long, Map<?, ?>> all = new LinkedHashMap<>();
        for (int pageNo = 1; ; pageNo++) {
            List<?> items =
                    pageItems(
                            request(
                                    HttpMethod.GET,
                                    inbox + "?pageSize=100&pageNo=" + pageNo,
                                    token,
                                    null));
            for (Object row : items) {
                Map<?, ?> item = (Map<?, ?>) row;
                all.put(Long.parseLong(String.valueOf(item.get("id"))), item);
            }
            if (items.size() < 100) {
                return all;
            }
        }
    }

    private long inboxTotal(String inbox, String token) {
        return ((Number)
                        data(request(HttpMethod.GET, inbox + "?pageSize=1", token, null))
                                .get("total"))
                .longValue();
    }

    /** 等后台的 outbox 调度把本租户待投递的事件处理完（调度每 5 秒一轮）。最多等 20 秒；超时不在这里报错，由后面的断言说话。 */
    private void awaitOutboxDrained(String prefix) {
        long deadline = System.nanoTime() + java.time.Duration.ofSeconds(20).toNanos();
        while (System.nanoTime() < deadline) {
            Integer pending =
                    root.queryForObject(
                            "SELECT COUNT(*) FROM "
                                    + prefix
                                    + "sys_outbox WHERE status = 'PENDING'",
                            Integer.class);
            if (pending != null && pending == 0) {
                return;
            }
            try {
                Thread.sleep(300);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private long unreadCount(String inbox, String token) {
        return ((Number)
                        data(request(HttpMethod.GET, inbox + "/unread-count", token, null))
                                .get("unread"))
                .longValue();
    }

    /** 站内信是否指向给定项目的任务（研究任务落点 {type: RESEARCH_TASK, id: 任务 id}）。 */
    private static boolean aboutProject(Map<?, ?> message, Set<Long> tasks) {
        if (!(message.get("target") instanceof Map<?, ?> target)) {
            return false;
        }
        return "RESEARCH_TASK".equals(String.valueOf(target.get("type")))
                && tasks.contains(Long.parseLong(String.valueOf(target.get("id"))));
    }

    private boolean pageHasId(Map<String, Object> page, long id) {
        return pageItems(page).stream()
                .map(row -> (Map<?, ?>) row)
                .anyMatch(row -> Long.toString(id).equals(String.valueOf(row.get("id"))));
    }

    private void verifyResearchContacts(String a, String b, Object task, String token) {
        String aPath = a + "/contacts";
        String bPath = b + "/contacts";
        var command =
                Map.of("method", "PHONE", "result", "REACHED", "taskId", task, "note", "已联系（示例）");
        assertEquals(40400, code(post(command, bPath, token)));
        assertEquals(
                40001, code(post(Map.of("method", "UNKNOWN", "result", "REACHED"), aPath, token)));
        var created = post(command, aPath, token);
        assertEquals(0, code(created));
        String contact = "/" + data(created).get("id");
        var edit = new java.util.LinkedHashMap<String, Object>(command);
        edit.put("baseVersion", 0);
        assertEquals(40400, code(request(HttpMethod.PUT, bPath + contact, token, edit)));
        assertEquals(1, data(request(HttpMethod.PUT, aPath + contact, token, edit)).get("version"));
        assertEquals(40900, code(request(HttpMethod.PUT, aPath + contact, token, edit)));
        assertEquals(1, pageItems(request(HttpMethod.GET, aPath, token, null)).size());
        assertEquals(0, pageItems(request(HttpMethod.GET, bPath, token, null)).size());
        assertEquals(
                0,
                code(request(HttpMethod.DELETE, aPath + contact + "?baseVersion=1", token, null)));
        assertEquals(0, pageItems(request(HttpMethod.GET, aPath, token, null)).size());
    }

    private void verifyResearchImports(
            String a,
            String b,
            String node,
            String day,
            String prefix,
            long patient,
            String token) {
        long aProject = enrollmentProject(a, prefix);
        long bProject = enrollmentProject(b, prefix);
        String aPath = "/api/hospital/research/projects/" + aProject + "/imports";
        String bPath = "/api/hospital/research/projects/" + bProject + "/imports";
        String aEnrollment = a.substring(a.lastIndexOf('/') + 1);
        String bEnrollment = b.substring(b.lastIndexOf('/') + 1);
        String template =
                "/template?patientId=" + patient + "&nodeId=" + node + "&visitDate=" + day;
        String ownTemplate = aPath + template + "&enrollmentId=" + aEnrollment;
        assertEquals(
                40400,
                code(
                        request(
                                HttpMethod.GET,
                                aPath + template + "&enrollmentId=" + bEnrollment,
                                token,
                                null)));
        var headers = new HttpHeaders();
        headers.setBearerAuth(token);
        var response =
                rest.exchange(ownTemplate, HttpMethod.GET, new HttpEntity<>(headers), byte[].class);
        assertEquals(200, response.getStatusCode().value());
        byte[] templateFile = java.util.Objects.requireNonNull(response.getBody());
        try (var workbook =
                new com.crdp.framework.excel.StreamingXlsxGateway()
                        .open(new java.io.ByteArrayInputStream(templateFile))) {
            assertEquals(
                    List.of("patientId", "enrollmentId", "nodeId", "visitDate", "f901"),
                    workbook.sheet(workbook.sheetNames().getFirst()).header());
        } catch (java.io.IOException ex) {
            throw new AssertionError(ex);
        }
        // RS-16a：科研导入与 wide_import 解绑——普通历史导入的开关关闭时，模板照常可下载，整个导入场景照常通过
        int wideImportBefore =
                root.queryForObject(
                        "SELECT enabled FROM "
                                + prefix
                                + "cfg_feature WHERE feature_code='wide_import'",
                        Integer.class);
        root.update(
                "UPDATE " + prefix + "cfg_feature SET enabled=0 WHERE feature_code='wide_import'");
        try {
            assertEquals(
                    200,
                    rest.exchange(
                                    ownTemplate,
                                    HttpMethod.GET,
                                    new HttpEntity<>(headers),
                                    byte[].class)
                            .getStatusCode()
                            .value());
            verifyResearchImportJobs(
                    a, b, token, aPath, bPath, aEnrollment, bEnrollment, node, day, patient);
        } finally {
            root.update(
                    "UPDATE "
                            + prefix
                            + "cfg_feature SET enabled=? WHERE feature_code='wide_import'",
                    wideImportBefore);
        }
    }

    /** 场景 10 的主体（调用方已把普通导入开关 wide_import 置为关闭，验证科研导入不依赖它）。 */
    private void verifyResearchImportJobs(
            String a,
            String b,
            String token,
            String aPath,
            String bPath,
            String aEnrollment,
            String bEnrollment,
            String node,
            String day,
            long patient) {
        int aOriginal = pageItems(request(HttpMethod.GET, a + "/records", token, null)).size();
        int bOriginal = pageItems(request(HttpMethod.GET, b + "/records", token, null)).size();
        var invalid = uploadResearchXlsx(aPath, token, patient, bEnrollment, node, day, "f902");
        assertEquals(0, code(invalid));
        assertEquals("INVALID", data(invalid).get("status"));
        assertEquals(
                List.of(Map.of("rowNo", 2, "code", "TARGET_UNAVAILABLE")),
                data(invalid).get("issues"));
        String aJob = aPath + "/" + data(invalid).get("id");
        var invalidVersion = Map.of("baseVersion", data(invalid).get("version"));
        assertEquals(
                40400,
                code(request(HttpMethod.GET, bPath + "/" + data(invalid).get("id"), token, null)));
        assertEquals(40901, code(post(invalidVersion, aJob + "/confirm", token)));
        var badField =
                uploadResearchXlsx(
                        aJob + "/retry?baseVersion=" + data(invalid).get("version"),
                        token,
                        patient,
                        aEnrollment,
                        node,
                        day,
                        "f902");
        assertEquals(
                List.of(Map.of("rowNo", 2, "code", "FIELD_NOT_IN_TEMPLATE")),
                data(badField).get("issues"));
        var aReady =
                uploadResearchXlsx(
                        aJob + "/retry?baseVersion=" + data(badField).get("version"),
                        token,
                        patient,
                        aEnrollment,
                        node,
                        day,
                        "f901");
        var bReady = uploadResearchXlsx(bPath, token, patient, bEnrollment, node, day, "f902");
        assertEquals("READY", data(aReady).get("status"));
        assertEquals("READY", data(bReady).get("status"));
        var aVersion = Map.of("baseVersion", data(aReady).get("version"));
        var committed = post(aVersion, aJob + "/confirm", token);
        assertEquals(0, code(committed));
        assertEquals("COMMITTED", data(committed).get("status"));
        assertEquals(data(committed), data(post(aVersion, aJob + "/confirm", token)));
        String bJob = bPath + "/" + data(bReady).get("id");
        var bCommitted =
                post(Map.of("baseVersion", data(bReady).get("version")), bJob + "/confirm", token);
        assertEquals("COMMITTED", data(bCommitted).get("status"));
        // RS-16：作业列表只列本项目、本人创建的作业
        String aJobId = String.valueOf(data(committed).get("id"));
        assertTrue(
                pageItems(request(HttpMethod.GET, aPath, token, null)).stream()
                        .map(row -> String.valueOf(((Map<?, ?>) row).get("id")))
                        .anyMatch(aJobId::equals),
                "A 项目的作业列表应包含本次作业");
        assertTrue(
                pageItems(request(HttpMethod.GET, bPath, token, null)).stream()
                        .map(row -> String.valueOf(((Map<?, ?>) row).get("id")))
                        .noneMatch(aJobId::equals),
                "B 项目的作业列表不含 A 项目的作业");
        assertEquals(
                aOriginal + 1,
                pageItems(request(HttpMethod.GET, a + "/records", token, null)).size());
        assertEquals(
                bOriginal + 1,
                pageItems(request(HttpMethod.GET, b + "/records", token, null)).size());
        assertEquals(
                "ROLLED_BACK",
                data(post(
                                Map.of("baseVersion", data(committed).get("version")),
                                aJob + "/rollback",
                                token))
                        .get("status"));
        assertEquals(
                aOriginal, pageItems(request(HttpMethod.GET, a + "/records", token, null)).size());
        assertEquals(
                bOriginal + 1,
                pageItems(request(HttpMethod.GET, b + "/records", token, null)).size());
        String bRecord =
                firstPageItem(request(HttpMethod.GET, b + "/records", token, null))
                        .get("id")
                        .toString();
        assertEquals(
                Map.of("f902", "导入内容（示例）"),
                data(request(HttpMethod.GET, b + "/records/" + bRecord, token, null)).get("data"));
        uploadResearchPng(b + "/records/" + bRecord + "/files", token);
        assertEquals(
                40901,
                code(
                        post(
                                Map.of("baseVersion", data(bCommitted).get("version")),
                                bJob + "/rollback",
                                token)));
        assertEquals(
                bOriginal + 1,
                pageItems(request(HttpMethod.GET, b + "/records", token, null)).size());
    }

    private List<?> pageItems(Map<String, Object> response) {
        assertEquals(0, code(response));
        return (List<?>) data(response).get("items");
    }

    private long enrollmentProject(String path, String prefix) {
        return root.queryForObject(
                "SELECT project_id FROM " + prefix + "rs_enrollment WHERE id=?",
                Long.class,
                Long.parseLong(path.substring(path.lastIndexOf('/') + 1)));
    }

    private Map<String, Object> uploadResearchXlsx(
            String path,
            String bearer,
            long patient,
            String enrollment,
            String node,
            String day,
            String field) {
        byte[] body =
                com.crdp.framework.excel.SimpleXlsx.write(
                        List.of("patientId", "enrollmentId", "nodeId", "visitDate", field),
                        List.of(
                                List.of(
                                        String.valueOf(patient),
                                        enrollment,
                                        node,
                                        day,
                                        "导入内容（示例）")));
        var parts = new org.springframework.util.LinkedMultiValueMap<String, Object>();
        parts.add(
                "file",
                new org.springframework.core.io.ByteArrayResource(body) {
                    @Override
                    public String getFilename() {
                        return "研究随访（示例）.xlsx";
                    }
                });
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        headers.setBearerAuth(bearer);
        return rest.postForEntity(path, new HttpEntity<>(parts, headers), Map.class).getBody();
    }

    private void verifyResearchComparison(
            String first, String next, String formCode, String prefix, String token) {
        root.update(
                "INSERT INTO "
                        + prefix
                        + "fu_compare_rule"
                        + "(form_code,rule_code,name,category_key,target_field,rule_type,params,message) "
                        + "VALUES(?,'rs_it_previous','前次值（示例）','fu','f902','NEW_EVENT',JSON_OBJECT(),'新事件（示例）')",
                formCode);
        try {
            assertEquals(
                    null,
                    data(request(HttpMethod.GET, first + "/comparison", token, null))
                            .get("previous"));
            var comparison = data(request(HttpMethod.GET, next + "/comparison", token, null));
            assertEquals(1, ((List<?>) comparison.get("rules")).size());
            assertEquals(
                    Map.of("f902", "本项目补录（示例）"),
                    ((Map<?, ?>) comparison.get("previous")).get("values"));
        } finally {
            root.update(
                    "DELETE FROM "
                            + prefix
                            + "fu_compare_rule WHERE form_code=? AND rule_code='rs_it_previous'",
                    formCode);
        }
    }

    private void verifyResearchReports(
            String a,
            String b,
            String bearer,
            String prefix,
            long patient,
            String day,
            String form) {
        String enrollmentA = a.split("/")[7];
        String recordA = a.substring(a.lastIndexOf('/') + 1);
        String recordB = b.substring(b.lastIndexOf('/') + 1);
        String mappingCode = "RS10-" + java.util.UUID.randomUUID();
        String name =
                root.queryForObject(
                        "SELECT MIN(id) FROM "
                                + prefix
                                + "rpt_name WHERE type_code='ECG' AND status='ENABLED'",
                        String.class);
        root.update(
                "INSERT INTO "
                        + prefix
                        + "rpt_mapping(code,name,type_code,target_type,target_form_code,extra_writes) VALUES(?,'研究映射（示例）','ECG','FOLLOWUP_RECORD',?,JSON_ARRAY(JSON_OBJECT('fieldKey','f902','value','报告写入（示例）')))",
                mappingCode,
                form);
        String mappingId =
                root.queryForObject(
                        "SELECT id FROM " + prefix + "rpt_mapping WHERE code=?",
                        String.class,
                        mappingCode);
        String tenant = prefix.substring(2, prefix.length() - 1);
        long tenantId = tenant.equals("demoa") ? TENANT_A : TENANT_B;
        long downloadMenu =
                platform.queryForObject(
                        "SELECT id FROM plt_menu WHERE perm_code='followup:scan:download'",
                        Long.class);
        long adminRole =
                root.queryForObject(
                        "SELECT id FROM " + prefix + "sys_role WHERE code='TENANT_ADMIN'",
                        Long.class);
        var existingScope =
                platform.queryForList(
                        "SELECT assignable FROM plt_tenant_scope WHERE tenant_id=? AND menu_id=?",
                        Integer.class,
                        tenantId,
                        downloadMenu);
        int roleInserted =
                root.update(
                        "INSERT IGNORE INTO "
                                + prefix
                                + "sys_role_menu(role_id,menu_id) VALUES(?,?)",
                        adminRole,
                        downloadMenu);
        platform.update(
                "INSERT INTO plt_tenant_scope(tenant_id,menu_id,assignable,reason) VALUES(?,?,1,'研究附件测试（示例）') ON DUPLICATE KEY UPDATE assignable=1",
                tenantId,
                downloadMenu);
        bearer = loginHospital(tenant);
        try {
            Map<String, Object> report =
                    Map.of("typeCode", "ECG", "nameId", name, "reportDate", day);
            String file = uploadResearchPng(a + "/files", bearer);
            Map<String, Object> archive = new java.util.HashMap<>(report);
            archive.put("fileIds", List.of(file));
            assertEquals(40400, code(post(archive, b + "/reports", bearer)));
            var archived = post(archive, a + "/reports", bearer);
            assertEquals(0, code(archived));
            assertEquals(
                    1, data(request(HttpMethod.GET, a + "/reports", bearer, null)).get("total"));
            assertEquals(
                    0, data(request(HttpMethod.GET, b + "/reports", bearer, null)).get("total"));
            assertEquals(
                    0,
                    root.queryForObject(
                            "SELECT COUNT(*) FROM "
                                    + prefix
                                    + "rpt_legacy_report WHERE patient_id=?",
                            Integer.class,
                            patient));
            String reportA = data(archived).get("id").toString();
            assertEquals(
                    40400,
                    code(
                            request(
                                    HttpMethod.GET,
                                    b + "/reports/" + reportA + "/mapping/preview",
                                    bearer,
                                    null)));

            var issued = post(Map.of(), b + "/upload-tokens", bearer);
            assertEquals(0, code(issued));
            String qr = data(issued).get("token").toString();
            String phone = "/api/h5/upload/" + qr;
            var info = request(HttpMethod.GET, phone, null, null);
            assertEquals(0, code(info));
            assertEquals(true, data(info).get("fixedLocation"));
            assertEquals(1, ((List<?>) data(info).get("locationOptions")).size());
            uploadResearchPng(phone + "/files", null);
            Map<String, Object> mobileRequest = new java.util.HashMap<>(report);
            mobileRequest.put(
                    "locations",
                    List.of(Map.of("linkType", "followup_record", "linkRecordId", recordA)));
            assertEquals(40400, code(post(mobileRequest, phone + "/submit", null)));
            mobileRequest.put(
                    "locations",
                    List.of(
                            Map.of(
                                    "linkType",
                                    "followup_record",
                                    "linkRecordId",
                                    recordB,
                                    "anchorTemplateVersion",
                                    2)));
            var mobileReport = post(mobileRequest, phone + "/submit", null);
            assertEquals(0, code(mobileReport));
            assertEquals(40101, code(post(mobileRequest, phone + "/submit", null)));
            assertEquals(
                    "SUBMITTED",
                    data(request(
                                    HttpMethod.GET,
                                    "/api/hospital/research/upload-tokens/" + qr,
                                    bearer,
                                    null))
                            .get("status"));

            String map = b + "/reports/" + data(mobileReport).get("id") + "/mapping";
            var preview = request(HttpMethod.GET, map + "/preview", bearer, null);
            assertEquals(0, code(preview));
            assertEquals(1, ((List<?>) data(preview).get("mappings")).size());
            Map<String, Object> command =
                    new java.util.HashMap<>(
                            Map.of(
                                    "mappingId",
                                    mappingId,
                                    "linkRecordId",
                                    recordA,
                                    "targetVersion",
                                    0,
                                    "fieldKeys",
                                    List.of("f902")));
            assertEquals(40400, code(post(command, map + "/confirm", bearer)));
            command.put("linkRecordId", recordB);
            assertEquals(0, code(post(command, map + "/confirm", bearer)));
            assertEquals(
                    Map.of("f902", "报告写入（示例）"),
                    data(request(HttpMethod.GET, b, bearer, null)).get("data"));

            var previewGrant =
                    request(
                            HttpMethod.GET,
                            "/api/hospital/files/" + file + "/preview-url",
                            bearer,
                            null);
            assertEquals(0, code(previewGrant));
            assertEquals("png", data(previewGrant).get("format"));
            String previewUrl = data(previewGrant).get("url").toString();
            var download = post(Map.of(), "/api/hospital/files/" + file + "/download-url", bearer);
            assertEquals(0, code(download));
            assertEquals(true, data(download).get("sessionRequired"));
            String downloadUrl = data(download).get("url").toString();
            HttpHeaders headers = new HttpHeaders();
            headers.setBearerAuth(bearer);
            assertEquals(
                    200,
                    rest.exchange(
                                    URI.create(downloadUrl),
                                    HttpMethod.GET,
                                    new HttpEntity<>(headers),
                                    byte[].class)
                            .getStatusCode()
                            .value());
            var pending = post(Map.of(), a + "/upload-tokens", bearer);
            assertEquals(0, code(pending));
            String pendingPhone = "/api/h5/upload/" + data(pending).get("token");
            long project =
                    root.queryForObject(
                            "SELECT project_id FROM " + prefix + "rs_enrollment WHERE id=?",
                            Long.class,
                            enrollmentA);
            long nurse =
                    root.queryForObject(
                            "SELECT id FROM " + prefix + "sys_user WHERE username='nurse.demo'",
                            Long.class);
            root.update(
                    "DELETE FROM "
                            + prefix
                            + "rs_project_member WHERE project_id=? AND user_id=? AND member_role='MEMBER'",
                    project,
                    nurse);
            try {
                assertEquals(40400, code(request(HttpMethod.GET, a + "/reports", bearer, null)));
                assertEquals(40400, code(request(HttpMethod.GET, previewUrl, bearer, null)));
                assertEquals(40400, code(request(HttpMethod.GET, downloadUrl, bearer, null)));
                assertEquals(40101, code(request(HttpMethod.GET, pendingPhone, null, null)));
                assertEquals(40101, code(post(report, pendingPhone + "/submit", null)));
            } finally {
                root.update(
                        "INSERT INTO "
                                + prefix
                                + "rs_project_member(project_id,user_id,member_role) VALUES(?,?,'MEMBER')",
                        project,
                        nurse);
            }
        } finally {
            root.update("DELETE FROM " + prefix + "rpt_mapping WHERE code=?", mappingCode);
            if (roleInserted == 1)
                root.update(
                        "DELETE FROM " + prefix + "sys_role_menu WHERE role_id=? AND menu_id=?",
                        adminRole,
                        downloadMenu);
            if (existingScope.isEmpty())
                platform.update(
                        "DELETE FROM plt_tenant_scope WHERE tenant_id=? AND menu_id=?",
                        tenantId,
                        downloadMenu);
            else
                platform.update(
                        "UPDATE plt_tenant_scope SET assignable=? WHERE tenant_id=? AND menu_id=?",
                        existingScope.getFirst(),
                        tenantId,
                        downloadMenu);
        }
    }

    private String uploadResearchPng(String path, String bearer) {
        byte[] body;
        try (var bytes = new java.io.ByteArrayOutputStream()) {
            javax.imageio.ImageIO.write(
                    new java.awt.image.BufferedImage(
                            16, 16, java.awt.image.BufferedImage.TYPE_INT_RGB),
                    "png",
                    bytes);
            body = bytes.toByteArray();
        } catch (java.io.IOException ex) {
            throw new AssertionError(ex);
        }
        var parts = new org.springframework.util.LinkedMultiValueMap<String, Object>();
        parts.add(
                "file",
                new org.springframework.core.io.ByteArrayResource(body) {
                    @Override
                    public String getFilename() {
                        return "研究报告（示例）.png";
                    }
                });
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        if (bearer != null) headers.setBearerAuth(bearer);
        var response =
                rest.postForEntity(path, new HttpEntity<>(parts, headers), Map.class).getBody();
        assertEquals(0, code(response));
        return data(response).get("fileId").toString();
    }

    private void verifyResearchBaseline(String a, String b, String member, String noPermission) {
        String section = "/sections/case";
        assertEquals(40300, code(request(HttpMethod.GET, a, noPermission, null)));
        assertEquals(0, code(request(HttpMethod.GET, a, member, null)));
        assertEquals(
                40001,
                code(
                        request(
                                HttpMethod.PUT,
                                a + section + "/draft",
                                member,
                                Map.of("baseVersion", 0, "changes", Map.of("f006", "其他分类（示例）")))));
        Map<String, Object> first = Map.of("baseVersion", 0, "changes", Map.of("f034", "甲项目（示例）"));
        Map<String, Object> second = Map.of("baseVersion", 0, "changes", Map.of("f034", "乙项目（示例）"));
        assertEquals(
                1,
                data(request(HttpMethod.PUT, a + section + "/draft", member, first))
                        .get("version"));
        assertEquals(
                1,
                data(request(HttpMethod.PUT, b + section + "/draft", member, second))
                        .get("version"));
        var conflict = request(HttpMethod.PUT, a + section + "/draft", member, second);
        assertEquals(40900, code(conflict));
        assertEquals(1, data(conflict).get("currentVersion"));
        assertEquals("甲项目（示例）", baselineValue(request(HttpMethod.GET, a, member, null)));
        assertEquals("乙项目（示例）", baselineValue(request(HttpMethod.GET, b, member, null)));
        var saved =
                request(
                        HttpMethod.PUT,
                        a + section,
                        member,
                        Map.of("baseVersion", 1, "data", Map.of("f034", "甲正式保存（示例）")));
        assertEquals(0, code(saved));
        assertEquals(false, ((Map<?, ?>) data(saved).get("section")).get("hasDraft"));
        assertEquals("甲正式保存（示例）", baselineValue(request(HttpMethod.GET, a, member, null)));

        assertEquals(0, code(request(HttpMethod.PUT, a + "/lock", member, Map.of("locked", true))));
        assertEquals(
                40901,
                code(
                        request(
                                HttpMethod.PUT,
                                a + section + "/draft",
                                member,
                                Map.of("baseVersion", 1, "changes", Map.of("f034", "锁定后（示例）")))));
        assertEquals(
                2,
                data(request(
                                HttpMethod.PUT,
                                b + section + "/draft",
                                member,
                                Map.of("baseVersion", 1, "changes", Map.of("f034", "继续编辑（示例）"))))
                        .get("version"));
        assertEquals(
                40001, code(request(HttpMethod.PUT, a + "/lock", member, Map.of("locked", false))));
        assertEquals(
                0,
                code(
                        request(
                                HttpMethod.PUT,
                                a + "/lock",
                                member,
                                Map.of("locked", false, "reason", "继续补录（示例）"))));
    }

    private static Object baselineValue(Map<?, ?> response) {
        Map<?, ?> baseline = (Map<?, ?>) data(response).get("baseline");
        List<?> sections = (List<?>) baseline.get("sections");
        var section =
                sections.stream()
                        .map(item -> (Map<?, ?>) item)
                        .filter(item -> "case".equals(item.get("code")))
                        .findFirst()
                        .orElseThrow();
        return ((Map<?, ?>) section.get("data")).get("f034");
    }

    private Map<String, Object> getModules(String token, long tenantId) {
        return data(
                request(
                        HttpMethod.GET,
                        "/api/platform/tenants/" + tenantId + "/modules",
                        token,
                        null));
    }

    private String loginHospital2(String tenantCode, String username, String password) {
        Map<?, ?> response =
                post(
                        Map.of(
                                "tenantCode",
                                tenantCode,
                                "username",
                                username,
                                "password",
                                password),
                        "/api/hospital/auth/login",
                        null);
        return response.get("data") == null ? null : token(response);
    }

    private void createViewer() {
        if (viewerCreated) {
            return;
        }
        String passwordHash =
                new org.springframework.security.crypto.argon2.Argon2PasswordEncoder(
                                16, 32, 1, 65536, 3)
                        .encode(DEMO_PASSWORD);
        platform.update(
                "INSERT INTO plt_role (code, name, built_in, status)"
                        + " VALUES ('PLATFORM_TENANT_MODULE_VIEWER_IT', '租户模块只读（IT）', 0, 'ENABLED')");
        platform.update(
                "INSERT INTO plt_role_menu (role_id, menu_id)"
                        + " SELECT r.id, 111 FROM plt_role r WHERE r.code = 'PLATFORM_TENANT_MODULE_VIEWER_IT'");
        platform.update(
                "INSERT INTO plt_account (username, display_name, password_hash, status)"
                        + " VALUES ('platform.module.viewer2.it', '模块只读（IT 示例）', ?, 'ENABLED')",
                passwordHash);
        platform.update(
                "INSERT INTO plt_account_role (account_id, role_id)"
                        + " SELECT a.id, r.id FROM plt_account a, plt_role r"
                        + " WHERE a.username = 'platform.module.viewer2.it'"
                        + " AND r.code = 'PLATFORM_TENANT_MODULE_VIEWER_IT'");
        viewerCreated = true;
    }
}
