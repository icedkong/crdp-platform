package com.crdp.followup.research.app;

import com.crdp.followup.research.infra.mapper.ResearchBaselineMapper;
import com.crdp.followup.research.infra.mapper.ResearchEnrollmentMapper;
import com.crdp.framework.datascope.DataScope;
import com.crdp.framework.datascope.IgnoreScope;
import org.springframework.stereotype.Component;

@Component
public class ResearchBaselineGateway {
    private final ResearchBaselineMapper baseline;
    private final ResearchEnrollmentMapper enrollments;

    public ResearchBaselineGateway(
            ResearchBaselineMapper baseline, ResearchEnrollmentMapper enrollments) {
        this.baseline = baseline;
        this.enrollments = enrollments;
    }

    @DataScope(resource = "patient")
    public boolean visible(long patient) {
        return enrollments.scopedPatientStatus(patient) != null;
    }

    @IgnoreScope(reason = "只取与已授权患者匹配的方案元数据，成员关系在返回表单前校验")
    public ResearchBaselineMapper.Context context(long id, long patient, long actor) {
        var context = baseline.context(id, patient);
        return context != null && enrollments.member(context.projectId(), actor) != null
                ? context
                : null;
    }

    @IgnoreScope(reason = "调用方已校验患者范围及项目成员，按已验证的入组读取分节")
    public java.util.List<ResearchBaselineMapper.Section> sections(long id) {
        return baseline.sections(id);
    }

    @IgnoreScope(reason = "调用方已校验患者范围及项目成员，按已验证的入组读取锁定状态")
    public ResearchBaselineMapper.Lock lockState(long id) {
        return baseline.lockState(id);
    }

    @IgnoreScope(reason = "调用方已校验患者范围及项目成员，锁定已验证的入组，串行化基线写入")
    public String lockEnrollment(long id) {
        return baseline.lockEnrollment(id);
    }
}
