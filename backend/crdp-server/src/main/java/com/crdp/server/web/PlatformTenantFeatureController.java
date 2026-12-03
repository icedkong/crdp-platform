package com.crdp.server.web;

import com.crdp.framework.security.RequiresPermission;
import com.crdp.framework.web.ApiResponse;
import com.crdp.server.platform.TenantFeatureService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 平台端租户功能开关 API（RS-27，pages.md §11.1）：租户详情 · 功能开关页签。读与写都是 platform:tenant:edit（与
 * 模块级配置一致）；依赖校验、所属模块未开通返回 40901 带说明；每次变更写 FEATURE_SWITCH 审计。
 */
@Tag(name = "平台端租户功能开关")
@RestController
@RequestMapping("/api/platform/tenants/{tenantId}/features")
public class PlatformTenantFeatureController {

    private final TenantFeatureService featureService;

    public PlatformTenantFeatureController(TenantFeatureService featureService) {
        this.featureService = featureService;
    }

    @Operation(
            summary =
                    "租户功能开关（RS-27）：平台登记的全部开关 + 该租户的当前值、所属模块开通状态与可切换性" + "（依赖未满足、被依赖方开启、模块未开通时不可切换）")
    @GetMapping
    @RequiresPermission("platform:tenant:edit")
    public ApiResponse<TenantFeatureService.TenantFeaturesView> features(
            @PathVariable long tenantId) {
        return ApiResponse.ok(featureService.featuresOf(tenantId));
    }

    @Operation(
            summary =
                    "开通 / 关闭一个功能开关（RS-27）：{enabled, reason?}；所属模块未开通、依赖校验失败 40901；"
                            + "写租户库 cfg_feature、递增该院用户权限版本、写 FEATURE_SWITCH 审计")
    @PutMapping("/{featureCode}")
    @RequiresPermission("platform:tenant:edit")
    public ApiResponse<TenantFeatureService.FeatureSwitchView> switchOf(
            @PathVariable long tenantId,
            @PathVariable String featureCode,
            @RequestBody TenantFeatureService.SwitchRequest request) {
        return ApiResponse.ok(featureService.switchOf(tenantId, featureCode, request));
    }
}
