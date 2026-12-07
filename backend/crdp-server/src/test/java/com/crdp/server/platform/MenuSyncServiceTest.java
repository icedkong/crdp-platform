package com.crdp.server.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.crdp.framework.audit.AuditEvent;
import com.crdp.framework.audit.AuditLogger;
import com.crdp.framework.security.PermissionVersionStore;
import com.crdp.platform.infra.mapper.PlatformMapper;
import com.crdp.platform.menu.MenuManifest;
import com.crdp.platform.menu.MenuRow;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * E05-T06 / PLT-PERM-011：菜单清单同步——清单与库内 MANIFEST 行比对差异（新增 / 变更只看结构字段 / 下线只看
 * 启用行），确认后应用；平台端改过的标题、图标、排序不被覆盖；CUSTOM 行不参与。
 */
@ExtendWith(MockitoExtension.class)
class MenuSyncServiceTest {

    @Mock private PlatformMapper platformMapper;
    @Mock private PermissionVersionStore permissionVersions;
    @Mock private AuditLogger audit;
    @Mock private ResourceChangeRecorder resourceChanges;

    private MenuSyncService service;

    /** 与种子 V100 同构的随访菜单行（followup / HOSPITAL）。 */
    private static MenuRow manifestRow(
            long id,
            long parentId,
            String type,
            String title,
            String routeName,
            String path,
            String component,
            String permCode,
            int sortNo,
            String status) {
        MenuRow row = new MenuRow();
        row.setId(id);
        row.setParentId(parentId);
        row.setSide("HOSPITAL");
        row.setType(type);
        row.setModuleCode("followup");
        row.setTitle(title);
        row.setRouteName(routeName);
        row.setPath(path);
        row.setComponent(component);
        row.setPermCode(permCode);
        row.setIcon(null);
        row.setSortNo(sortNo);
        row.setHidden(0);
        row.setStatus(status);
        row.setSource("MANIFEST");
        return row;
    }

