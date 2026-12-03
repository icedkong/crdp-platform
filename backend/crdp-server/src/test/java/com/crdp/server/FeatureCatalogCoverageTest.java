package com.crdp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.crdp.platform.feature.FeatureCatalog;
import com.crdp.platform.feature.FeatureDefinition;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * RS-27：功能开关统一登记的核对——种子与迁移脚本里落的每个开关、后端各处判定用的每个开关常量都在 {@link FeatureCatalog} 里，
 * 登记的默认值与脚本一致。新增开关忘了登记时在这里失败。
 */
class FeatureCatalogCoverageTest {

    private static final Path MIGRATIONS = Path.of("src/main/resources/db/tenant");

    private static final Pattern INSERT =
            Pattern.compile(
                    "INSERT\\s+INTO\\s+cfg_feature\\s*\\(\\s*feature_code\\s*,\\s*enabled\\s*\\)"
                            + "\\s*VALUES\\s*(.*?);",
                    Pattern.DOTALL);

    private static final Pattern ROW =
            Pattern.compile("\\(\\s*'([a-z0-9_]+)'\\s*,\\s*([01])\\s*\\)");

    /** 后端按开关判定的常量（类名、字段名）；新增判定点时在这里补一行。 */
    private static final List<List<String>> CONSTANTS =
            List.of(
                    List.of(
                            "com.crdp.followup.importer.app.ImportJobService",
                            "FEATURE_WIDE_IMPORT"),
                    List.of("com.crdp.followup.record.app.BackfillTaskLinkService", "FEATURE"),
                    List.of(
                            "com.crdp.followup.record.app.FollowupSequenceService",
                            "FEATURE_RECORD_SEQUENCE_NO"),
                    List.of(
                            "com.crdp.followup.record.app.RecordBackfillService",
                            "FEATURE_REMOTE_MONITOR_RECORD"),
                    List.of(
                            "com.crdp.followup.record.app.RecordEntryService",
                            "FEATURE_RECORD_EDIT_SUBMITTED"),
                    List.of(
                            "com.crdp.followup.plan.app.DevicePlanMappingService",
                            "FEATURE_IMPLANT"),
                    List.of(
                            "com.crdp.followup.dashboard.app.DashboardKpiService",
                            "SCAN_PROGRESS_FEATURE"),
                    List.of(
                            "com.crdp.followup.dashboard.app.DashboardKpiService",
                            "ERI_CYCLE_FEATURE"),
                    List.of(
                            "com.crdp.followup.patient.app.PatientOverviewService",
                            "FEATURE_IMPLANT"),
                    List.of(
                            "com.crdp.followup.patient.app.PatientOverviewService",
                            "FEATURE_ERI_CYCLE"),
                    List.of(
                            "com.crdp.followup.patient.app.PatientOverviewService",
                            "FEATURE_SCAN_PROGRESS"),
                    List.of(
                            "com.crdp.followup.patient.app.PatientOverviewService",
                            "FEATURE_COMPARE_HIGHLIGHT"),
                    List.of("com.crdp.followup.implant.app.ImplantService", "FEATURE_IMPLANT"),
                    List.of(
                            "com.crdp.followup.task.app.FollowupTaskQueryService",
                            "FEATURE_IMPLANT"),
                    List.of(
                            "com.crdp.followup.task.app.FollowupTaskQueryService",
                            "FEATURE_COMPARE_HIGHLIGHT"),
                    List.of("com.crdp.followup.compare.app.CompareRuleService", "FEATURE_CODE"),
                    List.of(
                            "com.crdp.followup.report.app.ReportTranscribeService",
                            "SCAN_PROGRESS_FEATURE"),
                    List.of("com.crdp.followup.report.app.ReportInboxService", "FEATURE"),
                    List.of("com.crdp.followup.report.app.ReportService", "SCAN_PROGRESS_FEATURE"),
                    List.of(
                            "com.crdp.followup.stats.app.NodeOccurrenceStatsService",
                            "NODE_RATE_FEATURE"),
                    List.of("com.crdp.followup.stats.app.DeviceDistService", "IMPLANT_FEATURE"),
                    List.of("com.crdp.followup.stats.app.EriListService", "ERI_CYCLE_FEATURE"),
                    List.of(
                            "com.crdp.followup.stats.app.ScanProgressService",
                            "SCAN_PROGRESS_FEATURE"),
                    List.of(
                            "com.crdp.followup.stats.app.AbnormalRecordsService",
                            "IMPLANT_FEATURE"));

