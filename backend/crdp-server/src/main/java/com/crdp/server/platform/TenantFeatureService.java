package com.crdp.server.platform;

import com.crdp.framework.audit.AuditEntry;
import com.crdp.framework.audit.AuditLogger;
import com.crdp.framework.security.PermissionVersionStore;
import com.crdp.framework.tenant.TenantContext;
import com.crdp.framework.tenant.TenantRoutingDataSource;
import com.crdp.framework.tenant.UnknownTenantDataSourceException;
import com.crdp.framework.web.ApiException;
import com.crdp.platform.feature.FeatureCatalog;
import com.crdp.platform.feature.FeatureDefinition;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 按租户开通 / 关闭功能开关（RS-27，pages.md §11.1；验收：平台管理员能在界面上为某租户开通一个功能，并写审计）。
 *
 * <p>开关值在各租户库 {@code cfg_feature}（没有行 = 关闭），目录与依赖取 {@link FeatureCatalog}。开通前校验所属模块已开通、依赖的开关已开启；
 * 关闭前校验依赖它的开关已关闭（与模块开通 / 关闭同一口径，40901 带说明）。变更后递增该院全部用户的权限版本（E04-T06 机制，与模块开通 /
 * 关闭、配置模板应用一致）：医院端下一次刷新权限重新拉取 开关，入口随之出现 / 隐藏；后端的开关判定每次查库、不缓存，下一次请求即按新值放行 / 拒绝。每次变更写平台审计
 * FEATURE_SWITCH（带租户 ID，审计中心可按租户检索）。
 */
@Service
public class TenantFeatureService {

    private static final int REASON_MAX = 200;

    private static final int DETAIL_MAX = 512;

    /** 已开通的模块状态（{@link TenantModuleService#STATUS_OPEN}）。 */
    private static final String MODULE_OPEN = TenantModuleService.STATUS_OPEN;

    private final JdbcTemplate jdbc;
    private final FeatureCatalog catalog;
    private final TenantRoutingDataSource routing;
    private final AuditLogger audit;
    private final PermissionVersionStore permissionVersions;

    public TenantFeatureService(
            JdbcTemplate jdbc,
            FeatureCatalog catalog,
            TenantRoutingDataSource routing,
            AuditLogger audit,
            PermissionVersionStore permissionVersions) {
        this.jdbc = jdbc;
        this.catalog = catalog;
        this.routing = routing;
        this.audit = audit;
        this.permissionVersions = permissionVersions;
    }

    // ---------------------------------------------------------------- DTO

    /** 开通 / 关闭请求：enabled 必填；原因可留空（留痕），最长 200 字。 */
    public record SwitchRequest(Boolean enabled, String reason) {}

    /** 租户详情 · 功能开关页签的行：目录信息 + 该租户的当前值与可切换性。 */
    public record FeatureSwitchView(
            String featureCode,
            String name,
            String description,
            String moduleCode,
            String moduleName,
            boolean moduleOpen,
            boolean enabled,
            boolean defaultEnabled,
            List<String> dependsOn,
            boolean dependenciesMet,
            List<String> blockedBy,
            boolean modifiable) {}

    public record TenantFeaturesView(
            long tenantId,
            String code,
            String name,
            String tenantStatus,
            List<FeatureSwitchView> features) {}

    // ---------------------------------------------------------------- 查询

    /** 租户详情 · 功能开关页签：目录全量行 + 该租户的开关值与可切换性。 */
    public TenantFeaturesView featuresOf(long tenantId) {
        return TenantContext.callAsPlatform(
                () -> {
                    Map<String, Object> tenant = requireTenant(tenantId);
                    String tenantCode = str(tenant.get("code"));
                    requireRoutable(tenantId);
                    Map<String, String> moduleStates = moduleStates(tenantId);
                    Map<String, String> moduleNames = moduleNames();
                    Map<String, Boolean> states = featureStates(tenantId, tenantCode);
                    List<FeatureSwitchView> features =
                            catalog.definitions().stream()
                                    .map(def -> toView(def, moduleStates, moduleNames, states))
                                    .toList();
                    return new TenantFeaturesView(
                            tenantId,
                            tenantCode,
                            str(tenant.get("name")),
                            str(tenant.get("status")),
                            features);
                });
    }

    // ---------------------------------------------------------------- 开通 / 关闭