    private static List<MenuRow> seedRows() {
        return List.of(
                manifestRow(
                        20L,
                        0L,
                        "DIR",
                        "随访",
                        "Followup",
                        "/followup",
                        "LAYOUT",
                        null,
                        20,
                        "ENABLED"),
                manifestRow(
                        21L,
                        20L,
                        "MENU",
                        "患者档案",
                        "FollowupPatient",
                        "/followup/patient",
                        "followup/patient/index",
                        "followup:patient:view",
                        10,
                        "ENABLED"),
                // E15-T02（平台库种子 V106）：提升为一级菜单（parent 0）并改标题「我的任务」
                manifestRow(
                        22L,
                        0L,
                        "MENU",
                        "我的任务",
                        "FollowupTask",
                        "/followup/task",
                        "followup/task/index",
                        "followup:task:view",
                        20,
                        "ENABLED"),
                // E15-T02 随访录入隐藏路由（平台库种子 V106 菜单 223）：挂在 22 下，perm_code 为
                // NULL（followup:task:view 已由菜单 22 持有，uk_plt_menu_perm 全库唯一）
                manifestRow(
                        223L,
                        22L,
                        "MENU",
                        "随访录入",
                        "FollowupRecordForm",
                        "/followup/record/:recordId",
                        "followup/record/form",
                        null,
                        30,
                        "ENABLED"),
                manifestRow(
                        23L,
                        20L,
                        "MENU",
                        "报告单",
                        "FollowupReport",
                        "/followup/report",
                        "followup/report/index",
                        "followup:report:view",
                        30,
                        "ENABLED"),
                manifestRow(
                        211L,
                        21L,
                        "BUTTON",
                        "查看明文",
                        null,
                        null,
                        null,
                        "followup:patient:plain",
                        10,
                        "ENABLED"),
                manifestRow(
                        212L,
                        21L,
                        "BUTTON",
                        "导出患者",
                        null,
                        null,
                        null,
                        "followup:patient:export",
                        20,
                        "ENABLED"),
                // E21-T01 编辑植入记录按钮（平台库 V69 同构）：患者档案菜单下的 followup 按钮
                manifestRow(
                        228L,
                        21L,
                        "BUTTON",
                        "编辑植入记录",
                        null,
                        null,
                        null,
                        "followup:implant:edit",
                        50,
                        "ENABLED"),
                // E13-T01 新建患者（隐藏路由，平台库 V37 同构）：患者档案菜单下的 followup 菜单项
                manifestRow(
                        213L,
                        21L,
                        "MENU",
                        "新建患者",
                        "FollowupPatientNew",
                        "/followup/patient/new",
                        "followup/patient/new",
                        "followup:patient:create",
                        30,
                        "ENABLED"),
                // E18-T06 导入向导隐藏路由（平台库 V58 同构）：患者档案菜单下的 followup 菜单项
                manifestRow(
                        353L,
                        21L,
                        "MENU",
                        "导入向导",
                        "FollowupPatientImport",
                        "/followup/patient/import",
                        "followup/patient/import",
                        "followup:patient:import",
                        35,
                        "ENABLED"),
                // E13-T03 编辑患者资料按钮（平台库 V38 同构）：患者档案菜单下的 followup 按钮
                manifestRow(
                        214L,
                        21L,
                        "BUTTON",
                        "编辑患者资料",
                        null,
                        null,
                        null,
                        "followup:patient:edit",
                        40,
                        "ENABLED"),
                // E13-T05 患者详情隐藏路由（平台库 V39 同构）：perm_code 为 NULL
                // （followup:patient:view 已由菜单 21 持有，uk_plt_menu_perm 全库唯一）
                manifestRow(
                        215L,
                        21L,
                        "MENU",
                        "患者详情",
                        "FollowupPatientDetail",
                        "/followup/patient/:id",
                        "followup/patient/detail",
                        null,
                        20,
                        "ENABLED"),
                // E14-T01 随访计划菜单 / 计划详情隐藏路由 / 三个操作按钮（平台库 V42 同构）
                manifestRow(
                        24L,
                        20L,
                        "MENU",
                        "随访计划",
                        "FollowupPlan",
                        "/followup/plan",
                        "followup/plan/index",
                        "followup:plan:view",
                        15,
                        "ENABLED"),
                manifestRow(
                        25L,
                        24L,
                        "MENU",
                        "计划详情",
                        "FollowupPlanDetail",
                        "/followup/plan/:planId",
                        "followup/plan/detail",
                        null,
                        20,
                        "ENABLED"),
                manifestRow(
                        219L,
                        24L,
                        "BUTTON",
                        "编辑计划",
                        null,
                        null,
                        null,
                        "followup:plan:edit",
                        10,
                        "ENABLED"),
                manifestRow(
                        220L,
                        24L,
                        "BUTTON",
                        "发布计划",
                        null,
                        null,
                        null,
                        "followup:plan:publish",
                        20,
                        "ENABLED"),
                manifestRow(
                        221L,
                        24L,
                        "BUTTON",
                        "计划入组",
                        null,
                        null,
                        null,
                        "followup:plan:enroll",
                        30,
                        "ENABLED"),
                // E25-T01 录入随访记录按钮：挂在随访任务（22）下（平台库 V43 同构）
                manifestRow(
                        222L,
                        22L,
                        "BUTTON",
                        "录入随访记录",
                        null,
                        null,
                        null,
                        "followup:record:edit",
                        10,
                        "ENABLED"),
                // E21-T11 修改已提交 / 删除随访记录按钮：随访任务（22）下（平台库 V72 同构，敏感）
                manifestRow(
                        229L,
                        22L,
                        "BUTTON",
                        "修改已提交记录",
                        null,
                        null,
                        null,
                        "followup:record:edit-submitted",
                        20,
                        "ENABLED"),
                manifestRow(
                        230L,
                        22L,
                        "BUTTON",
                        "删除随访记录",
                        null,
                        null,
                        null,
                        "followup:record:delete",
                        30,
                        "ENABLED"),
                // E13-T07 批量指定责任医生按钮与批量入组隐藏路由（平台库 V44 同构）：
                // 患者档案（21）下；批量入组 perm_code 为 NULL（操作权限沿用按钮 221 plan:enroll）
                manifestRow(
                        224L,
                        21L,
                        "BUTTON",
                        "批量指定责任医生",
                        null,
                        null,
                        null,
                        "followup:task:assign",
                        40,
                        "ENABLED"),
                manifestRow(
                        225L,
                        21L,
                        "MENU",
                        "批量入组",
                        "FollowupPatientBatchEnroll",
                        "/followup/patient/batch-enroll",
                        "followup/patient/batch-enroll",
                        null,
                        60,
                        "ENABLED"),
                // E09-T04 通知设置：followup 菜单挂在 base 的系统设置目录（30）下，
                // 父项经 findMenuIdByRouteName 跨模块解析（MenuSyncService.resolveParentLater 回落）
                manifestRow(
                        36L,
                        30L,
                        "MENU",
                        "通知设置",
                        "FollowupNotice",
                        "/system/notice",
                        "followup/notice/index",
                        "followup:notice:config",
                        45,
                        "ENABLED"),
                // E11-T01 字段字典：followup 菜单挂在 base 的系统设置目录（30）下（平台库 V35 同构）
                manifestRow(
                        37L,
                        30L,
                        "MENU",
                        "字段字典",
                        "FollowupField",
                        "/system/field",
                        "followup/field/index",
                        "followup:field:edit",
                        50,
                        "ENABLED"),
                // RS-28 新建字段按钮：挂在字段字典（37）下（平台库 V125 同构；敏感权限，不进授权范围模板）
                manifestRow(
                        235L,
                        37L,
                        "BUTTON",
                        "新建字段",
                        null,
                        null,
                        null,
                        "followup:field:create",
                        10,
                        "ENABLED"),
                // E16-T01 报告单设置：followup 菜单挂在 base 的系统设置目录（30）下（平台库 V53 同构）
                manifestRow(
                        39L,
                        30L,
                        "MENU",
                        "报告单设置",
                        "FollowupReportConfig",
                        "/system/report-config",
                        "followup/report/config",
                        "followup:scan:config",
                        55,
                        "ENABLED"),
                // E17-T01 对比规则（平台库 V57 同构）：followup 菜单挂在 base 的系统设置目录（30）下
                manifestRow(
                        40L,
                        30L,
                        "MENU",
                        "对比规则",
                        "FollowupAbnormalRule",
                        "/system/abnormal-rule",
                        "followup/rule/index",
                        "followup:abnormal:config",
                        56,
                        "ENABLED"),
                // E10-T01 上传按钮（followup:scan:upload，OQ-12）：报告单菜单下的非敏感 followup 项
                manifestRow(
                        231L,
                        23L,
                        "BUTTON",
                        "上传文件",
                        null,
                        null,
                        null,
                        "followup:scan:upload",
                        10,
                        "ENABLED"),
                // E10-T05 下载按钮（followup:scan:download，敏感权限 V34）：报告单菜单下的
                // 敏感 followup 项（清单只登记菜单结构，授权范围与角色授予都不预置）
                manifestRow(
                        232L,
                        23L,
                        "BUTTON",
                        "下载文件",
                        null,
                        null,
                        null,
                        "followup:scan:download",
                        20,
                        "ENABLED"),
                // E16-T09 删除报告单按钮（followup:scan:delete，平台库 V55 同构）：
                // 报告单菜单下的非敏感 followup 项（普通权限，进授权范围模板）
                manifestRow(
                        233L,
                        23L,
                        "BUTTON",
                        "删除报告单",
                        null,
                        null,
                        null,
                        "followup:scan:delete",
                        30,
                        "ENABLED"),
                // E13-T08 转病区按钮（平台库 V40 同构）：患者档案菜单下的 followup 按钮
                manifestRow(
                        216L,
                        21L,
                        "BUTTON",
                        "转病区",
                        null,
                        null,
                        null,
                        "followup:patient:transfer",
                        30,
                        "ENABLED"),
                // E13-T08 病区管理（平台库 V40 同构）：followup 菜单挂在 base 的系统设置目录（30）下
                manifestRow(
                        38L,
                        30L,
                        "MENU",
                        "病区管理",
                        "HospitalWard",
                        "/system/ward",
                        "system/ward/index",
                        "followup:ward:edit",
                        33,
                        "ENABLED"),
                // E13-T09 审批患者导出按钮（平台库 V41 同构）：租户普通用户导出由租户管理员审批
                manifestRow(
                        218L,
                        21L,
                        "BUTTON",
                        "审批患者导出",
                        null,
                        null,
                        null,
                        "followup:patient:export:approve",
                        25,
                        "ENABLED"),
                // E13-T09 删除患者按钮（平台库 V41 同构，敏感权限）：软删除（C 规格权限表原有码，A 按 OQ-17 同名新增）
                manifestRow(
                        217L,
                        21L,
                        "BUTTON",
                        "删除患者",
                        null,
                        null,
                        null,
                        "followup:patient:delete",
                        50,
                        "ENABLED"),
                // E13-T02 锁定/解锁基线按钮与基线分节编辑隐藏路由（平台库 V48 同构）：
                // 患者档案（21）下；基线分节编辑 perm_code 为 NULL（沿用患者档案菜单 21 的授予）
                manifestRow(
                        226L,
                        21L,
                        "BUTTON",
                        "锁定/解锁基线",
                        null,
                        null,
                        null,
                        "followup:patient:lock",
                        45,
                        "ENABLED"),
                manifestRow(
                        227L,
                        21L,
                        "MENU",
                        "基线分节编辑",
                        "FollowupBaselineEdit",
                        "/followup/patient/:id/baseline/edit",
                        "followup/patient/baseline-edit",
                        null,
                        25,
                        "ENABLED"),
                // E19-T02 首页统计卡片按钮（平台库 V59 同构）：挂 base 模块的首页菜单（10）下，
                // 父项按路由名解析（HospitalDashboard → 10）
                manifestRow(
                        234L,
                        10L,
                        "BUTTON",
                        "首页统计卡片",
                        null,
                        null,
                        null,
                        "followup:dashboard:view",
                        10,
                        "ENABLED"),
                // E19-T06 首页卡片配置（平台库 V60 同构）：挂 base 的系统设置目录（30）下
                manifestRow(
                        41L,
                        30L,
                        "MENU",
                        "首页卡片配置",
                        "FollowupDashboardLayout",
                        "/system/dashboard-layout",
                        "followup/dashboard/layout",
                        "followup:dashboard:config",
                        57,
                        "ENABLED"),
                // E19-T07 统计页（平台库 V61 同构）：随访目录（20）下，perm_code 为
                // NULL（followup:dashboard:view 已由按钮 234 持有，uk_plt_menu_perm 全库唯一）
                manifestRow(
                        42L,
                        20L,
                        "MENU",
                        "统计",
                        "FollowupStats",
                        "/followup/stats",
                        "followup/stats/index",
                        null,
                        40,
                        "ENABLED"),
                // E21-T16 待归档区（平台库 V74 同构）：随访目录下的 followup 菜单；perm_code 新设
                // followup:inbox:view（uk_plt_menu_perm 全库唯一，不能与 23 复用 followup:report:view）；
                // 放清单末位，既有用例按位置索引取的行（remove(6) 212 / set(5) 211）不动
                manifestRow(
                        354L,
                        20L,
                        "MENU",
                        "待归档区",
                        "FollowupReportInbox",
                        "/followup/report-inbox",
                        "followup/report-inbox/index",
                        "followup:inbox:view",
                        35,
                        "ENABLED"),
                // OQR-04 更正敏感身份信息按钮（平台库 V113 同构）：患者档案（21）下的敏感按钮；
                // 同样放在末尾，不打乱上面按位置索引取行的用例
                manifestRow(
                        9501L,
                        21L,
                        "BUTTON",
                        "更正敏感身份信息",
                        null,
                        null,
                        null,
                        "followup:patient:correct",
                        45,
                        "ENABLED"));
    }

