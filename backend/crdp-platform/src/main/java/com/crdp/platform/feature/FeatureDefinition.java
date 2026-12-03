package com.crdp.platform.feature;

import java.util.List;

/**
 * 功能开关的平台登记项（RS-27，pages.md §11.1）。开关值存各租户库 {@code cfg_feature}（没有行 = 关闭），由平台端在 「租户详情 · 功能开关」按租户开通
 * / 关闭（ADR 0010：租户管理员不能改）。
 *
 * @param code 开关编码（{@code cfg_feature.feature_code}）
 * @param name 界面名称
 * @param description 说明（取自对应需求）
 * @param moduleCode 所属模块（{@code plt_module.code}）；模块在该租户未开通时开关不可修改
 * @param defaultEnabled 平台登记的默认值 = 全新租户库的取值（种子与迁移脚本），新增租户库测试会核对
 * @param dependsOn 依赖的开关编码，开启本开关前须全部已开启
 */
public record FeatureDefinition(
        String code,
        String name,
        String description,
        String moduleCode,
        boolean defaultEnabled,
        List<String> dependsOn) {

    public FeatureDefinition {
        dependsOn = dependsOn == null ? List.of() : List.copyOf(dependsOn);
    }
}