    public FeatureSwitchView switchOf(long tenantId, String featureCode, SwitchRequest request) {
        boolean enabled = requiredEnabled(request);
        String reason = optionalReason(request == null ? null : request.reason());
        return TenantContext.callAsPlatform(
                () -> {
                    Map<String, Object> tenant = requireTenant(tenantId);
                    String tenantCode = str(tenant.get("code"));
                    FeatureDefinition definition =
                            catalog.find(featureCode)
                                    .orElseThrow(() -> new ApiException(404, 40400, "功能开关不存在"));
                    requireRoutable(tenantId);
                    Map<String, String> moduleStates = moduleStates(tenantId);
                    Map<String, String> moduleNames = moduleNames();
                    checkModuleOpen(
                            definition,
                            moduleStates.get(definition.moduleCode()),
                            moduleNames.getOrDefault(
                                    definition.moduleCode(), definition.moduleCode()));
                    Map<String, Boolean> states = featureStates(tenantId, tenantCode);
                    boolean before = isEnabled(definition, states);
                    if (before != enabled) {
                        if (enabled) {
                            checkEnable(definition, catalog, states);
                        } else {
                            checkDisable(definition, catalog, states);
                        }
                        writeState(tenantId, tenantCode, definition, enabled);
                        states.put(definition.code(), enabled);
                        int refreshedUsers = bumpTenantPermissionVersions(tenantId, tenant);
                        audit.append(
                                AuditEntry.operation("platform", "FEATURE_SWITCH")
                                        .tenantId(tenantId)
                                        .objectType("plt_tenant")
                                        .objectId(tenantCode + ":feature:" + definition.code())
                                        .beforeJson("{\"enabled\":" + before + "}")
                                        .afterJson("{\"enabled\":" + enabled + "}")
                                        .description(
                                                abbreviate(
                                                        (enabled ? "开通功能开关 " : "关闭功能开关 ")
                                                                + definition.name()
                                                                + "（"
                                                                + definition.code()
                                                                + "）"
                                                                + suffixReason(reason)
                                                                + "；刷新 "
                                                                + refreshedUsers
                                                                + " 个用户的权限版本",
                                                        DETAIL_MAX))
                                        .build());
                    }
                    return toView(definition, moduleStates, moduleNames, states);
                });
    }

    // ---------------------------------------------------------------- 校验（纯函数，供单测）

    /** 所属模块未开通时不能修改开关（与模块级配置同口径）。 */
    static void checkModuleOpen(
            FeatureDefinition definition, String moduleStatus, String moduleName) {
        if (!MODULE_OPEN.equals(moduleStatus)) {
            throw new ApiException(
                    409,
                    40901,
                    moduleName
                            + "模块未开通，不能修改功能开关（当前状态："
                            + (moduleStatus == null ? "未开通" : moduleStatus)
                            + "）");
        }
    }

    /** 开通校验：依赖的开关须全部已开启（返回 40901 带依赖说明）。 */
    static void checkEnable(
            FeatureDefinition definition, FeatureCatalog catalog, Map<String, Boolean> states) {
        List<String> missing = new ArrayList<>();
        for (String dependency : definition.dependsOn()) {
            FeatureDefinition required = catalog.find(dependency).orElse(null);
            if (!isEnabled(required, states)) {
                missing.add(label(required, dependency));
            }
        }
        if (!missing.isEmpty()) {
            throw new ApiException(409, 40901, "依赖校验失败：须先开通 " + String.join("、", missing));
        }
    }

    /** 关闭校验：依赖它的开关仍开启时先关依赖方（返回 40901 带依赖说明）。 */
    static void checkDisable(
            FeatureDefinition definition, FeatureCatalog catalog, Map<String, Boolean> states) {
        List<String> dependents = new ArrayList<>();
        for (FeatureDefinition dependent : catalog.dependentsOf(definition.code())) {
            if (isEnabled(dependent, states)) {
                dependents.add(label(dependent, dependent.code()));
            }
        }
        if (!dependents.isEmpty()) {
            throw new ApiException(
                    409, 40901, "依赖校验失败：功能仍被已开启的 " + String.join("、", dependents) + " 依赖，请先关闭它们");
        }
    }

    /** 请求校验：enabled 必填。 */
    static boolean requiredEnabled(SwitchRequest request) {
        if (request == null || request.enabled() == null) {
            throw new ApiException(400, 40001, "必须指明开通或关闭（enabled）");
        }
        return request.enabled();
    }

    /** 原因：可留空，填了则去首尾空格、最长 200 字（留痕）。 */
    static String optionalReason(String reason) {
        if (reason == null || reason.isBlank()) {
            return null;
        }
        String trimmed = reason.trim();
        if (trimmed.length() > REASON_MAX) {
            throw new ApiException(400, 40001, "原因过长（最多 " + REASON_MAX + " 个字符）");
        }
        return trimmed;
    }

    /** 依赖它的、仍处于开启状态的开关（保持登记顺序）。 */
    static List<String> blockedBy(
            FeatureDefinition definition, FeatureCatalog catalog, Map<String, Boolean> states) {
        return catalog.dependentsOf(definition.code()).stream()
                .filter(dependent -> isEnabled(dependent, states))
                .map(FeatureDefinition::code)
                .toList();
    }

    /** 依赖的开关是否全部已开启（没有依赖 = true）。 */
    static boolean dependenciesMet(
            FeatureDefinition definition, FeatureCatalog catalog, Map<String, Boolean> states) {
        return definition.dependsOn().stream()
                .allMatch(dependency -> isEnabled(catalog.find(dependency).orElse(null), states));
    }

