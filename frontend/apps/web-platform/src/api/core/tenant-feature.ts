import type {
  TenantFeaturesView,
  TenantFeatureSwitch,
  TenantFeatureSwitchRequest,
} from '@crdp/api';

import { apiPath, requestClient } from '#/api/request';

/** 租户详情 · 功能开关页签（RS-27）：平台登记的全部开关 + 该租户的取值与可切换性。 */
export function listTenantFeatures(tenantId: number) {
  return requestClient.get<TenantFeaturesView>(
    apiPath(`/tenants/${tenantId}/features`),
  );
}

/**
 * 开通 / 关闭一个功能开关（RS-27）：所属模块未开通、依赖校验失败 40901；
 * 后端写租户库、递增该院用户权限版本并写 FEATURE_SWITCH 审计。
 */
export function switchTenantFeature(
  tenantId: number,
  featureCode: string,
  data: TenantFeatureSwitchRequest,
) {
  return requestClient.put<TenantFeatureSwitch>(
    apiPath(`/tenants/${tenantId}/features/${featureCode}`),
    data,
  );
}
