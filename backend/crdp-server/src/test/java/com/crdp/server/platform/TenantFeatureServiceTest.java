package com.crdp.server.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.crdp.framework.audit.AuditEntry;
import com.crdp.framework.audit.AuditLogger;
import com.crdp.framework.security.PermissionVersionStore;
import com.crdp.framework.tenant.TenantContext;
import com.crdp.framework.tenant.TenantRoutingDataSource;
import com.crdp.framework.web.ApiException;
import com.crdp.platform.feature.FeatureCatalog;
import com.crdp.platform.feature.FeatureDefinition;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * RS-27 单元测试：开通 / 关闭的依赖校验、所属模块校验、请求校验（纯函数），以及视图装配、写入、权限版本递增与审计。 真实 MySQL 的落库、权限版本与审计由 {@code
 * PlatformTenantFeatureMySqlIT} 验证。
 */
class TenantFeatureServiceTest {

    private static final long TENANT_ID = 1L;

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final AuditLogger audit = mock(AuditLogger.class);
    private final PermissionVersionStore permissionVersions = mock(PermissionVersionStore.class);
    private final TenantRoutingDataSource routing = mock(TenantRoutingDataSource.class);
    private final FeatureCatalog catalog = new FeatureCatalog();

    private TenantFeatureService service;

    @BeforeEach
    void setUp() {
        service = new TenantFeatureService(jdbc, catalog, routing, audit, permissionVersions);
        when(routing.hasTenant(anyLong())).thenReturn(true);
        TenantContext.usePlatform();
    }

    @AfterEach
    void cleanUp() {
        TenantContext.clear();
    }

    // ---------------------------------------------------------------- 纯函数校验

    @Test
    void enablingRequiresDependenciesToBeOn() {
        FeatureDefinition eriCycle = catalog.find("eri_cycle").orElseThrow();

        ApiException blocked =
                assertThrows(
                        ApiException.class,
                        () ->
                                TenantFeatureService.checkEnable(
                                        eriCycle, catalog, Map.of("implant", false)));
        assertEquals(40901, blocked.code());
        assertTrue(
                blocked.getMessage().contains("植入记录（implant）"),
                "依赖说明须列出未开通项：" + blocked.getMessage());
        TenantFeatureService.checkEnable(eriCycle, catalog, Map.of("implant", true));
        // 没有依赖的开关总能开启
        TenantFeatureService.checkEnable(catalog.find("report").orElseThrow(), catalog, Map.of());
    }

    @Test
    void disablingRequiresDependentsToBeOff() {
        FeatureDefinition implant = catalog.find("implant").orElseThrow();

        ApiException blocked =
                assertThrows(
                        ApiException.class,
                        () ->
                                TenantFeatureService.checkDisable(
                                        implant, catalog, Map.of("eri_cycle", true)));
        assertEquals(40901, blocked.code());
        assertTrue(
                blocked.getMessage().contains("ERI 循环（eri_cycle）"),
                "依赖说明须列出仍开启的依赖方：" + blocked.getMessage());
        TenantFeatureService.checkDisable(implant, catalog, Map.of("eri_cycle", false));
    }

    @Test
    void closedModuleRejectsChanges() {
        FeatureDefinition implant = catalog.find("implant").orElseThrow();

        ApiException closed =
                assertThrows(
                        ApiException.class,
                        () -> TenantFeatureService.checkModuleOpen(implant, "CLOSED", "随访"));
        assertEquals(40901, closed.code());
        assertTrue(closed.getMessage().contains("随访模块未开通"), closed.getMessage());
        assertTrue(closed.getMessage().contains("CLOSED"), closed.getMessage());
        ApiException neverOpened =
                assertThrows(
                        ApiException.class,
                        () -> TenantFeatureService.checkModuleOpen(implant, null, "随访"));
        assertTrue(neverOpened.getMessage().contains("未开通"), neverOpened.getMessage());
        TenantFeatureService.checkModuleOpen(implant, "OPEN", "随访");
    }

