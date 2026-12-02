package com.crdp.followup.research.app;

import com.crdp.followup.research.domain.ResearchMemberView;
import com.crdp.followup.research.domain.ResearchProjectView;
import com.crdp.followup.research.infra.mapper.ResearchAccessMapper;
import com.crdp.followup.research.infra.mapper.ResearchProjectMapper;
import com.crdp.framework.audit.AuditEntry;
import com.crdp.framework.audit.AuditLogger;
import com.crdp.framework.audit.AuditResult;
import com.crdp.framework.security.CurrentSession;
import com.crdp.framework.security.PermissionVersionStore;
import com.crdp.framework.security.SessionPrincipal;
import com.crdp.framework.web.ApiException;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ResearchAccessService {
    private final ResearchAccessMapper access;
    private final ResearchProjectMapper projects;
    private final AuditLogger audit;
    private final PermissionVersionStore versions;

    public ResearchAccessService(
            ResearchAccessMapper access,
            ResearchProjectMapper projects,
            AuditLogger audit,
            PermissionVersionStore versions) {
        this.access = access;
        this.projects = projects;
        this.audit = audit;
        this.versions = versions;
    }

    public record Page<T>(List<T> items, long total, int pageNo, int pageSize) {}

    static SessionPrincipal hospital() {
        var session = CurrentSession.requireHospital();
        if (!session.hospital()) throw new ApiException(404, 40400, "项目不存在或不可访问");
        return session;
    }

    public static long offset(int page, int size) {
        if (page < 1 || size < 1 || size > 100) throw new ApiException(400, 40001, "分页参数无效");
        return (long) (page - 1) * size;
    }

    @Transactional
    public Page<ResearchProjectView> search(String keyword, int page, int size) {
        long actor = hospital().userId();
        String term = keyword.strip();
        var items = access.list(actor, term, offset(page, size), size);
        long total = access.count(actor, term);
        audit.append(
                AuditEntry.dataAccess("research", "BATCH_QUERY")
                        .objectType("rs_project")
                        .description("检索获授权的科研项目")
                        .recordCount(total)
                        .build());
        return new Page<>(items, total, page, size);
    }

    public ResearchProjectView detail(long project) {
        var result = access.detail(hospital().userId(), project);
        if (result == null) throw missing();
        return result;
    }

    private static ApiException missing() {
        return new ApiException(404, 40400, "项目不存在或不可访问");
    }

    @Transactional
    public Page<ResearchMemberView> members(long project, int page, int size) {
        long actor = hospital().userId();
        ResearchProjectView visible = access.detail(actor, project);
        if (visible == null || !visible.leadUserId().equals(String.valueOf(actor))) throw missing();
        var items = access.members(actor, project, offset(page, size), size);
        long total = access.memberCount(actor, project);
        audit.append(
                AuditEntry.dataAccess("research", "BATCH_QUERY")
                        .objectType("rs_project_member")
                        .objectId(String.valueOf(project))
                        .description("查询项目成员名册")
                        .recordCount(total)
                        .build());
        return new Page<>(items, total, page, size);
    }

    @Transactional
    public ResearchProjectView changeMember(
            long project, long user, int baseVersion, boolean adding) {
        var session = hospital();
        var current = access.lockLedProject(session.userId(), project);
        if (current == null) throw missing();
        if (user < 1) throw new ApiException(400, 40001, "用户编号无效");
        if (baseVersion < 1) throw new ApiException(400, 40001, "版本号无效");
        if (current.version() != baseVersion)
            throw new ApiException(
                    409, 40900, "项目成员已变更，请刷新后重试", Map.of("currentVersion", current.version()));
        if (user == session.userId()) throw new ApiException(409, 40901, "不能通过普通成员操作变更项目负责人");
        if (adding) {
            if (projects.lockEnabledUser(user) == null)
                throw new ApiException(400, 40001, "请选择本院启用的成员");
            try {
                access.add(project, user);
            } catch (DuplicateKeyException existing) {
                return current;
            }
        } else if (access.remove(project, user) == 0) {
            return current;
        }
        access.advanceVersion(project);
        audit.append(
                AuditEntry.operation(
                                "research", adding ? "PROJECT_MEMBER_ADD" : "PROJECT_MEMBER_REMOVE")
                        .objectType("rs_project")
                        .objectId(current.id())
                        .description(adding ? "添加项目成员" : "移除项目成员")
                        .afterJson("{\"userId\":\"" + user + "\"}")
                        .result(AuditResult.SUCCESS)
                        .build());
        versions.bump("HOSPITAL", session.tenantId(), user);
        return new ResearchProjectView(
                current.id(),
                current.code(),
                current.name(),
                current.leadUserId(),
                baseVersion + 1);
    }
}
