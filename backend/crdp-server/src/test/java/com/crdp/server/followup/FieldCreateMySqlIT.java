package com.crdp.server.followup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.crdp.framework.excel.SimpleXlsx;
import com.crdp.framework.tenant.TenantContext;
import com.crdp.server.AuditTableMaintenance;
import com.crdp.server.platform.TenantModuleService;
import com.crdp.server.platform.TenantScopeService;
import java.io.ByteArrayInputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

/**
 * RS-28 端到端（验收原文：不用 Excel 也能新增字段并发布版本；ADR 0010：只开放给平台侧的账号）。场景按序：
 *
 * <ol>
 *   <li>只持 followup:field:edit 的医院账号：看得到字典，新建 40300，不落行；
 *   <li>持 followup:field:create 的医院账号新建数值字段、选项字段（新建选项集 / 沿用已有选项集）：稳定键与字段编码由系统生成、 存储
 *       json；敏感标记、未知分类、派生类型、没有 JSON 存储的表单、未知表单各自 40001 / 40400；随后发布新版本，表单模板 （当前发布版）里出现新字段，写
 *       FIELD_DICT_CREATE / FORM_PUBLISH 审计与 FIELD_CREATE 变更记录；
 *   <li>Excel 导入的新增行同此权限：维护账号新增行失败、更新行照常；新建账号同一文件新增成功（OQ-167）；
 *   <li>平台实施角色经租户视角代为新建敏感字段：缺操作原因 40001，带原因放行，平台访问审计 VIEW_PROXY_CONFIG、医院侧操作者 匿名「平台支持人员」；
 *   <li>另一租户的字典不受影响；随访模块关闭 40301，恢复即用。
 * </ol>
 *
 * <p>门控 CRDP_IT_MYSQL_PORT。只用应用内的路由 JdbcTemplate（不另连库）；账号由本 IT 自建（随机口令，只在内存里），结束后 删除账号与角色、新建的字段 /
 * 选项集 / 变更记录 / 审计，并把表单版本恢复到用例开始前。全部虚构数据。
 */
