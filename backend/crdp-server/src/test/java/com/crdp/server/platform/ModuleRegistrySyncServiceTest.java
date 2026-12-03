package com.crdp.server.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.crdp.framework.audit.AuditEvent;
import com.crdp.framework.audit.AuditLogger;
import com.crdp.platform.module.ModuleRegistry;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * E05-T04（PLT-MOD-002、003，启动时同步模块）：启动把代码登记的 followup 模块同步进
 * plt_module——缺失注册、版本变化更新并写版本记录、无变化只刷新同步时间；展示信息与上架状态不被覆盖。迁移版本取 db/tenant/followup 里最大的 Flyway
 * 脚本版本（真实 classpath，当前最大 V152__notice_research_task_reference.sql → "152"（研究任务通知关联； V1–V99
 * 已用尽种子（V100–V137）以下的号段，V138 起主迁移高于种子版本——全新种子库按版本序在种子后执行， V138 内的菜单授予正依赖种子 V100 建好的 TENANT_ADMIN
 * 角色）； 此前 V99__remote_monitor_record_feature.sql （E21-T12 / C-FU-025 远程监测记录功能开关）、V98 修正医院 C
 * 上限/下限频率硬规则 op 契约（E21-T24）、V97 E21-T21 转科室历史表 pt_dept_history / eri_list / abnormal_records； 此前
 * V95 E21-T09 随访序号列与功能开关、V94 医院 C 报告单类型与程控映射预置（E23-T21）、V93 fu_enrollment.last_visit_date（E21-T07
 * ERI 循环滚动基准）、V92 参数趋势功能开关、V91 医院 C 字段字典与两套计划、V86 dash_card_scan_progress 补录进度卡片目录行、V84
 * pt_visit_no_seq 随访编号年度流水、V83 pt_implant.note、V82 C 对比标红预置、V81 植入记录与电极三表）。
 */
class ModuleRegistrySyncServiceTest {

    private final JdbcTemplate platform = mock(JdbcTemplate.class);
    private final AuditLogger audit = mock(AuditLogger.class);
    private final ModuleRegistry registry = new ModuleRegistry();

    private ModuleRegistrySyncService service;

    @BeforeEach
    void setUp() {
        service = new ModuleRegistrySyncService(platform, registry, audit);
        when(platform.queryForList(contains("FROM plt_module WHERE code = ?"), eq("research")))
                .thenReturn(
                        List.of(
                                Map.of(
                                        "feature_version",
                                        "0.1.0",
                                        "migration_version",
                                        "159",
                                        "depends_on",
                                        "followup")));
    }

    private void stubCurrentRow(String featureVersion, String migrationVersion, String dependsOn) {
        when(platform.queryForList(contains("FROM plt_module WHERE code = ?"), eq("followup")))
                .thenReturn(
                        List.of(
                                Map.of(
                                        "feature_version",
                                        featureVersion,
                                        "migration_version",
                                        migrationVersion,
                                        "depends_on",
                                        dependsOn)));
    }

    @Test
    void startupRunTriggersSyncOfRegisteredModules() {
        stubCurrentRow("0.1.0", "152", "base");

        service.run(new DefaultApplicationArguments());

        // 验收：启动时同步（run 与手动 sync 走同一套逻辑）
        verify(platform)
                .update(
                        eq("UPDATE plt_module SET synced_at = CURRENT_TIMESTAMP(3) WHERE code = ?"),
                        eq("followup"));
    }

    @Test
    void missingModuleIsRegisteredWithDefaultsAndVersionRecord() {
        when(platform.queryForList(contains("FROM plt_module WHERE code = ?"), eq("followup")))
                .thenReturn(List.of());

        ModuleRegistrySyncService.SyncResult result = service.sync();

        assertEquals(2, result.outcomes().size());
        ModuleRegistrySyncService.SyncOutcome outcome = result.outcomes().get(0);
        assertEquals("followup", outcome.code());
        assertEquals("REGISTERED", outcome.action());
        assertEquals("0.1.0", outcome.featureVersion());
        assertEquals("152", outcome.migrationVersion(), "迁移版本取 followup 目录最大脚本版本 V152");

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        // 列序：code, name, description, base_module, feature_version, migration_version, depends_on
        verify(platform)
                .update(
                        sql.capture(),
                        eq("followup"),
                        eq("随访"),
                        contains("共用"),
                        eq(0),
                        eq("0.1.0"),
                        eq("152"),
                        eq("base"));
        // 注册写入默认展示信息与版本列，上架状态默认 ON（SQL 字面量，不在参数里）
        assertTrue(sql.getValue().contains("INSERT INTO plt_module ("), sql.getValue());
        assertTrue(sql.getValue().contains("'ON'"), "注册后默认上架：" + sql.getValue());

        verify(platform)
                .update(
                        contains("INSERT INTO plt_module_version"),
                        eq("followup"),
                        eq("0.1.0"),
                        eq("152"),
                        contains("随访"));

        ArgumentCaptor<AuditEvent> event = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audit).record(event.capture());
        assertEquals("MODULE_SYNC", event.getValue().eventType());
        assertEquals("plt_module:followup", event.getValue().target());
        assertTrue(event.getValue().detail().contains("注册模块"), event.getValue().detail());
    }

    @Test
    void changedVersionUpdatesOnlyRegistryColumnsAndRecordsVersion() {
        // V14 之后、首次同步之前：种子行的版本列为空串
        stubCurrentRow("", "", "");

        ModuleRegistrySyncService.SyncResult result = service.sync();

        assertEquals("UPDATED", result.outcomes().get(0).action());

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        // 列序：feature_version, migration_version, depends_on, code
        verify(platform).update(sql.capture(), eq("0.1.0"), eq("152"), eq("base"), eq("followup"));
        // 只更新随发版注册的列；name / description / status 由平台端维护，同步不覆盖（PLT-MOD-002）
        assertTrue(
                sql.getValue().contains("UPDATE plt_module SET feature_version"), sql.getValue());
        assertTrue(!sql.getValue().contains("name ="), sql.getValue());
        assertTrue(!sql.getValue().contains("status ="), sql.getValue());

        verify(platform)
                .update(
                        contains("INSERT INTO plt_module_version"),
                        eq("followup"),
                        eq("0.1.0"),
                        eq("152"),
                        contains("首期登记"));

        ArgumentCaptor<AuditEvent> event = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audit).record(event.capture());
        assertTrue(event.getValue().detail().contains("更新版本"), event.getValue().detail());
    }

    @Test
    void unchangedModuleOnlyRefreshesSyncedAt() {
        stubCurrentRow("0.1.0", "152", "base");

        ModuleRegistrySyncService.SyncResult result = service.sync();

        assertEquals("UNCHANGED", result.outcomes().get(0).action());
        verify(platform)
                .update(
                        eq("UPDATE plt_module SET synced_at = CURRENT_TIMESTAMP(3) WHERE code = ?"),
                        eq("followup"));
        verify(platform, never()).update(contains("plt_module_version"), any(Object[].class));
        verify(audit, never()).record(any());
    }

    @Test
    void registryFollowupMigrationLocationResolvesOnClasspath() {
        assertEquals("152", registry.migrationVersionOf(registry.find("followup").orElseThrow()));
    }
}
