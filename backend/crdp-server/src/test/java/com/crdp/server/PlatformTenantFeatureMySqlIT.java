package com.crdp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.crdp.framework.security.PermissionVersionStore;
import com.crdp.framework.tenant.TenantContext;
import com.crdp.platform.feature.FeatureCatalog;
import com.crdp.system.infra.mapper.ConfigMapper;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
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
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;

/**
 * RS-27 端到端（验收原文：平台管理员能在界面上为某租户开通一个功能，并写审计）。场景按序：
 *
 * <ol>
 *   <li>列表 = 平台登记的全部开关 + 该租户的取值与依赖关系；
 *   <li>开通 / 关闭写入租户库、医院端开关数据源立即反映、递增该院全部用户的权限版本（另一租户不变）、写 FEATURE_SWITCH 审计；取值不变不写审计；
 *   <li>依赖校验：依赖的开关未开启时开通 40901，被依赖方开启时关闭 40901；
 *   <li>租户库里没有行的开关开通时插入；
 *   <li>租户或开关不存在 40400、enabled 缺失或原因超长 40001；
 *   <li>只有 platform:tenant:view 的账号 40300；所属模块未开通 40901。
 * </ol>
 *
 * <p>门控 CRDP_IT_MYSQL_PORT。只用应用内的路由 JdbcTemplate（不另连库）；平台账号由本 IT 自建（随机口令，只在内存里），结束后删除
 * 并恢复两个演示租户的开关值、模块状态与审计。
 */
