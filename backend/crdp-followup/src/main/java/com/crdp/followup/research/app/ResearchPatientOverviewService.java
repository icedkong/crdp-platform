package com.crdp.followup.research.app;

import com.crdp.followup.research.infra.mapper.ResearchEnrollmentMapper;
import com.crdp.followup.research.infra.mapper.ResearchRecordMapper;
import com.crdp.framework.security.CurrentSession;
import com.crdp.framework.security.SessionPrincipal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 患者概览里的研究信息（RS-REQ-02）：项目标签与最近研究活动只从获授权入组计算——即当前用户是项目成员且患者在本人数据范围内的入组。
 *
 * <p>研究模块未开通、当前用户没有研究入组查看权限，或患者没有获授权的入组时返回空集合与 null；普通随访的摘要、计数与时间轴不包含任何研究数据，
 * 因此不能从概览推断患者的参与情况。患者范围由调用方（患者概览）先行校验，这里只按成员关系收窄。
 */
@Service
public class ResearchPatientOverviewService {
    private static final String VIEW_PERMISSION = "research:enrollment:view";

    private final ResearchEnrollmentMapper enrollments;
    private final ResearchRecordMapper records;

    public ResearchPatientOverviewService(
            ResearchEnrollmentMapper enrollments, ResearchRecordMapper records) {
        this.enrollments = enrollments;
        this.records = records;
    }

    /** 项目标签：同一项目多次入组只列一次，状态取最近一次入组。 */
    public record ProjectTag(String projectId, String projectName, String status) {}

    /** 概览的研究信息：projects 为项目标签，latest 为最近一条已提交研究记录（没有时为 null）。 */
    public record Overview(List<ProjectTag> projects, ResearchRecordMapper.Activity latest) {
        static final Overview EMPTY = new Overview(List.of(), null);
    }

    @Transactional
    public Overview overview(long patient) {
        SessionPrincipal session = CurrentSession.requireHospital();
        if (!session.hospital()
                || !session.openedModules().containsAll(List.of("research", "followup"))
                || !session.permissionCodes().contains(VIEW_PERMISSION)) return Overview.EMPTY;
        long actor = session.userId();
        Map<String, ProjectTag> projects = new LinkedHashMap<>();
        for (var row : enrollments.history(patient, actor, 0, 100)) {
            // 入组按 id 倒序：先出现的是最近一次，同一项目只保留它
            projects.putIfAbsent(
                    row.projectId(),
                    new ProjectTag(row.projectId(), row.projectName(), row.status()));
        }
        if (projects.isEmpty()) return Overview.EMPTY;
        return new Overview(List.copyOf(projects.values()), records.latestActivity(patient, actor));
    }
}