    /**
     * 科研项目模块的库内行（平台库 V114～V123 同构）：{id, 父 id, 类型, 标题, 路由名, 路径, 组件, 权限码, 排序}。
     * 按钮挂在科研项目（9600）下，基线的两个按钮挂在研究基线（9609）下。
     */
    private static List<MenuRow> researchRows() {
        return java.util.stream.Stream.of(
                        new String[] {
                            "9600",
                            "0",
                            "MENU",
                            "科研项目",
                            "ResearchProjects",
                            "/research/projects",
                            "research/projects/index",
                            "research:project:view",
                            "45",
                        },
                        new String[] {
                            "9601",
                            "9600",
                            "BUTTON",
                            "新建项目",
                            null,
                            null,
                            null,
                            "research:project:create",
                            "10",
                        },
                        new String[] {
                            "9602",
                            "9600",
                            "BUTTON",
                            "维护项目成员",
                            null,
                            null,
                            null,
                            "research:member:manage",
                            "20",
                        },
                        new String[] {
                            "9603",
                            "9600",
                            "BUTTON",
                            "查看研究方案",
                            null,
                            null,
                            null,
                            "research:protocol:view",
                            "30",
                        },
                        new String[] {
                            "9604",
                            "9600",
                            "BUTTON",
                            "编辑研究方案",
                            null,
                            null,
                            null,
                            "research:protocol:edit",
                            "40",
                        },
                        new String[] {
                            "9605",
                            "9600",
                            "BUTTON",
                            "发布研究方案",
                            null,
                            null,
                            null,
                            "research:protocol:publish",
                            "50",
                        },
                        new String[] {
                            "9606",
                            "9600",
                            "BUTTON",
                            "查看研究入组",
                            null,
                            null,
                            null,
                            "research:enrollment:view",
                            "60",
                        },
                        new String[] {
                            "9607",
                            "9600",
                            "BUTTON",
                            "研究入组",
                            null,
                            null,
                            null,
                            "research:enrollment:create",
                            "70",
                        },
                        new String[] {
                            "9608",
                            "9600",
                            "BUTTON",
                            "退出研究",
                            null,
                            null,
                            null,
                            "research:enrollment:exit",
                            "80",
                        },
                        new String[] {
                            "9609",
                            "9600",
                            "MENU",
                            "研究基线",
                            "ResearchBaselineEdit",
                            "/research/patients/:id/enrollments/:enrollmentId/baseline",
                            "followup/patient/baseline-edit",
                            "research:baseline:view",
                            "90",
                        },
                        new String[] {
                            "9610",
                            "9609",
                            "BUTTON",
                            "编辑研究基线",
                            null,
                            null,
                            null,
                            "research:baseline:edit",
                            "10",
                        },
                        new String[] {
                            "9611",
                            "9609",
                            "BUTTON",
                            "锁定或解锁研究基线",
                            null,
                            null,
                            null,
                            "research:baseline:lock",
                            "20",
                        },
                        new String[] {
                            "9612",
                            "9600",
                            "MENU",
                            "查看研究随访记录",
                            "ResearchRecordForm",
                            "/research/patients/:id/enrollments/:enrollmentId/records/:recordId",
                            "research/record/index",
                            "research:record:view",
                            "100",
                        },
                        new String[] {
                            "9613",
                            "9600",
                            "BUTTON",
                            "录入研究随访记录",
                            null,
                            null,
                            null,
                            "research:record:edit",
                            "110",
                        },
                        new String[] {
                            "9614",
                            "9600",
                            "BUTTON",
                            "新增研究临时任务",
                            null,
                            null,
                            null,
                            "research:task:create",
                            "120",
                        },
                        new String[] {
                            "9615",
                            "9600",
                            "BUTTON",
                            "查看研究报告",
                            null,
                            null,
                            null,
                            "research:report:view",
                            "130",
                        },
                        new String[] {
                            "9616",
                            "9600",
                            "BUTTON",
                            "归档研究报告",
                            null,
                            null,
                            null,
                            "research:report:upload",
                            "140",
                        },
                        new String[] {
                            "9617",
                            "9600",
                            "BUTTON",
                            "映射研究报告",
                            null,
                            null,
                            null,
                            "research:report:map",
                            "150",
                        },
                        new String[] {
                            "9618",
                            "9600",
                            "BUTTON",
                            "导入研究记录",
                            null,
                            null,
                            null,
                            "research:import:manage",
                            "160",
                        },
                        new String[] {
                            "9619",
                            "9600",
                            "BUTTON",
                            "查看研究联系记录",
                            null,
                            null,
                            null,
                            "research:contact:view",
                            "170",
                        },
                        new String[] {
                            "9620",
                            "9600",
                            "BUTTON",
                            "维护研究联系记录",
                            null,
                            null,
                            null,
                            "research:contact:edit",
                            "180",
                        },
                        new String[] {
                            "9621",
                            "9600",
                            "BUTTON",
                            "查看研究统计",
                            null,
                            null,
                            null,
                            "research:stats:view",
                            "190",
                        },
                        new String[] {
                            "9622",
                            "9600",
                            "BUTTON",
                            "导出研究统计",
                            null,
                            null,
                            null,
                            "research:stats:export",
                            "200",
                        },
                        new String[] {
                            "9623",
                            "9600",
                            "BUTTON",
                            "审批研究导出",
                            null,
                            null,
                            null,
                            "research:export:approve",
                            "210",
                        })
                .map(MenuSyncServiceTest::researchRow)
                .toList();
    }