@ActiveProfiles("local")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "server.port=0")
@EnabledIfEnvironmentVariable(named = "CRDP_IT_MYSQL_PORT", matches = "\\d+")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FieldCreateMySqlIT {

    private static final long TENANT_A = 1L;
    private static final String TENANT_A_CODE = "demoa";
    private static final long TENANT_B = 2L;
    private static final String TENANT_B_CODE = "demob";

    private static final String FORM = "A_ANNUAL_FU";
    private static final String CATEGORY = "fu_echo";
    private static final String FIELDS = "/api/hospital/form/fields";
    private static final String IMPORT_KEY = "rs28_import_new";

    /** plt_menu：37 字段字典（followup:field:edit）、235 新建字段（followup:field:create，V125）、143 进入租户视角。 */
    private static final long MENU_FIELD = 37L;

    private static final long MENU_FIELD_CREATE = 235L;
    private static final long MENU_VIEW_ENTER = 143L;

    private static final String CREATOR = "it.rs28.creator";
    private static final String EDITOR = "it.rs28.editor";
    private static final String IMPLEMENTER = "it.rs28.implementer";
    private static final String CREATOR_ROLE = "IT_RS28_FIELD_CREATOR";
    private static final String EDITOR_ROLE = "IT_RS28_FIELD_EDITOR";
    private static final String IMPLEMENTER_ROLE = "IT_RS28_FIELD_IMPLEMENTER";

    /** 本 IT 新建字段的显示名都以它开头，清理按它认。 */
    private static final String LABEL_PREFIX = "RS28 ";

    private static final String REASON = "代为新建字段（示例）";
    private static final Pattern NUMBERED_KEY = Pattern.compile("^f(\\d+)$");

    @Autowired private TestRestTemplate rest;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private TenantModuleService moduleService;
    @Autowired private TenantScopeService scopeService;

    /** 平台放开「新建字段」前的可分配范围与变更记录水位（结束时恢复）。 */
    private Set<Long> assignableBefore;

    private long scopeLogMaxId;

    private final String creatorPassword = newPassword();
    private final String editorPassword = newPassword();
    private final String implementerPassword = newPassword();

    private int versionBefore;
    private String firstKey;
    private String secondKey;
    private String thirdKey;
    private String viewToken;
    private String sessionNo;

    private static String newPassword() {
        return "Aa1!" + UUID.randomUUID();
    }

    @BeforeAll
    void setUp() {
        // 有效权限 = 已开通模块 ∩ 可分配范围 ∩ 角色授权。「新建字段」是敏感权限：默认不在可分配范围里，
        // 这里由平台给 demoa 放开（敏感项原因必填），新建账号的角色才授得上
        TenantContext.runAsPlatform(
                () -> {
                    Set<Long> current = scopeService.assignableMenuIds(TENANT_A);
                    assertFalse(current.contains(MENU_FIELD_CREATE), "敏感权限默认不在可分配范围里（不进模板、不向角色补授）");
                    assignableBefore = new HashSet<>(current);
                    scopeLogMaxId =
                            jdbc.queryForObject(
                                    "SELECT COALESCE(MAX(id), 0) FROM plt_scope_log", Long.class);
                });
        Set<Long> released = new HashSet<>(assignableBefore);
        released.add(MENU_FIELD_CREATE);
        scopeService.apply(
                TENANT_A,
                new TenantScopeService.ScopeUpdateRequest(
                        new ArrayList<>(released),
                        Map.of(MENU_FIELD_CREATE, "IT 用例放开新建字段（示例）"),
                        "RS-28 用例放开新建字段（示例）"));
        TenantContext.runAsTenant(
                TENANT_A,
                TENANT_A_CODE,
                () -> {
                    insertTenantRole(EDITOR_ROLE, "RS28 字段维护角色（示例）", MENU_FIELD);
                    insertTenantRole(
                            CREATOR_ROLE, "RS28 字段新建角色（示例）", MENU_FIELD, MENU_FIELD_CREATE);
                    insertTenantUser(EDITOR, "RS28 维护账号（示例）", editorPassword);
                    insertTenantUser(CREATOR, "RS28 新建账号（示例）", creatorPassword);
                    linkUserRole(EDITOR, EDITOR_ROLE);
                    linkUserRole(CREATOR, CREATOR_ROLE);
                    versionBefore =
                            jdbc.queryForObject(
                                    "SELECT current_version FROM fe_form WHERE code = ?",
                                    Integer.class,
                                    FORM);
                });
        TenantContext.runAsPlatform(
                () -> {
                    // 可进入租户视角、可代为配置；代为配置资源清单留空 = 全部配置类资源（含字段字典）
                    jdbc.update(
                            "INSERT INTO plt_role (code, name, built_in, status, view_can_enter,"
                                    + " view_visible_scope, view_tenant_scope, view_can_configure)"
                                    + " VALUES (?, ?, 0, 'ENABLED', 1, 'CONFIG_ONLY', 'ALL', 1)",
                            IMPLEMENTER_ROLE,
                            "RS28 实施角色（示例）");
                    jdbc.update(
                            "INSERT INTO plt_role_menu (role_id, menu_id)"
                                    + " SELECT id, ? FROM plt_role WHERE code = ?",
                            MENU_VIEW_ENTER,
                            IMPLEMENTER_ROLE);
                    jdbc.update(
                            "INSERT INTO plt_account (username, display_name, password_hash, status)"
                                    + " VALUES (?, 'RS28 实施账号（示例）', ?, 'ENABLED')",
                            IMPLEMENTER,
                            passwordEncoder.encode(implementerPassword));
                    jdbc.update(
                            "INSERT INTO plt_account_role (account_id, role_id)"
                                    + " SELECT a.id, r.id FROM plt_account a, plt_role r"
                                    + " WHERE a.username = ? AND r.code = ?",
                            IMPLEMENTER,
                            IMPLEMENTER_ROLE);
                });
    }

    @AfterAll
    void cleanUp() {
        try {
            TenantContext.runAsTenant(
                    TENANT_A,
                    TENANT_A_CODE,
                    () -> {
                        List<String> keys = createdKeys();
                        if (!keys.isEmpty()) {
                            String in = placeholders(keys.size());
                            // 只删本 IT 新建的选项集（auto_ 前缀）；沿用的已有选项集不动
                            List<String> sets =
                                    jdbc.queryForList(
                                            "SELECT DISTINCT option_set_code FROM fe_field"
                                                    + " WHERE form_code = ? AND field_key IN ("
                                                    + in
                                                    + ") AND option_set_code LIKE 'auto\\_%'",
                                            String.class,
                                            withForm(keys));
                            for (String set : sets) {
                                jdbc.update("DELETE FROM fe_option WHERE set_code = ?", set);
                                jdbc.update("DELETE FROM fe_option_set WHERE code = ?", set);
                            }
                            jdbc.update(
                                    "DELETE FROM fe_field_dict_log WHERE form_code = ? AND field_key IN ("
                                            + in
                                            + ")",
                                    withForm(keys));
                            jdbc.update(
                                    "DELETE FROM fe_field WHERE form_code = ? AND field_key IN ("
                                            + in
                                            + ")",
                                    withForm(keys));
                        }
                        // 表单版本回到用例开始前：发布产生的版本快照一并撤掉
                        jdbc.update(
                                "DELETE FROM fe_form_version_field WHERE form_code = ? AND version > ?",
                                FORM,
                                versionBefore);
                        jdbc.update(
                                "DELETE FROM fe_form_version WHERE form_code = ? AND version > ?",
                                FORM,
                                versionBefore);
                        jdbc.update(
                                "UPDATE fe_form SET current_version = ? WHERE code = ?",
                                versionBefore,
                                FORM);
                        AuditTableMaintenance.delete(
                                jdbc,
                                "DELETE FROM aud_log WHERE user_name IN (?, ?) OR view_session_id = ?",
                                CREATOR,
                                EDITOR,
                                sessionNo);
                        AuditTableMaintenance.delete(
                                jdbc,
                                "DELETE FROM aud_login_log WHERE username IN (?, ?)",
                                CREATOR,
                                EDITOR);
                        for (String user : List.of(EDITOR, CREATOR)) {
                            jdbc.update(
                                    "DELETE FROM sys_user_role WHERE user_id IN"
                                            + " (SELECT id FROM sys_user WHERE username = ?)",
                                    user);
                            jdbc.update("DELETE FROM sys_user WHERE username = ?", user);
                        }
                        for (String role : List.of(EDITOR_ROLE, CREATOR_ROLE)) {
                            jdbc.update(
                                    "DELETE rm FROM sys_role_menu rm JOIN sys_role r ON r.id = rm.role_id"
                                            + " WHERE r.code = ?",
                                    role);
                            jdbc.update("DELETE FROM sys_role WHERE code = ?", role);
                        }
                    });
        } finally {
            TenantContext.runAsPlatform(
                    () -> {
                        if (sessionNo != null) {
                            AuditTableMaintenance.delete(
                                    jdbc,
                                    "DELETE FROM aud_platform_access_log WHERE view_session_id = ?",
                                    sessionNo);
                        }
                        if (assignableBefore != null) {
                            // 收回时平台自动收回各角色对它的授权；本 IT 的变更记录与审计一并清掉
                            scopeService.apply(
                                    TENANT_A,
                                    new TenantScopeService.ScopeUpdateRequest(
                                            new ArrayList<>(assignableBefore),
                                            Map.of(),
                                            "RS-28 用例收回新建字段（示例）"));
                        }
                        jdbc.update(
                                "DELETE FROM plt_scope_log WHERE tenant_id = ? AND id > ?",
                                TENANT_A,
                                scopeLogMaxId);
                        AuditTableMaintenance.delete(
                                jdbc,
                                "DELETE FROM plt_audit_log WHERE tenant_id = ?"
                                        + " AND action IN ('SCOPE_UPDATE', 'MODULE_CLOSE', 'MODULE_OPEN')"
                                        + " AND detail LIKE '%RS-28 用例%'",
                                TENANT_A);
                        jdbc.update(
                                "DELETE FROM plt_view_session WHERE account_name = ?", IMPLEMENTER);
                        AuditTableMaintenance.delete(
                                jdbc, "DELETE FROM aud_login_log WHERE username = ?", IMPLEMENTER);
                        jdbc.update(
                                "DELETE FROM plt_account_role WHERE account_id IN"
                                        + " (SELECT id FROM plt_account WHERE username = ?)",
                                IMPLEMENTER);
                        jdbc.update("DELETE FROM plt_account WHERE username = ?", IMPLEMENTER);
                        jdbc.update(
                                "DELETE rm FROM plt_role_menu rm JOIN plt_role r ON r.id = rm.role_id"
                                        + " WHERE r.code = ?",
                                IMPLEMENTER_ROLE);
                        jdbc.update("DELETE FROM plt_role WHERE code = ?", IMPLEMENTER_ROLE);
                    });
        }
    }

    // ---------------------------------------------------------------- 1. 默认拿不到的敏感权限

    @Test
    @Order(1)
    void createNeedsTheCreatePermission() {
        String editor = hospitalToken(EDITOR, editorPassword);

        assertEquals(0, code(get(FIELDS + "?formCode=" + FORM, editor)), "维护账号看得到字典");
        assertEquals(
                40300,
                code(post(FIELDS, editor, textCommand("RS28 无权限新建（示例）", null))),
                "没有 followup:field:create 40300（前端隐藏不能代替后端校验）");
        assertEquals(0, countFields("RS28 无权限新建（示例）"), "被拒的请求不落行");
    }

    // ---------------------------------------------------------------- 2. 新建字段 + 发布新版本

    @Test
    @Order(2)
    void creatorAddsFieldsThenPublishesANewVersion() {
        String creator = hospitalToken(CREATOR, creatorPassword);
        int maxBefore = maxNumberedKey();
        firstKey = String.format("f%03d", maxBefore + 1);
        secondKey = String.format("f%03d", maxBefore + 2);
        thirdKey = String.format("f%03d", maxBefore + 3);

        // 数值字段：单位、小数位、拦截范围、提示范围、必填、帮助
        Map<String, Object> number = textCommand("RS28 示例数值字段（示例）", "number");
        number.put("unit", "mm");
        number.put("decimals", 1);
        number.put("hardMin", 0);
        number.put("hardMax", 500);
        number.put("softMin", 50);
        number.put("softMax", 300);
        number.put("required", true);
        number.put("help", "示例：超出提示范围黄色提示，超出拦截范围不可保存");
        Map<?, ?> created = post(FIELDS, creator, number);
        assertEquals(0, code(created), "新建数值字段：" + created.get("message"));
        Map<?, ?> view = data(created);
        assertEquals(firstKey, view.get("key"), "稳定键 = 表单内最大序号加 1");
        assertEquals(firstKey, view.get("code"), "字段编码 = 稳定键");
        assertEquals(FORM, view.get("formCode"));
        assertEquals(CATEGORY, view.get("categoryKey"));
        assertEquals("复查超声", view.get("categoryLabel"));
        assertEquals("number", view.get("type"));
        assertEquals("json", view.get("storage"), "新建字段的值存记录 JSON，不改表");
        assertEquals("ENABLED", view.get("status"));
        assertEquals("mm", view.get("unit"));
        assertEquals(1, ((Number) view.get("decimals")).intValue());
        assertEquals(false, view.get("sensitive"));
        assertEquals(true, view.get("required"));
        assertEquals(500d, ((Number) ((Map<?, ?>) view.get("hardRange")).get("max")).doubleValue());
        assertEquals(50d, ((Number) ((Map<?, ?>) view.get("softRange")).get("min")).doubleValue());

        // 选项型：新建选项集（编码 auto_ + 稳定键，名称 = 显示名）
        Map<String, Object> radio = textCommand("RS28 示例单选字段（示例）", "radio");
        radio.put(
                "options",
                List.of(
                        option(0, "否（示例）", null),
                        Map.of("code", 1, "label", "是（示例）", "exclusive", true)));
        Map<?, ?> radioCreated = post(FIELDS, creator, radio);
        assertEquals(0, code(radioCreated), "新建选项字段：" + radioCreated.get("message"));
        Map<?, ?> radioView = data(radioCreated);
        assertEquals(secondKey, radioView.get("key"), "序号接着上一条");
        List<?> options = (List<?>) radioView.get("options");
        assertEquals(2, options.size());
        assertEquals(0, ((Number) ((Map<?, ?>) options.get(0)).get("code")).intValue());
        assertEquals("是（示例）", ((Map<?, ?>) options.get(1)).get("label"));
        assertEquals(true, ((Map<?, ?>) options.get(1)).get("exclusive"));
        assertEquals("auto_" + secondKey, optionSetOf(secondKey), "新建选项集的编码 = auto_ + 稳定键");

        // 选项集目录：新建的选项集与已有的选项集都在，供「沿用已有选项集」的下拉选用
        Map<?, ?> catalog = get("/api/hospital/form/option-sets", creator);
        assertEquals(0, code(catalog), "选项集目录：" + catalog.get("message"));
        assertTrue(
                ((List<?>) catalog.get("data"))
                        .stream()
                                .map(item -> String.valueOf(((Map<?, ?>) item).get("code")))
                                .anyMatch(code -> code.equals("auto_" + secondKey)),
                "目录里有新建的选项集");

        // 选项型：沿用已有选项集
        Map<String, Object> reuse = textCommand("RS28 示例是否字段（示例）", "radio");
        reuse.put("optionSetCode", "a_yesno");
        Map<?, ?> reused = post(FIELDS, creator, reuse);
        assertEquals(0, code(reused), "沿用已有选项集：" + reused.get("message"));
        assertEquals(thirdKey, data(reused).get("key"));
        assertEquals("a_yesno", optionSetOf(thirdKey));

        // 校验：敏感标记只有平台侧能设；分类、类型、表单不合法
        Map<String, Object> sensitive = textCommand("RS28 医院账号建敏感字段（示例）", "text");
        sensitive.put("sensitive", true);
        Map<?, ?> denied = post(FIELDS, creator, sensitive);
        assertEquals(40001, code(denied), "医院会话带敏感标记 40001");
        assertTrue(
                String.valueOf(denied.get("message")).contains("敏感标记只能由平台侧设置"), denied.toString());

        Map<String, Object> badCategory = textCommand("RS28 分类不存在（示例）", "text");
        badCategory.put("categoryKey", "nowhere");
        assertEquals(40001, code(post(FIELDS, creator, badCategory)), "分类不在表单分类中 40001");
        assertEquals(
                40001,
                code(post(FIELDS, creator, textCommand("RS28 派生字段（示例）", "derived"))),
                "派生类型随表单设计器提供，这里 40001");
        Map<String, Object> columnBound = textCommand("RS28 登记信息字段（示例）", "text");
        columnBound.put("formCode", "PT_REG_A");
        columnBound.put("categoryKey", "registration");
        assertEquals(
                40001, code(post(FIELDS, creator, columnBound)), "表单没有 JSON 存储的字段 40001（值没有地方保存）");
        Map<String, Object> unknownForm = textCommand("RS28 未知表单（示例）", "text");
        unknownForm.put("formCode", "NOPE");
        assertEquals(40400, code(post(FIELDS, creator, unknownForm)), "表单不存在 40400");
        int createdSoFar = countCreatedFieldsInA();
        assertEquals(3, createdSoFar, "校验失败的请求不落行");

        // 导入的新增行同此权限（OQ-167）：维护账号新增行失败、更新行照常
        byte[] file = importFile(firstKey);
        String editor = hospitalToken(EDITOR, editorPassword);
        Map<?, ?> editorReport = data(uploadImport(editor, file));
        assertEquals(0, ((Number) editorReport.get("created")).intValue(), editorReport.toString());
        assertEquals(1, ((Number) editorReport.get("updated")).intValue(), "更新行不受影响");
        assertEquals(1, ((Number) editorReport.get("failed")).intValue());
        Map<?, ?> failedRow = (Map<?, ?>) ((List<?>) editorReport.get("rows")).get(1);
        assertEquals("FAILED", failedRow.get("action"));
        assertTrue(
                String.valueOf(failedRow.get("message")).contains("无新增字段的权限"),
                failedRow.toString());

        // 新建账号用同一份文件：新增成功
        Map<?, ?> creatorReport = data(uploadImport(creator, file));
        assertEquals(
                1, ((Number) creatorReport.get("created")).intValue(), creatorReport.toString());
        assertEquals(0, ((Number) creatorReport.get("failed")).intValue());
        assertEquals(1, countFields("RS28 导入新增字段（示例）"));

        // 发布新版本：字典里的新字段进入表单模板
        int enabledBefore = enabledFieldCount();
        assertEquals(versionBefore, currentVersionOf(creator), "用例开始前的版本");
        Map<?, ?> published =
                post("/api/hospital/form/forms/" + FORM + "/publish", creator, Map.of());
        assertEquals(0, code(published), "发布新版本：" + published.get("message"));
        assertEquals(versionBefore + 1, ((Number) data(published).get("version")).intValue());
        assertEquals(
                enabledBefore, ((Number) data(published).get("fieldCount")).intValue(), "固化启用字段数");
        assertEquals(versionBefore + 1, currentVersionOf(creator), "发布后当前版本前移");

        Map<?, ?> schema = data(get("/api/hospital/form/forms/" + FORM, creator));
        List<?> categories = (List<?>) schema.get("categories");
        List<?> fieldsOfCategory =
                (List<?>)
                        ((Map<?, ?>)
                                        categories.stream()
                                                .filter(
                                                        item ->
                                                                CATEGORY.equals(
                                                                        ((Map<?, ?>) item)
                                                                                .get("key")))
                                                .findFirst()
                                                .orElseThrow())
                                .get("fields");
        List<String> keysOfCategory =
                fieldsOfCategory.stream()
                        .map(item -> String.valueOf(((Map<?, ?>) item).get("key")))
                        .toList();
        assertTrue(
                keysOfCategory.containsAll(List.of(firstKey, secondKey, thirdKey, IMPORT_KEY)),
                "当前发布版里有新建的字段：" + keysOfCategory);

        // 审计与变更记录
        TenantContext.runAsTenant(
                TENANT_A,
                TENANT_A_CODE,
                () -> {
                    assertEquals(
                            3,
                            jdbc.queryForObject(
                                    "SELECT COUNT(*) FROM aud_log WHERE action = 'FIELD_DICT_CREATE' AND user_name = ?",
                                    Integer.class,
                                    CREATOR),
                            "每次新建一条 FIELD_DICT_CREATE");
                    assertEquals(
                            1,
                            jdbc.queryForObject(
                                    "SELECT COUNT(*) FROM aud_log WHERE action = 'FORM_PUBLISH' AND user_name = ?",
                                    Integer.class,
                                    CREATOR),
                            "发布一条 FORM_PUBLISH");
                    assertEquals(
                            1,
                            jdbc.queryForObject(
                                    "SELECT COUNT(*) FROM fe_field_dict_log WHERE form_code = ? AND field_key = ?"
                                            + " AND action = 'FIELD_CREATE'",
                                    Integer.class,
                                    FORM,
                                    firstKey),
                            "新建写一条 FIELD_CREATE 变更记录");
                    String after =
                            jdbc.queryForObject(
                                    "SELECT after_json FROM fe_field_dict_log WHERE form_code = ? AND field_key = ?"
                                            + " AND action = 'FIELD_CREATE'",
                                    String.class,
                                    FORM,
                                    secondKey);
                    assertTrue(after.contains("1=是（示例）"), "变更记录带选项清单：" + after);
                });
    }

    // ---------------------------------------------------------------- 3. 租户视角代为新建敏感字段

    @Test
    @Order(3)
    void platformImplementerCreatesSensitiveFieldThroughTheTenantView() {
        enterView();
        Map<String, Object> command = textCommand("RS28 示例敏感字段（示例）", "text");
        command.put("sensitive", true);

        assertEquals(
                40001,
                code(exchange(HttpMethod.POST, FIELDS, viewToken, command, null)),
                "放行须带 X-View-Reason（二次确认并填写原因）");
        Map<?, ?> created = postWithReason(FIELDS, viewToken, command, REASON);
        assertEquals(0, code(created), "租户视角代为新建：" + created.get("message"));
        assertEquals(true, data(created).get("sensitive"), "平台侧可以设敏感标记");

        TenantContext.runAsTenant(
                TENANT_A,
                TENANT_A_CODE,
                () -> {
                    assertEquals(
                            1,
                            jdbc.queryForObject(
                                    "SELECT sensitive_flag FROM fe_field WHERE form_code = ? AND field_key = ?",
                                    Integer.class,
                                    FORM,
                                    String.valueOf(data(created).get("key"))));
                    // 医院侧操作日志操作者匿名（platform-spec §8）：「平台支持人员 会话号」
                    Map<String, Object> tenantLog =
                            jdbc.queryForMap(
                                    "SELECT user_name, display_name FROM aud_log WHERE action ="
                                            + " 'FIELD_DICT_CREATE' AND view_session_id = ?",
                                    sessionNo);
                    assertEquals("platform_view", tenantLog.get("user_name"));
                    assertEquals("平台支持人员 " + sessionNo, tenantLog.get("display_name"));
                });
        TenantContext.runAsPlatform(
                () -> {
                    Map<String, Object> proxyRow =
                            jdbc.queryForMap(
                                    "SELECT object_type, reason FROM aud_platform_access_log WHERE"
                                            + " action = 'VIEW_PROXY_CONFIG' AND view_session_id = ?"
                                            + " AND object_type = 'field'",
                                    sessionNo);
                    assertEquals(REASON, proxyRow.get("reason"), "代为配置记原因");
                });

        // 视角下也能发布
        Map<?, ?> published =
                postWithReason(
                        "/api/hospital/form/forms/" + FORM + "/publish",
                        viewToken,
                        Map.of(),
                        REASON);
        assertEquals(0, code(published), "租户视角发布：" + published.get("message"));
        exitView();
    }

    // ---------------------------------------------------------------- 4. 租户隔离与模块闸门

    @Test
    @Order(4)
    void createdFieldsStayInTheTenantAndRespectTheModuleGate() {
        int inA = countCreatedFieldsInA();
        assertTrue(inA >= 5, "A 院里有本 IT 新建的字段：" + inA);
        int inB =
                TenantContext.callAsTenant(
                        TENANT_B, TENANT_B_CODE, this::countCreatedFieldsInContext);
        assertEquals(0, inB, "每院一个库：B 院字典不受影响");

        String creator = hospitalToken(CREATOR, creatorPassword);
        try {
            moduleService.close(
                    TENANT_A, "followup", new TenantModuleService.CloseRequest("RS-28 用例关闭（示例）"));
            assertEquals(
                    40301,
                    code(post(FIELDS, creator, textCommand("RS28 模块关闭时新建（示例）", "text"))),
                    "随访模块关闭 40301");
            assertEquals(0, countFields("RS28 模块关闭时新建（示例）"));
        } finally {
            moduleService.open(
                    TENANT_A, "followup", new TenantModuleService.OpenRequest("RS-28 用例恢复（示例）"));
        }
        assertEquals(
                0, code(post(FIELDS, creator, textCommand("RS28 模块恢复后新建（示例）", "text"))), "恢复即用");
    }

    // ---------------------------------------------------------------- 数据准备（调用方须处于对应上下文）

    private void insertTenantRole(String code, String name, long... menus) {
        jdbc.update(
                "INSERT INTO sys_role (code, name, built_in, status, role_type)"
                        + " VALUES (?, ?, 0, 'ENABLED', 'CUSTOM')",
                code,
                name);
        for (long menu : menus) {
            jdbc.update(
                    "INSERT INTO sys_role_menu (role_id, menu_id) SELECT id, ? FROM sys_role WHERE code = ?",
                    menu,
                    code);
        }
    }

    private void insertTenantUser(String username, String displayName, String password) {
        jdbc.update(
                "INSERT INTO sys_user (username, display_name, password_hash, status,"
                        + " must_change_password) VALUES (?, ?, ?, 'ENABLED', 0)",
                username,
                displayName,
                passwordEncoder.encode(password));
    }

    private void linkUserRole(String username, String role) {
        jdbc.update(
                "INSERT INTO sys_user_role (user_id, role_id) SELECT u.id, r.id FROM sys_user u,"
                        + " sys_role r WHERE u.username = ? AND r.code = ?",
                username,
                role);
    }

    // ---------------------------------------------------------------- 读取辅助（调用方须处于租户 A 上下文）

    /** 表单内形如 fNNN 的最大序号（与服务端的生成规则同一口径，用来算期望的稳定键）。 */
    private int maxNumberedKey() {
        return TenantContext.callAsTenant(
                TENANT_A,
                TENANT_A_CODE,
                () -> {
                    int max = 0;
                    for (String key :
                            jdbc.queryForList(
                                    "SELECT field_key FROM fe_field WHERE form_code = ?",
                                    String.class,
                                    FORM)) {
                        Matcher matcher = NUMBERED_KEY.matcher(key);
                        if (matcher.matches()) {
                            max = Math.max(max, Integer.parseInt(matcher.group(1)));
                        }
                    }
                    return max;
                });
    }

    private int countFields(String label) {
        return TenantContext.callAsTenant(
                TENANT_A, TENANT_A_CODE, () -> countFieldsInContext(label));
    }

    /** 显示名以本 IT 前缀开头的字段数（含导入新增的那一条）。 */
    private int countCreatedFieldsInA() {
        return TenantContext.callAsTenant(
                TENANT_A, TENANT_A_CODE, () -> countCreatedFieldsInContext());
    }

    private int countCreatedFieldsInContext() {
        Integer count =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM fe_field WHERE label LIKE ?",
                        Integer.class,
                        LABEL_PREFIX + "%");
        return count == null ? 0 : count;
    }

    private int countFieldsInContext(String label) {
        Integer count =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM fe_field WHERE label = ?", Integer.class, label);
        return count == null ? 0 : count;
    }

    private List<String> createdKeys() {
        return jdbc.queryForList(
                "SELECT field_key FROM fe_field WHERE form_code = ? AND (label LIKE ? OR field_key = ?)",
                String.class,
                FORM,
                LABEL_PREFIX + "%",
                IMPORT_KEY);
    }

    private String optionSetOf(String key) {
        return TenantContext.callAsTenant(TENANT_A, TENANT_A_CODE, () -> optionSetOfInContext(key));
    }

    private String optionSetOfInContext(String key) {
        return jdbc.queryForObject(
                "SELECT option_set_code FROM fe_field WHERE form_code = ? AND field_key = ?",
                String.class,
                FORM,
                key);
    }

    private int enabledFieldCount() {
        return TenantContext.callAsTenant(
                TENANT_A, TENANT_A_CODE, this::enabledFieldCountInContext);
    }

    private int enabledFieldCountInContext() {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM fe_field WHERE form_code = ? AND status = 'ENABLED'",
                Integer.class,
                FORM);
    }

    private static Object[] withForm(List<String> keys) {
        Object[] args = new Object[keys.size() + 1];
        args[0] = FORM;
        for (int i = 0; i < keys.size(); i++) {
            args[i + 1] = keys.get(i);
        }
        return args;
    }

    private static String placeholders(int count) {
        return String.join(",", Collections.nCopies(count, "?"));
    }

    // ---------------------------------------------------------------- 请求体

    private static Map<String, Object> textCommand(String label, String type) {
        Map<String, Object> command = new LinkedHashMap<>();
        command.put("formCode", FORM);
        command.put("categoryKey", CATEGORY);
        command.put("label", label);
        command.put("type", type);
        return command;
    }

    private static Map<String, Object> option(int code, String label, Integer ordinal) {
        Map<String, Object> option = new LinkedHashMap<>();
        option.put("code", code);
        option.put("label", label);
        if (ordinal != null) {
            option.put("ordinal", ordinal);
        }
        return option;
    }

    /** 导入文件（表头取自下载的模板）：更新本 IT 新建的第一条字段 + 新增一行。 */
    private byte[] importFile(String keyOfUpdateRow) {
        String editor = hospitalToken(EDITOR, editorPassword);
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(editor);
        ResponseEntity<byte[]> template =
                rest.exchange(
                        FIELDS + "/import-template",
                        HttpMethod.GET,
                        new HttpEntity<>(headers),
                        byte[].class);
        List<String> header = SimpleXlsx.read(new ByteArrayInputStream(template.getBody())).get(0);
        return SimpleXlsx.write(
                header,
                List.of(
                        importRow(
                                header,
                                "表单编码",
                                FORM,
                                "稳定键",
                                keyOfUpdateRow,
                                "字段编码",
                                keyOfUpdateRow,
                                "显示名",
                                "RS28 示例数值字段·导入修订（示例）",
                                "分类键",
                                CATEGORY,
                                "类型",
                                "number",
                                "必填",
                                "是"),
                        importRow(
                                header,
                                "表单编码",
                                FORM,
                                "稳定键",
                                IMPORT_KEY,
                                "字段编码",
                                IMPORT_KEY,
                                "显示名",
                                "RS28 导入新增字段（示例）",
                                "分类键",
                                CATEGORY,
                                "类型",
                                "text")));
    }

    private static List<String> importRow(List<String> header, String... pairs) {
        List<String> cells = new ArrayList<>(Collections.nCopies(header.size(), ""));
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            int index = header.indexOf(pairs[i]);
            assertTrue(index >= 0, "模板里没有这一列：" + pairs[i]);
            cells.set(index, pairs[i + 1]);
        }
        return cells;
    }

    // ---------------------------------------------------------------- HTTP 辅助

    private String hospitalToken(String username, String password) {
        Map<?, ?> login =
                post(
                        "/api/hospital/auth/login",
                        null,
                        Map.of(
                                "tenantCode",
                                TENANT_A_CODE,
                                "username",
                                username,
                                "password",
                                password));
        assertEquals(0, code(login), "医院登录：" + login.get("message"));
        return String.valueOf(data(login).get("token"));
    }

    private void enterView() {
        Map<?, ?> login =
                post(
                        "/api/platform/auth/login",
                        null,
                        Map.of("username", IMPLEMENTER, "password", implementerPassword));
        assertEquals(0, code(login), "平台登录：" + login.get("message"));
        String platform = String.valueOf(data(login).get("token"));
        Map<?, ?> entered =
                post(
                        "/api/platform/tenant-view/sessions",
                        platform,
                        Map.of("tenantId", TENANT_A, "purpose", "CONFIG_CHECK", "note", REASON));
        assertEquals(0, code(entered), "进入租户视角：" + entered.get("message"));
        sessionNo = String.valueOf(data(entered).get("sessionNo"));
        Map<?, ?> ticket =
                post("/api/platform/tenant-view/sessions/current/entry-ticket", platform, Map.of());
        assertEquals(0, code(ticket), "签发进入凭据：" + ticket.get("message"));
        Map<?, ?> exchanged =
                post(
                        "/api/hospital/view/enter",
                        null,
                        Map.of("ticket", data(ticket).get("ticket")));
        assertEquals(0, code(exchanged), "换取视角令牌：" + exchanged.get("message"));
        viewToken = String.valueOf(data(exchanged).get("token"));
        assertNotNull(viewToken);
    }

    private void exitView() {
        if (viewToken != null) {
            exchange(HttpMethod.DELETE, "/api/hospital/view/session", viewToken, null, null);
            viewToken = null;
        }
    }

    private int currentVersionOf(String token) {
        List<?> forms = (List<?>) get("/api/hospital/form/forms", token).get("data");
        for (Object item : forms) {
            Map<?, ?> form = (Map<?, ?>) item;
            if (FORM.equals(form.get("code"))) {
                return ((Number) form.get("currentVersion")).intValue();
            }
        }
        throw new AssertionError("表单清单里没有 " + FORM);
    }

    private Map<?, ?> uploadImport(String token, byte[] file) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        MultiValueMap<String, Object> parts = new LinkedMultiValueMap<>();
        parts.add(
                "file",
                new ByteArrayResource(file) {
                    @Override
                    public String getFilename() {
                        return "fields.xlsx";
                    }
                });
        return rest.postForEntity(FIELDS + "/import", new HttpEntity<>(parts, headers), Map.class)
                .getBody();
    }

    private Map<?, ?> get(String path, String token) {
        return exchange(HttpMethod.GET, path, token, null, null);
    }

    private Map<?, ?> post(String path, String token, Map<String, ?> body) {
        return exchange(HttpMethod.POST, path, token, body, null);
    }

    private Map<?, ?> postWithReason(
            String path, String token, Map<String, ?> body, String reason) {
        return exchange(HttpMethod.POST, path, token, body, reason);
    }

    private Map<?, ?> exchange(
            HttpMethod method, String path, String token, Map<String, ?> body, String reason) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.setBearerAuth(token);
        }
        if (reason != null) {
            // 头值按 encodeURIComponent 百分号编码（中文原因无损）
            headers.set("X-View-Reason", URLEncoder.encode(reason, StandardCharsets.UTF_8));
        }
        ResponseEntity<Map> response =
                rest.exchange(path, method, new HttpEntity<>(body, headers), Map.class);
        @SuppressWarnings("unchecked")
        Map<?, ?> map = response.getBody();
        return map == null ? Map.of() : map;
    }

    private static int code(Map<?, ?> response) {
        return ((Number) response.get("code")).intValue();
    }

    private static Map<?, ?> data(Map<?, ?> response) {
        return (Map<?, ?>) response.get("data");
    }
}
