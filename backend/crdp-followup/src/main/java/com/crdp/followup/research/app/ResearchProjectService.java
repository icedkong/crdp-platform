package com.crdp.followup.research.app;

import com.crdp.followup.research.domain.ResearchProjectView;
import com.crdp.followup.research.infra.mapper.ResearchProjectMapper;
import com.crdp.framework.audit.AuditEntry;
import com.crdp.framework.audit.AuditLogger;
import com.crdp.framework.audit.AuditResult;
import com.crdp.framework.security.CurrentSession;
import com.crdp.framework.web.ApiException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ResearchProjectService {
    private final ResearchProjectMapper mapper;
    private final AuditLogger audit;

    public ResearchProjectService(ResearchProjectMapper mapper, AuditLogger audit) {
        this.mapper = mapper;
        this.audit = audit;
    }

    @Transactional
    public ResearchProjectView create(String code, String name, long leadUserId) {
        var session = CurrentSession.requireHospital();
        if (!session.hospital() || !session.roles().contains("TENANT_ADMIN")) {
            throw new ApiException(403, 40300, "仅租户管理员可新建项目");
        }
        if (mapper.lockEnabledUser(leadUserId) == null) {
            throw new ApiException(400, 40001, "请选择本院启用的负责人");
        }
        try {
            mapper.insertProject(code.strip(), name.strip(), session.userId());
        } catch (DuplicateKeyException ex) {
            throw new ApiException(409, 40902, "项目编码已使用");
        }
        long id = mapper.insertedId();
        mapper.insertLead(id, leadUserId);
        audit.append(
                AuditEntry.operation("research", "PROJECT_CREATE")
                        .objectType("rs_project")
                        .objectId(String.valueOf(id))
                        .description("创建项目并指定首位负责人")
                        .afterJson("{\"leadUserId\":\"" + leadUserId + "\"}")
                        .result(AuditResult.SUCCESS)
                        .build());
        return new ResearchProjectView(
                String.valueOf(id), code.strip(), name.strip(), String.valueOf(leadUserId), 1);
    }
}
