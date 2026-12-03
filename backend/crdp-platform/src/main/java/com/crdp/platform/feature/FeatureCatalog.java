package com.crdp.platform.feature;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * 本发行版随包登记的功能开关清单（RS-27：开关编码、说明、依赖、默认值统一登记，pages.md §11.1）。
 *
 * <p>新增开关 = 租户库 Flyway 脚本落行（或沿用「无行 = 关闭」）+ 在这里登记；{@code com.crdp.server.FeatureCatalogCoverageTest}
 * 核对种子、迁移脚本与各处开关常量都在目录里、默认值与脚本一致。 开关之间的依赖只登记文档写明的（OQ-162）。
 */
@Component
public class FeatureCatalog {

    private static final List<FeatureDefinition> FEATURES =
            List.of(
                    new FeatureDefinition(
                            "report",
                            "报告单与资料",
                            "报告单类型、上传、浏览、映射写入、手机上传；患者详情「报告单」页签",
                            "followup",
                            true,
                            List.of()),
                    new FeatureDefinition(
                            "wide_import", "宽表导入", "历史数据宽表或长表导入", "followup", true, List.of()),
                    new FeatureDefinition(
                            "node_follow_rate",
                            "节点随访率",
                            "首页与统计中的节点随访率口径",
                            "followup",
                            true,
                            List.of()),
                    new FeatureDefinition(
                            "scan_progress",
                            "补录进度",
                            "纸质资料电子化状态、补录进度与相关统计",
                            "followup",
                            false,
                            List.of()),
                    new FeatureDefinition(
                            "implant",
                            "植入记录",
                            "植入与电极、器械上下文条件显示、计划映射与切换",
                            "followup",
                            false,
                            List.of()),
                    new FeatureDefinition(
                            "eri_cycle",
                            "ERI 循环",
                            "接近 ERI 的循环随访与列表",
                            "followup",
                            false,
                            List.of("implant")),
                    new FeatureDefinition(
                            "compare_highlight",
                            "对比标红",
                            "与上一次记录对比并标红",
                            "followup",
                            true,
                            List.of()),
                    new FeatureDefinition(
                            "record_edit_submitted",
                            "修改已提交记录单独授权",
                            "修改已提交记录须另持 followup:record:edit-submitted",
                            "followup",
                            false,
                            List.of()),
                    new FeatureDefinition(
                            "param_trend",
                            "参数趋势",
                            "患者详情「参数趋势」页签与参数趋势接口",
                            "followup",
                            false,
                            List.of()),
                    new FeatureDefinition(
                            "record_sequence_no",
                            "随访序号",
                            "随访记录自动编号，补录后重排",
                            "followup",
                            false,
                            List.of()),
                    new FeatureDefinition(
                            "remote_monitor_record",
                            "远程监测记录",
                            "允许录入远程监测来源的随访记录",
                            "followup",
                            false,
                            List.of()),
                    new FeatureDefinition(
                            "report_inbox",
                            "待归档区",
                            "先扫描后标注，未选患者的报告单文件进入待归档区",
                            "followup",
                            false,
                            List.of()),
                    new FeatureDefinition(
                            "backfill_task_link",
                            "补录关联任务",
                            "补录记录与未完成的随访任务联动",
                            "followup",
                            false,
                            List.of()));

    /** 全部登记项（登记顺序）。 */
    public List<FeatureDefinition> definitions() {
        return FEATURES;
    }

    public Optional<FeatureDefinition> find(String code) {
        return FEATURES.stream().filter(def -> def.code().equals(code)).findFirst();
    }

    /** 依赖 {@code code} 的登记项（保持登记顺序）。 */
    public List<FeatureDefinition> dependentsOf(String code) {
        List<FeatureDefinition> dependents = new ArrayList<>();
        for (FeatureDefinition def : FEATURES) {
            if (def.dependsOn().contains(code)) {
                dependents.add(def);
            }
        }
        return dependents;
    }
}