    @Test
    void requestValidation() {
        assertEquals(
                40001,
                assertThrows(
                                ApiException.class,
                                () ->
                                        TenantFeatureService.requiredEnabled(
                                                new TenantFeatureService.SwitchRequest(null, null)))
                        .code());
        assertTrue(
                TenantFeatureService.requiredEnabled(
                        new TenantFeatureService.SwitchRequest(true, null)));
        assertNull(TenantFeatureService.optionalReason("  "));
        assertEquals("上线（示例）", TenantFeatureService.optionalReason(" 上线（示例） "));
        ApiException tooLong =
                assertThrows(
                        ApiException.class,
                        () -> TenantFeatureService.optionalReason("长".repeat(201)));
        assertEquals(40001, tooLong.code());
    }

    @Test
    void switchabilityFollowsModuleDependenciesAndCurrentState() {
        FeatureDefinition implant = catalog.find("implant").orElseThrow();
        FeatureDefinition eriCycle = catalog.find("eri_cycle").orElseThrow();

        // 都关闭：implant 可开启，eri_cycle 依赖未满足不可开启
        assertEquals(List.of(), TenantFeatureService.blockedBy(implant, catalog, Map.of()));
        assertFalse(TenantFeatureService.dependenciesMet(eriCycle, catalog, Map.of()));
        // implant 开、eri_cycle 开：implant 被依赖不可关闭，eri_cycle 可关闭
        Map<String, Boolean> bothOn = Map.of("implant", true, "eri_cycle", true);
        assertEquals(
                List.of("eri_cycle"), TenantFeatureService.blockedBy(implant, catalog, bothOn));
        assertTrue(TenantFeatureService.dependenciesMet(eriCycle, catalog, bothOn));
    }

    // ---------------------------------------------------------------- 用例编排

    @Test
    void enablingWritesTenantValueBumpsVersionsAndAudits() {
        stubTenant("OPEN");
        stubFeatures(Map.of("implant", 0, "eri_cycle", 0));
        when(jdbc.queryForList(eq("SELECT id FROM sys_user"), eq(Long.class)))
                .thenReturn(List.of(7L, 8L));

        TenantFeatureService.FeatureSwitchView view =
                service.switchOf(
                        TENANT_ID,
                        "implant",
                        new TenantFeatureService.SwitchRequest(true, " 上线（示例） "));

        assertTrue(view.enabled());
        assertTrue(view.modifiable());
        assertEquals("随访", view.moduleName());
        assertEquals(List.of(), view.blockedBy());
        verify(jdbc).update(contains("INSERT INTO cfg_feature"), eq("implant"), eq(1), eq(1));
        verify(permissionVersions).bump("HOSPITAL", TENANT_ID, 7L);
        verify(permissionVersions).bump("HOSPITAL", TENANT_ID, 8L);
        ArgumentCaptor<AuditEntry> entry = ArgumentCaptor.forClass(AuditEntry.class);
        verify(audit).append(entry.capture());
        assertEquals("FEATURE_SWITCH", entry.getValue().action());
        assertEquals("platform", entry.getValue().module());
        assertEquals(TENANT_ID, entry.getValue().tenantId());
        assertEquals("plt_tenant", entry.getValue().objectType());
        assertEquals("demoa:feature:implant", entry.getValue().objectId());
        assertEquals("{\"enabled\":false}", entry.getValue().beforeJson());
        assertEquals("{\"enabled\":true}", entry.getValue().afterJson());
        assertTrue(
                entry.getValue().description().contains("开通功能开关 植入记录（implant）"),
                entry.getValue().description());
        assertTrue(
                entry.getValue().description().contains("原因：上线（示例）"),
                entry.getValue().description());
        assertTrue(
                entry.getValue().description().contains("刷新 2 个用户的权限版本"),
                entry.getValue().description());
    }