    // ---------------------------------------------------------------- 内部

    private FeatureSwitchView toView(
            FeatureDefinition definition,
            Map<String, String> moduleStates,
            Map<String, String> moduleNames,
            Map<String, Boolean> states) {
        boolean enabled = isEnabled(definition, states);
        boolean moduleOpen = MODULE_OPEN.equals(moduleStates.get(definition.moduleCode()));
        boolean dependenciesMet = dependenciesMet(definition, catalog, states);
        List<String> blockedBy = blockedBy(definition, catalog, states);
        // 已开启的开关总能关闭（依赖未满足时关闭正是纠正办法）；关闭的开关只在依赖满足时能开启
        boolean modifiable = moduleOpen && (enabled ? blockedBy.isEmpty() : dependenciesMet);
        return new FeatureSwitchView(
                definition.code(),
                definition.name(),
                definition.description(),
                definition.moduleCode(),
                moduleNames.getOrDefault(definition.moduleCode(), definition.moduleCode()),
                moduleOpen,
                enabled,
                definition.defaultEnabled(),
                definition.dependsOn(),
                dependenciesMet,
                blockedBy,
                modifiable);
    }

    private Map<String, Object> requireTenant(long tenantId) {
        List<Map<String, Object>> rows =
                jdbc.queryForList(
                        "SELECT id, code, name, status FROM plt_tenant WHERE id = ?", tenantId);
        if (rows.isEmpty()) {
            throw new ApiException(404, 40400, "租户不存在");
        }
        return rows.get(0);
    }

    /** 开关值在租户库：租户库未注册路由（开通未完成）时无法读写。 */
    private void requireRoutable(long tenantId) {
        if (!routing.hasTenant(tenantId)) {
            throw new ApiException(409, 40901, "租户库未注册路由，无法读写功能开关，请先完成租户开通");
        }
    }

    private Map<String, String> moduleStates(long tenantId) {
        Map<String, String> states = new HashMap<>();
        for (Map<String, Object> row :
                jdbc.queryForList(
                        "SELECT module_code, status FROM plt_tenant_module WHERE tenant_id = ?",
                        tenantId)) {
            states.put(str(row.get("module_code")), str(row.get("status")));
        }
        return states;
    }

    private Map<String, String> moduleNames() {
        return jdbc.queryForList("SELECT code, name FROM plt_module").stream()
                .collect(
                        Collectors.toMap(
                                row -> str(row.get("code")),
                                row -> str(row.get("name")),
                                (a, b) -> a));
    }

    private Map<String, Boolean> featureStates(long tenantId, String tenantCode) {
        Map<String, Boolean> states = new HashMap<>();
        for (Map<String, Object> row :
                TenantContext.callAsTenant(
                        tenantId,
                        tenantCode,
                        () -> jdbc.queryForList("SELECT feature_code, enabled FROM cfg_feature"))) {
            states.put(str(row.get("feature_code")), ((Number) row.get("enabled")).intValue() == 1);
        }
        return states;
    }

    /** 写租户库 cfg_feature：没有行则插入，已有行则更新（不用 VALUES() 写法，避免 8.0.20 起的弃用告警）。 */
    private void writeState(
            long tenantId, String tenantCode, FeatureDefinition definition, boolean enabled) {
        TenantContext.callAsTenant(
                tenantId,
                tenantCode,
                () -> {
                    jdbc.update(
                            "INSERT INTO cfg_feature (feature_code, enabled) VALUES (?, ?)"
                                    + " ON DUPLICATE KEY UPDATE enabled = ?",
                            definition.code(),
                            enabled ? 1 : 0,
                            enabled ? 1 : 0);
                    return null;
                });
    }

    /** 递增该租户全部用户的权限版本（E04-T06）：医院端下一次刷新权限时重新拉取开关，入口立即跟上。 */
    private int bumpTenantPermissionVersions(long tenantId, Map<String, Object> tenant) {
        try {
            return TenantContext.callAsTenant(
                    tenantId,
                    str(tenant.get("code")),
                    () -> {
                        List<Long> userIds =
                                jdbc.queryForList("SELECT id FROM sys_user", Long.class);
                        userIds.forEach(
                                userId -> permissionVersions.bump("HOSPITAL", tenantId, userId));
                        return userIds.size();
                    });
        } catch (UnknownTenantDataSourceException | DataAccessException ex) {
            // 租户库暂不可达：开关值已写入，入口在会话重算 / 下次登录时生效，不阻塞本次操作
            return 0;
        }
    }

    private static boolean isEnabled(FeatureDefinition definition, Map<String, Boolean> states) {
        return definition != null && Boolean.TRUE.equals(states.get(definition.code()));
    }

    private static String label(FeatureDefinition definition, String code) {
        return definition == null ? code : definition.name() + "（" + code + "）";
    }

    private static String suffixReason(String reason) {
        return reason == null ? "" : "；原因：" + reason;
    }

    private static String abbreviate(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }
}