    /** 只由医院端前端按 /auth/features 显隐、后端不单独判定的开关（components.md §1.3；患者详情页签 detail-tabs-logic）。 */
    private static final List<String> FRONTEND_ONLY = List.of("report", "param_trend");

    private final FeatureCatalog catalog = new FeatureCatalog();

    @Test
    void scriptedSwitchesAreRegisteredWithMatchingDefaults() throws IOException {
        Map<String, Boolean> scripted = scriptedSwitches();
        assertTrue(scripted.containsKey("report"), "应能从种子里读到开关");
        for (Map.Entry<String, Boolean> entry : scripted.entrySet()) {
            FeatureDefinition definition =
                    catalog.find(entry.getKey())
                            .orElseThrow(
                                    () -> new AssertionError("脚本里落了开关但目录没有登记：" + entry.getKey()));
            assertEquals(
                    entry.getValue(),
                    definition.defaultEnabled(),
                    entry.getKey() + " 的登记默认值应与脚本一致");
        }
    }

    @Test
    void backendConstantsAndFrontendSwitchesAreRegistered() throws Exception {
        Map<String, Boolean> scripted = scriptedSwitches();
        for (List<String> constant : CONSTANTS) {
            String code = String.valueOf(readConstant(constant.get(0), constant.get(1)));
            assertTrue(
                    catalog.find(code).isPresent(),
                    "代码里按开关判定但目录没有登记：" + constant.get(0) + "." + constant.get(1));
            scripted.remove(code);
        }
        for (String code : FRONTEND_ONLY) {
            assertTrue(catalog.find(code).isPresent(), "前端按开关显隐但目录没有登记：" + code);
            scripted.remove(code);
        }
        // 剩下的是脚本落了行、却没有任何判定点的开关：要么补判定点，要么登记进上面两张表
        assertTrue(scripted.isEmpty(), "脚本落了行但没有任何判定点的开关：" + scripted.keySet());
    }

    @Test
    void everyRegisteredSwitchIsScriptedOrJudgedSomewhere() throws Exception {
        Map<String, Boolean> known = scriptedSwitches();
        for (List<String> constant : CONSTANTS) {
            known.put(String.valueOf(readConstant(constant.get(0), constant.get(1))), true);
        }
        for (String code : FRONTEND_ONLY) {
            assertTrue(known.containsKey(code), "前端显隐的开关必须由脚本落行：" + code);
        }
        for (FeatureDefinition definition : catalog.definitions()) {
            assertTrue(
                    known.containsKey(definition.code()),
                    "目录登记了既不落行、也没有判定点的开关：" + definition.code());
        }
    }

    /** 租户库脚本（含演示种子）里 INSERT INTO cfg_feature 的开关与取值；同一个开关出现多次时以较晚的脚本为准。 */
    private static Map<String, Boolean> scriptedSwitches() throws IOException {
        Map<String, Boolean> scripted = new LinkedHashMap<>();
        try (Stream<Path> files = Files.walk(MIGRATIONS)) {
            for (Path file :
                    files.filter(path -> path.toString().endsWith(".sql"))
                            .sorted(
                                    java.util.Comparator.comparing(
                                            path -> MIGRATIONS.relativize(path).toString()))
                            .toList()) {
                Matcher insert = INSERT.matcher(Files.readString(file));
                while (insert.find()) {
                    Matcher row = ROW.matcher(insert.group(1));
                    while (row.find()) {
                        scripted.put(row.group(1), "1".equals(row.group(2)));
                    }
                }
            }
        }
        return scripted;
    }

    private static Object readConstant(String className, String fieldName) throws Exception {
        Field field = Class.forName(className).getDeclaredField(fieldName);
        field.setAccessible(true);
        return field.get(null);
    }
}