    private static MenuRow researchRow(String[] fields) {
        MenuRow row =
                manifestRow(
                        Long.parseLong(fields[0]),
                        Long.parseLong(fields[1]),
                        fields[2],
                        fields[3],
                        fields[4],
                        fields[5],
                        fields[6],
                        fields[7],
                        Integer.parseInt(fields[8]),
                        "ENABLED");
        row.setModuleCode("research");
        return row;
    }

    @BeforeEach
    void setUp() {
        service =
                new MenuSyncService(
                        new MenuManifest(),
                        platformMapper,
                        permissionVersions,
                        audit,
                        resourceChanges);
        lenient()
                .when(platformMapper.listManifestMenus("followup", "HOSPITAL"))
                .thenReturn(seedRows());
        // 科研项目模块也在清单里（RS-03 起），库内行与种子同构时该模块不产生差异
        lenient()
                .when(platformMapper.listManifestMenus("research", "HOSPITAL"))
                .thenReturn(researchRows());
        lenient()
                .when(platformMapper.findMenuIdByRouteName("HOSPITAL", "Followup"))
                .thenReturn(20L);
        // E19-T02 首页统计卡片（234）父项 = base 模块首页菜单（10），按路由名解析
        lenient()
                .when(platformMapper.findMenuIdByRouteName("HOSPITAL", "HospitalDashboard"))
                .thenReturn(10L);
        lenient()
                .when(platformMapper.findMenuIdByRouteName("HOSPITAL", "FollowupPatient"))
                .thenReturn(21L);
        lenient()
                .when(platformMapper.findMenuIdByRouteName("HOSPITAL", "FollowupReport"))
                .thenReturn(23L);
        lenient()
                .when(platformMapper.findMenuIdByRouteName("HOSPITAL", "HospitalSystem"))
                .thenReturn(30L);
    }