    @Test
    void unchangedValueIsANoOp() {
        stubTenant("OPEN");
        stubFeatures(Map.of("implant", 1));

        TenantFeatureService.FeatureSwitchView view =
                service.switchOf(
                        TENANT_ID, "implant", new TenantFeatureService.SwitchRequest(true, null));

        assertTrue(view.enabled());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
        verify(audit, never()).append(any());
        verify(permissionVersions, never()).bump(anyString(), any(), anyLong());
    }

    @Test
    void dependencyFailureAndClosedModuleLeaveDataUntouched() {
        stubTenant("OPEN");
        stubFeatures(Map.of("implant", 0, "eri_cycle", 0));

        ApiException dependency =
                assertThrows(
                        ApiException.class,
                        () ->
                                service.switchOf(
                                        TENANT_ID,
                                        "eri_cycle",
                                        new TenantFeatureService.SwitchRequest(true, null)));
        assertEquals(40901, dependency.code());

        stubTenant("CLOSED");
        ApiException closed =
                assertThrows(
                        ApiException.class,
                        () ->
                                service.switchOf(
                                        TENANT_ID,
                                        "implant",
                                        new TenantFeatureService.SwitchRequest(true, null)));
        assertEquals(40901, closed.code());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
        verify(audit, never()).append(any());
    }

    @Test
    void listMarksUnswitchableRowsAndUnknownTenantIs40400() {
        stubTenant("OPEN");
        stubFeatures(Map.of("implant", 0, "eri_cycle", 0));

        TenantFeatureService.TenantFeaturesView view = service.featuresOf(TENANT_ID);

        assertEquals("demoa", view.code());
        assertEquals(catalog.definitions().size(), view.features().size());
        TenantFeatureService.FeatureSwitchView implant = row(view, "implant");
        assertTrue(implant.moduleOpen());
        assertFalse(implant.enabled());
        assertTrue(implant.modifiable());
        TenantFeatureService.FeatureSwitchView eriCycle = row(view, "eri_cycle");
        assertFalse(eriCycle.dependenciesMet());
        assertFalse(eriCycle.modifiable());

        when(jdbc.queryForList(contains("FROM plt_tenant WHERE id ="), eq(999L)))
                .thenReturn(List.of());
        assertEquals(
                40400, assertThrows(ApiException.class, () -> service.featuresOf(999L)).code());
        assertEquals(
                40400,
                assertThrows(
                                ApiException.class,
                                () ->
                                        service.switchOf(
                                                TENANT_ID,
                                                "no_such_feature",
                                                new TenantFeatureService.SwitchRequest(true, null)))
                        .code());
    }

    // ---------------------------------------------------------------- 桩

    private void stubTenant(String moduleStatus) {
        when(jdbc.queryForList(contains("FROM plt_tenant WHERE id ="), eq(TENANT_ID)))
                .thenReturn(
                        List.of(
                                Map.of(
                                        "id", TENANT_ID,
                                        "code", "demoa",
                                        "name", "示例医院",
                                        "status", "ENABLED")));
        when(jdbc.queryForList(contains("FROM plt_tenant_module WHERE"), eq(TENANT_ID)))
                .thenReturn(List.of(Map.of("module_code", "followup", "status", moduleStatus)));
        when(jdbc.queryForList(contains("FROM plt_module")))
                .thenReturn(List.of(Map.of("code", "followup", "name", "随访")));
    }

    private void stubFeatures(Map<String, Integer> enabledByCode) {
        List<Map<String, Object>> rows =
                enabledByCode.entrySet().stream()
                        .map(
                                entry ->
                                        Map.<String, Object>of(
                                                "feature_code",
                                                entry.getKey(),
                                                "enabled",
                                                entry.getValue()))
                        .toList();
        when(jdbc.queryForList(contains("FROM cfg_feature"))).thenReturn(rows);
    }

    private static TenantFeatureService.FeatureSwitchView row(
            TenantFeatureService.TenantFeaturesView view, String code) {
        return view.features().stream()
                .filter(feature -> code.equals(feature.featureCode()))
                .findFirst()
                .orElseThrow();
    }
}