@ActiveProfiles("local")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "server.port=0")
@EnabledIfEnvironmentVariable(named = "CRDP_IT_MYSQL_PORT", matches = "\\d+")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PlatformTenantFeatureMySqlIT {

    private static final long TENANT_A = 1L;
    private static final String TENANT_A_CODE = "demoa";
    private static final long TENANT_B = 2L;
    private static final String TENANT_B_CODE = "demob";

    private static final String EDITOR = "platform.feature.editor.it";
    private static final String VIEWER = "platform.feature.viewer.it";
    private static final String EDITOR_ROLE = "PLATFORM_FEATURE_EDITOR_IT";
    private static final String VIEWER_ROLE = "PLATFORM_FEATURE_VIEWER_IT";

    /** plt_menu 111 = 租户管理（platform:tenant:view），117 = 编辑租户信息按钮（platform:tenant:edit）。 */
    private static final long MENU_TENANT_VIEW = 111L;

    private static final long MENU_TENANT_EDIT = 117L;

    /** 两个演示租户开关的初始值（有行与否、取值），结束后恢复。 */
    private static final Map<Long, Map<String, Boolean>> INITIAL = new HashMap<>();

    private static String editorPassword;
    private static String viewerPassword;
    private static String editorToken;
    private static String viewerToken;
    private static boolean moduleTouched;

    /** 应用内的路由 JdbcTemplate（TenantContext 决定库）。 */
    @Autowired private JdbcTemplate jdbc;

    @Autowired private TestRestTemplate rest;

    @Autowired private PasswordEncoder passwordEncoder;

    @Autowired private PermissionVersionStore permissionVersions;

    @Autowired private FeatureCatalog catalog;

    /** 医院端 GET /api/hospital/auth/features 的数据源。 */
    @Autowired private ConfigMapper configMapper;

    @BeforeAll
    void setUp() {
        INITIAL.put(TENANT_A, tenantSwitches(TENANT_A, TENANT_A_CODE));
        INITIAL.put(TENANT_B, switchesB());
        editorPassword = UUID.randomUUID().toString();
        viewerPassword = UUID.randomUUID().toString();
        TenantContext.runAsPlatform(
                () -> {
                    // 上一次运行被中断时可能留下账号与角色
                    deleteAccountsAndRoles();
                    insertRole(EDITOR_ROLE, "租户功能开关维护（IT 示例）");
                    insertRole(VIEWER_ROLE, "租户功能开关只读（IT 示例）");
                    insertAccount(EDITOR, "功能开关维护（IT 示例）", editorPassword, EDITOR_ROLE);
                    insertAccount(VIEWER, "功能开关只读（IT 示例）", viewerPassword, VIEWER_ROLE);
                    grantMenu(EDITOR_ROLE, MENU_TENANT_VIEW);
                    grantMenu(EDITOR_ROLE, MENU_TENANT_EDIT);
                    grantMenu(VIEWER_ROLE, MENU_TENANT_VIEW);
                });
    }

    @AfterAll
    void cleanUp() {
        if (INITIAL.isEmpty()) {
            return;
        }
        try {
            for (Map.Entry<Long, Map<String, Boolean>> entry : INITIAL.entrySet()) {
                String code = entry.getKey() == TENANT_A ? TENANT_A_CODE : TENANT_B_CODE;
                Map<String, Boolean> initial = entry.getValue();
                TenantContext.runAsTenant(
                        entry.getKey(),
                        code,
                        () -> {
                            for (String feature : new ArrayList<>(tenantSwitches().keySet())) {
                                if (!initial.containsKey(feature)) {
                                    deleteRow(feature);
                                }
                            }
                            Map<String, Boolean> current = tenantSwitches();
                            initial.forEach(
                                    (feature, enabled) -> {
                                        if (!enabled.equals(current.get(feature))) {
                                            writeSwitch(feature, enabled);
                                        }
                                    });
                        });
            }
            if (moduleTouched) {
                setFollowupModuleStatus("OPEN");
            }
            TenantContext.runAsPlatform(
                    () -> {
                        AuditTableMaintenance.delete(
                                jdbc,
                                "DELETE FROM plt_audit_log WHERE action = 'FEATURE_SWITCH' AND"
                                        + " tenant_id IN (?, ?)",
                                TENANT_A,
                                TENANT_B);
                        deleteAccountsAndRoles();
                    });
        } finally {
            TenantContext.clear();
        }
    }

    // ---------------------------------------------------------------- 用例

    @Test
    @Order(1)
    void listMatchesCatalogAndTenantValues() {
        Map<String, Object> view = viewB();

        assertEquals(TENANT_B, ((Number) view.get("tenantId")).longValue());
        assertEquals(TENANT_B_CODE, view.get("code"));
        List<Map<String, Object>> features = items(view);
        assertEquals(catalog.definitions().size(), features.size());
        Map<String, Boolean> states = switchesB();
        for (int i = 0; i < features.size(); i++) {
            Map<String, Object> feature = features.get(i);
            assertEquals(
                    catalog.definitions().get(i).code(), feature.get("featureCode"), "行序 = 登记顺序");
            assertEquals("随访", feature.get("moduleName"));
            assertEquals(true, feature.get("moduleOpen"));
            assertEquals(
                    states.getOrDefault(String.valueOf(feature.get("featureCode")), false),
                    feature.get("enabled"),
                    feature.get("featureCode") + " 的取值应与租户库一致");
        }
        // 依赖关系：eri_cycle 的可切换性跟着 implant，implant 是否被依赖跟着 eri_cycle
        boolean implantOn = states.getOrDefault("implant", false);
        boolean eriOn = states.getOrDefault("eri_cycle", false);
        assertEquals(implantOn, item(view, "eri_cycle").get("dependenciesMet"));
        assertEquals(eriOn || implantOn, item(view, "eri_cycle").get("modifiable"));
        assertEquals(
                eriOn ? List.of("eri_cycle") : List.of(), item(view, "implant").get("blockedBy"));
        // 已开启的开关总能关闭；关闭的 implant 没有依赖，总能开启
        assertEquals(!implantOn || !eriOn, item(view, "implant").get("modifiable"));
    }

    @Test
    @Order(2)
    void switchingWritesTenantValueBumpsVersionsAndAudits() {
        String feature = "compare_highlight";
        boolean initial = switchesB().getOrDefault(feature, false);
        boolean target = !initial;
        Map<Long, Long> versionsA = versions(TENANT_A, TENANT_A_CODE);
        Map<String, Boolean> switchesA = tenantSwitches(TENANT_A, TENANT_A_CODE);
        Map<Long, Long> versionsB = versions(TENANT_B, TENANT_B_CODE);
        try {
            int auditsBefore = audits(TENANT_B).size();

            Map<String, Object> changed =
                    data(
                            put(
                                    featurePath(TENANT_B, feature),
                                    editor(),
                                    Map.of("enabled", target, "reason", "功能开关用例（示例）")));
            assertEquals(target, changed.get("enabled"));
            assertEquals(true, changed.get("modifiable"));

            // 租户库已写入；医院端 GET /auth/features 的数据源立即反映
            assertEquals(target, switchesB().get(feature));
            assertEquals(target, hospitalSwitchSource(feature));
            // 递增该院全部用户的权限版本；另一租户的版本与开关值不变
            Map<Long, Long> versionsAfter = versions(TENANT_B, TENANT_B_CODE);
            assertEquals(versionsB.keySet(), versionsAfter.keySet());
            versionsAfter.forEach(
                    (userId, version) ->
                            assertTrue(
                                    version > versionsB.get(userId), "用户 " + userId + " 的权限版本应递增"));
            assertEquals(versionsA, versions(TENANT_A, TENANT_A_CODE));
            assertEquals(switchesA, tenantSwitches(TENANT_A, TENANT_A_CODE));

            // 审计：对象、租户、操作者、前后值与原因
            List<Map<String, Object>> audits = audits(TENANT_B);
            assertEquals(auditsBefore + 1, audits.size());
            Map<String, Object> entry = audits.get(audits.size() - 1);
            assertEquals("plt_tenant", entry.get("object_type"));
            assertEquals(TENANT_B_CODE + ":feature:" + feature, entry.get("object_id"));
            assertEquals("{\"enabled\":" + initial + "}", entry.get("before_json"));
            assertEquals("{\"enabled\":" + target + "}", entry.get("after_json"));
            assertTrue(String.valueOf(entry.get("detail")).contains("功能开关用例（示例）"));
            assertEquals(accountId(EDITOR), ((Number) entry.get("actor_id")).longValue(), "审计记操作者");

            // 取值不变：直接返回，不写审计、不递增权限版本
            Map<String, Object> unchanged =
                    data(put(featurePath(TENANT_B, feature), editor(), Map.of("enabled", target)));
            assertEquals(target, unchanged.get("enabled"));
            assertEquals(auditsBefore + 1, audits(TENANT_B).size());
            assertEquals(versionsAfter, versions(TENANT_B, TENANT_B_CODE));
        } finally {
            restore(TENANT_B, TENANT_B_CODE, feature, initial);
        }
        // 恢复（不带原因）同样留痕
        assertEquals(initial, switchesB().get(feature));
        List<Map<String, Object>> audits = audits(TENANT_B);
        Map<String, Object> restored = audits.get(audits.size() - 1);
        assertEquals("{\"enabled\":" + initial + "}", restored.get("after_json"));
        assertFalse(String.valueOf(restored.get("detail")).contains("原因："), restored.toString());
    }

    @Test
    @Order(3)
    void dependenciesAreEnforced() {
        boolean initialImplant = switchesB().getOrDefault("implant", false);
        boolean initialEri = switchesB().getOrDefault("eri_cycle", false);
        try {
            // 前置：两个开关都关闭（先关依赖方）
            if (initialEri) {
                assertEquals(0, switchCode("eri_cycle", false));
            }
            if (initialImplant) {
                assertEquals(0, switchCode("implant", false));
            }

            // 依赖未开启：开通 40901 带依赖说明，数据不变；列表标出不可切换
            Map<String, Object> blocked =
                    put(featurePath(TENANT_B, "eri_cycle"), editor(), Map.of("enabled", true));
            assertEquals(40901, code(blocked));
            assertTrue(String.valueOf(blocked.get("message")).contains("植入记录"), blocked.toString());
            assertEquals(false, switchesB().get("eri_cycle"));
            Map<String, Object> off = viewB();
            assertEquals(false, item(off, "eri_cycle").get("dependenciesMet"));
            assertEquals(false, item(off, "eri_cycle").get("modifiable"));
            assertEquals(true, item(off, "implant").get("modifiable"));

            // 开通依赖方后可开通；此时依赖方被依赖，不能关闭
            assertEquals(0, switchCode("implant", true));
            assertEquals(0, switchCode("eri_cycle", true));
            Map<String, Object> on = viewB();
            assertEquals(List.of("eri_cycle"), item(on, "implant").get("blockedBy"));
            assertEquals(false, item(on, "implant").get("modifiable"));
            assertEquals(true, item(on, "eri_cycle").get("modifiable"));
            Map<String, Object> dependent =
                    put(featurePath(TENANT_B, "implant"), editor(), Map.of("enabled", false));
            assertEquals(40901, code(dependent));
            assertTrue(
                    String.valueOf(dependent.get("message")).contains("ERI 循环"),
                    dependent.toString());
            assertEquals(true, switchesB().get("implant"));

            // 先关依赖方，再关依赖
            assertEquals(0, switchCode("eri_cycle", false));
            assertEquals(0, switchCode("implant", false));
            assertEquals(false, switchesB().get("implant"));
        } finally {
            restore(TENANT_B, TENANT_B_CODE, "eri_cycle", initialEri);
            restore(TENANT_B, TENANT_B_CODE, "implant", initialImplant);
        }
    }

    @Test
    @Order(4)
    void missingRowIsInsertedWhenSwitchedOn() {
        String feature = "record_edit_submitted";
        boolean hadRow = switchesB().containsKey(feature);
        try {
            TenantContext.runAsTenant(TENANT_B, TENANT_B_CODE, () -> deleteRow(feature));
            assertEquals(false, item(viewB(), feature).get("enabled"));

            assertEquals(0, switchCode(feature, true));
            assertEquals(true, switchesB().get(feature));
            assertEquals(0, switchCode(feature, false));
            assertEquals(false, switchesB().get(feature));
        } finally {
            if (hadRow) {
                restore(TENANT_B, TENANT_B_CODE, feature, INITIAL.get(TENANT_B).get(feature));
            } else {
                TenantContext.runAsTenant(TENANT_B, TENANT_B_CODE, () -> deleteRow(feature));
            }
        }
    }

    @Test
    @Order(5)
    void unknownTenantOrSwitchAndBadRequestsAreRejected() {
        assertEquals(40400, code(get("/api/platform/tenants/999999/features", editor())));
        assertEquals(
                40400,
                code(
                        put(
                                featurePath(TENANT_B, "no_such_feature"),
                                editor(),
                                Map.of("enabled", true))));
        assertEquals(
                40001,
                code(
                        put(
                                featurePath(TENANT_B, "implant"),
                                editor(),
                                Map.of("reason", "缺 enabled（示例）"))));
        assertEquals(
                40001,
                code(
                        put(
                                featurePath(TENANT_B, "implant"),
                                editor(),
                                Map.of("enabled", true, "reason", "长".repeat(201)))));
    }

    @Test
    @Order(6)
    void readOnlyAccountAndClosedModuleAreRejected() {
        Map<String, Boolean> before = switchesB();

        // 只有 platform:tenant:view：读、写都 40300
        assertEquals(40300, code(get(featuresPath(TENANT_B), viewer())));
        assertEquals(
                40300,
                code(put(featurePath(TENANT_B, "implant"), viewer(), Map.of("enabled", true))));
        assertEquals(before, switchesB());

        // 所属模块未开通：40901，列表全部不可切换
        moduleTouched = true;
        setFollowupModuleStatus("CLOSED");
        try {
            Map<String, Object> closed =
                    put(featurePath(TENANT_B, "implant"), editor(), Map.of("enabled", true));
            assertEquals(40901, code(closed));
            assertTrue(String.valueOf(closed.get("message")).contains("未开通"), closed.toString());
            for (Map<String, Object> feature : items(viewB())) {
                assertEquals(false, feature.get("moduleOpen"), feature.toString());
                assertEquals(false, feature.get("modifiable"), feature.toString());
            }
            assertEquals(before, switchesB());
        } finally {
            setFollowupModuleStatus("OPEN");
        }
    }

    // ---------------------------------------------------------------- 账号与数据准备（调用方须处于平台 / 租户上下文）

    private void insertRole(String code, String name) {
        jdbc.update(
                "INSERT INTO plt_role (code, name, built_in, status) VALUES (?, ?, 0, 'ENABLED')",
                code,
                name);
    }

    private void grantMenu(String role, long menuId) {
        jdbc.update(
                "INSERT INTO plt_role_menu (role_id, menu_id) SELECT id, ? FROM plt_role"
                        + " WHERE code = ?",
                menuId,
                role);
    }

    private void insertAccount(String username, String displayName, String password, String role) {
        jdbc.update(
                "INSERT INTO plt_account (username, display_name, password_hash, status)"
                        + " VALUES (?, ?, ?, 'ENABLED')",
                username,
                displayName,
                passwordEncoder.encode(password));
        jdbc.update(
                "INSERT INTO plt_account_role (account_id, role_id)"
                        + " SELECT a.id, r.id FROM plt_account a, plt_role r"
                        + " WHERE a.username = ? AND r.code = ?",
                username,
                role);
    }

    /** 调用方须处于平台上下文。 */
    private void deleteAccountsAndRoles() {
        for (String username : List.of(EDITOR, VIEWER)) {
            jdbc.update(
                    "DELETE ar FROM plt_account_role ar JOIN plt_account a ON"
                            + " a.id = ar.account_id WHERE a.username = ?",
                    username);
            jdbc.update("DELETE FROM plt_account WHERE username = ?", username);
        }
        for (String role : List.of(EDITOR_ROLE, VIEWER_ROLE)) {
            jdbc.update(
                    "DELETE rm FROM plt_role_menu rm JOIN plt_role r ON r.id ="
                            + " rm.role_id WHERE r.code = ?",
                    role);
            jdbc.update("DELETE FROM plt_role WHERE code = ?", role);
        }
    }

    private void setFollowupModuleStatus(String status) {
        TenantContext.runAsPlatform(
                () ->
                        jdbc.update(
                                "UPDATE plt_tenant_module SET status = ? WHERE tenant_id = ?"
                                        + " AND module_code = 'followup'",
                                status,
                                TENANT_B));
    }

    // ---------------------------------------------------------------- 读写租户库（调用方须处于租户上下文）

    private Map<String, Boolean> tenantSwitches() {
        Map<String, Boolean> states = new HashMap<>();
        for (Map<String, Object> row :
                jdbc.queryForList("SELECT feature_code, enabled FROM cfg_feature")) {
            states.put(
                    String.valueOf(row.get("feature_code")),
                    ((Number) row.get("enabled")).intValue() == 1);
        }
        return states;
    }

    private Map<String, Boolean> tenantSwitches(long tenantId, String tenantCode) {
        return TenantContext.callAsTenant(tenantId, tenantCode, this::tenantSwitches);
    }

    /** demob 的开关值。 */
    private Map<String, Boolean> switchesB() {
        return tenantSwitches(TENANT_B, TENANT_B_CODE);
    }

    private void writeSwitch(String feature, boolean enabled) {
        jdbc.update(
                "INSERT INTO cfg_feature (feature_code, enabled) VALUES (?, ?)"
                        + " ON DUPLICATE KEY UPDATE enabled = ?",
                feature,
                enabled ? 1 : 0,
                enabled ? 1 : 0);
    }

    private void deleteRow(String feature) {
        jdbc.update("DELETE FROM cfg_feature WHERE feature_code = ?", feature);
    }

    private Map<Long, Long> versions(long tenantId, String tenantCode) {
        return TenantContext.callAsTenant(
                tenantId,
                tenantCode,
                () -> {
                    Map<Long, Long> versions = new HashMap<>();
                    for (Long userId : jdbc.queryForList("SELECT id FROM sys_user", Long.class)) {
                        versions.put(
                                userId, permissionVersions.current("HOSPITAL", tenantId, userId));
                    }
                    return versions;
                });
    }

    /** 医院端 GET /api/hospital/auth/features 读到的 demob 开关值（同一数据源 ConfigMapper）。 */
    private boolean hospitalSwitchSource(String feature) {
        return TenantContext.callAsTenant(
                TENANT_B,
                TENANT_B_CODE,
                () ->
                        configMapper.listFeatures().stream()
                                .filter(row -> feature.equals(row.featureCode()))
                                .findFirst()
                                .orElseThrow()
                                .enabled());
    }

    private List<Map<String, Object>> audits(long tenantId) {
        return TenantContext.callAsPlatform(
                () ->
                        jdbc.queryForList(
                                "SELECT actor_id, object_type, object_id, before_json, after_json,"
                                        + " detail FROM plt_audit_log"
                                        + " WHERE action = 'FEATURE_SWITCH' AND tenant_id = ?"
                                        + " ORDER BY id",
                                tenantId));
    }

    private long accountId(String username) {
        return TenantContext.callAsPlatform(
                () ->
                        jdbc.queryForObject(
                                "SELECT id FROM plt_account WHERE username = ?",
                                Long.class,
                                username));
    }

    // ---------------------------------------------------------------- 平台接口

    private static String featuresPath(long tenantId) {
        return "/api/platform/tenants/" + tenantId + "/features";
    }

    private static String featurePath(long tenantId, String featureCode) {
        return featuresPath(tenantId) + "/" + featureCode;
    }

    private String editor() {
        if (editorToken == null) {
            editorToken = login(EDITOR, editorPassword);
        }
        return editorToken;
    }

    private String viewer() {
        if (viewerToken == null) {
            viewerToken = login(VIEWER, viewerPassword);
        }
        return viewerToken;
    }

    private String login(String username, String password) {
        Map<String, Object> response =
                exchange(
                        HttpMethod.POST,
                        "/api/platform/auth/login",
                        null,
                        Map.of("username", username, "password", password));
        assertEquals(0, code(response), "平台账号登录应成功：" + response);
        return String.valueOf(data(response).get("token"));
    }

    /** 编辑账号看到的 demob 开关列表（请求须成功）。 */
    private Map<String, Object> viewB() {
        return data(get(featuresPath(TENANT_B), editor()));
    }

    /** 编辑账号切换 demob 的某个开关，返回响应码。 */
    private int switchCode(String feature, boolean enabled) {
        return code(put(featurePath(TENANT_B, feature), editor(), Map.of("enabled", enabled)));
    }

    /** 用例收尾：开关值与期望不同时经接口恢复（依赖不满足时直接写库）。 */
    private void restore(long tenantId, String tenantCode, String feature, boolean enabled) {
        if (tenantSwitches(tenantId, tenantCode).getOrDefault(feature, false) == enabled) {
            return;
        }
        Map<String, Object> response =
                put(featurePath(tenantId, feature), editor(), Map.of("enabled", enabled));
        if (code(response) != 0) {
            TenantContext.runAsTenant(tenantId, tenantCode, () -> writeSwitch(feature, enabled));
        }
    }

    private Map<String, Object> get(String path, String token) {
        return exchange(HttpMethod.GET, path, token, null);
    }

    private Map<String, Object> put(String path, String token, Map<String, Object> body) {
        return exchange(HttpMethod.PUT, path, token, body);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> exchange(
            HttpMethod method, String path, String token, Map<String, Object> body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.setBearerAuth(token);
        }
        HttpEntity<?> entity =
                body == null ? new HttpEntity<>(headers) : new HttpEntity<>(body, headers);
        ResponseEntity<Map> response = rest.exchange(path, method, entity, Map.class);
        return response.getBody();
    }

    private static int code(Map<?, ?> response) {
        Object value = response == null ? null : response.get("code");
        return value == null ? -1 : Integer.parseInt(value.toString());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Map<?, ?> response) {
        assertEquals(0, code(response), "请求应成功：" + response);
        return (Map<String, Object>) response.get("data");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> items(Map<String, Object> view) {
        return (List<Map<String, Object>>) view.get("features");
    }

    private static Map<String, Object> item(Map<String, Object> view, String featureCode) {
        return items(view).stream()
                .filter(feature -> featureCode.equals(feature.get("featureCode")))
                .findFirst()
                .orElseThrow();
    }
}