    @Test
    void noDiffWhenLibraryMatchesManifest() {
        MenuSyncService.DiffResult diff = service.diff();
        assertTrue(diff.empty(), () -> String.valueOf(diff.items()));
    }

    @Test
    void changedDetectedOnlyForStructuralFields() {
        // 平台端只改了标题（患者档案 → 患者）与排序：不算变更（同步不覆盖平台端维护值）
        List<MenuRow> edited = new java.util.ArrayList<>(seedRows());
        edited.set(
                1,
                manifestRow(
                        21L,
                        20L,
                        "MENU",
                        "患者",
                        "FollowupPatient",
                        "/followup/patient",
                        "followup/patient/index",
                        "followup:patient:view",
                        99,
                        "ENABLED"));
        when(platformMapper.listManifestMenus("followup", "HOSPITAL")).thenReturn(edited);

        assertTrue(service.diff().empty(), "标题 / 排序差异不算结构变更");

        // 组件路径变了（模块发版换了视图）：结构变更
        edited.set(
                1,
                manifestRow(
                        21L,
                        20L,
                        "MENU",
                        "患者档案",
                        "FollowupPatient",
                        "/followup/patient",
                        "followup/patient/v2",
                        "followup:patient:view",
                        10,
                        "ENABLED"));
        MenuSyncService.DiffResult diff = service.diff();
        assertEquals(1, diff.items().size());
        assertEquals("CHANGED", diff.items().get(0).action());
        assertEquals("FollowupPatient", diff.items().get(0).key());
    }

    @Test
    void addedDetectedForMissingAndDisabledRows() {
        List<MenuRow> missing = new java.util.ArrayList<>(seedRows());
        missing.remove(6); // 导出患者按钮不在库内（E15-T02 起 223 插队，212 顺移到 6）
        // 查看明文按钮被平台停用：清单又包含 → 按新增（复活）报告
        missing.set(
                5,
                manifestRow(
                        211L,
                        21L,
                        "BUTTON",
                        "查看明文",
                        null,
                        null,
                        null,
                        "followup:patient:plain",
                        10,
                        "DISABLED"));
        when(platformMapper.listManifestMenus("followup", "HOSPITAL")).thenReturn(missing);

        MenuSyncService.DiffResult diff = service.diff();
        assertEquals(2, diff.items().size());
        assertTrue(diff.items().stream().allMatch(item -> "ADDED".equals(item.action())));
        assertTrue(
                diff.items().stream()
                        .anyMatch(item -> "followup:patient:export".equals(item.key())),
                "库内缺的按钮按新增报告");
        assertTrue(
                diff.items().stream()
                        .anyMatch(
                                item ->
                                        "followup:patient:plain".equals(item.key())
                                                && item.current() != null),
                "停用的清单行带库内现值（复活原行，避免权限码唯一键冲突）");
    }

    @Test
    void offlineDetectedForEnabledManifestRowsNotInManifest() {
        // 库内多出一条已启用的 MANIFEST 行（旧版本菜单，新清单已不含）→ 下线；CUSTOM 行不参与（查询按 source 过滤）
        List<MenuRow> extra = new java.util.ArrayList<>(seedRows());
        extra.add(
                manifestRow(
                        24L,
                        20L,
                        "MENU",
                        "旧版随访日历",
                        "FollowupCalendar",
                        "/followup/calendar",
                        "followup/calendar/index",
                        "followup:calendar:view",
                        40,
                        "ENABLED"));
        when(platformMapper.listManifestMenus("followup", "HOSPITAL")).thenReturn(extra);

        MenuSyncService.DiffResult diff = service.diff();
        assertEquals(1, diff.items().size());
        assertEquals("OFFLINE", diff.items().get(0).action());
        assertEquals("FollowupCalendar", diff.items().get(0).key());
    }

    @Test
    void applyInsertsChangesAndDisablesAndAudits() {
        List<MenuRow> rows = new java.util.ArrayList<>(seedRows());
        rows.remove(6); // 导出患者：ADDED（E15-T02 起 223 插队，212 顺移到 6）
        rows.set(
                1,
                manifestRow(
                        21L,
                        20L,
                        "MENU",
                        "患者档案",
                        "FollowupPatient",
                        "/followup/patient",
                        "followup/patient/v2",
                        "followup:patient:view",
                        10,
                        "ENABLED")); // CHANGED
        rows.add(
                manifestRow(
                        24L,
                        20L,
                        "MENU",
                        "旧版随访日历",
                        "FollowupCalendar",
                        "/followup/calendar",
                        "followup/calendar/index",
                        "followup:calendar:view",
                        40,
                        "ENABLED")); // OFFLINE
        when(platformMapper.listManifestMenus("followup", "HOSPITAL")).thenReturn(rows);
        when(platformMapper.findMenu(21L))
                .thenReturn(
                        manifestRow(
                                21L,
                                20L,
                                "MENU",
                                "患者档案",
                                "FollowupPatient",
                                "/followup/patient",
                                "followup/patient/index",
                                "followup:patient:view",
                                10,
                                "ENABLED"));
        when(platformMapper.findMenu(24L))
                .thenReturn(
                        manifestRow(
                                24L,
                                20L,
                                "MENU",
                                "旧版随访日历",
                                "FollowupCalendar",
                                "/followup/calendar",
                                "followup/calendar/index",
                                "followup:calendar:view",
                                40,
                                "ENABLED"));

        MenuSyncService.ApplyResult result = service.apply();

        assertEquals(1, result.added());
        assertEquals(1, result.changed());
        assertEquals(1, result.offline());
        ArgumentCaptor<MenuRow> inserted = ArgumentCaptor.forClass(MenuRow.class);
        verify(platformMapper).insertMenu(inserted.capture());
        assertEquals("followup:patient:export", inserted.getValue().getPermCode());
        assertEquals(21L, inserted.getValue().getParentId(), "按钮挂在清单上级（患者档案）下");
        ArgumentCaptor<MenuRow> updated = ArgumentCaptor.forClass(MenuRow.class);
        verify(platformMapper, org.mockito.Mockito.times(2)).updateMenu(updated.capture());
        assertTrue(
                updated.getAllValues().stream()
                        .anyMatch(
                                row ->
                                        "followup/patient/index".equals(row.getComponent())
                                                && row.getId() == 21L),
                "结构变更以清单为准改回路由字段（库内 v2 → 清单 index）");
        assertTrue(
                updated.getAllValues().stream()
                        .anyMatch(row -> "DISABLED".equals(row.getStatus()) && row.getId() == 24L),
                "下线置停用（软下线，可再启用）");
        ArgumentCaptor<AuditEvent> event = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audit).record(event.capture());
        assertEquals("MENU_SYNC", event.getValue().eventType());
    }

    @Test
    void applyOnEmptyDiffWritesNothing() {
        MenuSyncService.ApplyResult result = service.apply();

        assertEquals(0, result.added() + result.changed() + result.offline());
        verify(platformMapper, never()).insertMenu(any());
        verify(platformMapper, never()).updateMenu(any());
        verify(audit, never()).record(any());
        verify(resourceChanges, never()).record(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void applyWritesResourceChangeLogPerDiffItem() {
        List<MenuRow> rows = new java.util.ArrayList<>(seedRows());
        rows.remove(6); // ADDED：导出患者
        rows.set(
                1,
                manifestRow(
                        21L,
                        20L,
                        "MENU",
                        "患者档案",
                        "FollowupPatient",
                        "/followup/patient",
                        "followup/patient/v2",
                        "followup:patient:view",
                        10,
                        "ENABLED")); // CHANGED
        rows.add(
                manifestRow(
                        24L,
                        20L,
                        "MENU",
                        "旧版随访日历",
                        "FollowupCalendar",
                        "/followup/calendar",
                        "followup/calendar/index",
                        "followup:calendar:view",
                        40,
                        "ENABLED")); // OFFLINE
        when(platformMapper.listManifestMenus("followup", "HOSPITAL")).thenReturn(rows);
        when(platformMapper.findMenu(21L))
                .thenReturn(
                        manifestRow(
                                21L,
                                20L,
                                "MENU",
                                "患者档案",
                                "FollowupPatient",
                                "/followup/patient",
                                "followup/patient/index",
                                "followup:patient:view",
                                10,
                                "ENABLED"));
        when(platformMapper.findMenu(24L))
                .thenReturn(
                        manifestRow(
                                24L,
                                20L,
                                "MENU",
                                "旧版随访日历",
                                "FollowupCalendar",
                                "/followup/calendar",
                                "followup/calendar/index",
                                "followup:calendar:view",
                                40,
                                "ENABLED"));
        when(platformMapper.insertMenu(any()))
                .thenAnswer(
                        invocation -> {
                            MenuRow inserted = invocation.getArgument(0);
                            inserted.setId(500L);
                            return 1;
                        });

        service.apply();

        // 新增 → CREATE / SYNC（name 取清单标题，标识取清单 key）
        verify(resourceChanges)
                .record(
                        eq("MENU"),
                        eq(500L),
                        eq("导出患者"),
                        eq("followup:patient:export"),
                        eq("CREATE"),
                        eq("SYNC"),
                        argThat(detail -> detail.contains("清单同步新增")));
        // 变更 → UPDATE / SYNC
        verify(resourceChanges)
                .record(
                        eq("MENU"),
                        eq(21L),
                        eq("患者档案"),
                        eq("FollowupPatient"),
                        eq("UPDATE"),
                        eq("SYNC"),
                        argThat(detail -> detail.contains("清单同步变更结构字段")));
        // 下线 → OFFLINE / SYNC
        verify(resourceChanges)
                .record(
                        eq("MENU"),
                        eq(24L),
                        eq("旧版随访日历"),
                        eq("FollowupCalendar"),
                        eq("OFFLINE"),
                        eq("SYNC"),
                        argThat(detail -> detail.contains("清单同步下线")));
    }
}
