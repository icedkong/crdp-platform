package com.crdp.followup.research.app;

import com.crdp.followup.research.domain.ResearchProjectView;
import com.crdp.followup.research.domain.ResearchProtocol;
import com.crdp.followup.research.domain.ResearchProtocol.Draft;
import com.crdp.followup.research.domain.ResearchProtocol.FormRef;
import com.crdp.followup.research.domain.ResearchProtocol.NodeBinding;
import com.crdp.followup.research.infra.mapper.ResearchAccessMapper;
import com.crdp.followup.research.infra.mapper.ResearchProjectMapper;
import com.crdp.followup.research.infra.mapper.ResearchProtocolMapper;
import com.crdp.framework.audit.AuditEntry;
import com.crdp.framework.audit.AuditLogger;
import com.crdp.framework.web.ApiException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ResearchProtocolService {
    private final ResearchProtocolMapper protocols;
    private final ResearchAccessMapper access;
    private final ResearchProjectMapper projects;
    private final ObjectMapper json;
    private final AuditLogger audit;

    public ResearchProtocolService(
            ResearchProtocolMapper protocols,
            ResearchAccessMapper access,
            ResearchProjectMapper projects,
            ObjectMapper json,
            AuditLogger audit) {
        this.protocols = protocols;
        this.access = access;
        this.projects = projects;
        this.json = json;
        this.audit = audit;
    }

    @Transactional
    public ResearchAccessService.Page<ResearchProtocol> list(long project, int page, int size) {
        var session = ResearchAccessService.hospital();
        boolean drafts = canReadDrafts(requireMembership(session.userId(), project), session);
        var items =
                protocols
                        .list(project, drafts, ResearchAccessService.offset(page, size), size)
                        .stream()
                        .map(this::view)
                        .toList();
        long count = protocols.count(project, drafts);
        audit.append(
                AuditEntry.dataAccess("research", "BATCH_QUERY")
                        .objectType("rs_protocol")
                        .description("查询研究方案")
                        .recordCount(count)
                        .build());
        return new ResearchAccessService.Page<>(items, count, page, size);
    }

    public record DraftOptions(
            List<ResearchProtocolMapper.PlanOption> plans,
            List<ResearchProtocolMapper.NodeOption> nodes,
            List<ResearchProtocolMapper.FormOption> forms) {}

    public record Preview(
            ResearchProtocol protocol,
            ResearchProtocolMapper.PlanOption plan,
            List<ResearchProtocolMapper.NodeOption> nodes) {}

    @Transactional
    public DraftOptions draftOptions(long project) {
        requireLead(project);
        var options =
                new DraftOptions(
                        protocols.publishedPlans(),
                        protocols.publishedNodes(),
                        protocols.publishedForms());
        audit.append(
                AuditEntry.dataAccess("research", "BATCH_QUERY")
                        .objectType("rs_project")
                        .objectId(String.valueOf(project))
                        .description("查询研究方案配置选项")
                        .recordCount(
                                (long) options.plans().size()
                                        + options.nodes().size()
                                        + options.forms().size())
                        .build());
        return options;
    }

    @Transactional
    public Preview preview(long project, long id) {
        var session = ResearchAccessService.hospital();
        boolean drafts = canReadDrafts(requireMembership(session.userId(), project), session);
        var row = protocols.visible(project, id, drafts);
        if (row == null) throw missing();
        return new Preview(view(row), protocols.plan(row.planId()), protocols.nodes(row.planId()));
    }

    private ResearchProjectView requireMembership(long actor, long project) {
        var membership = access.detail(actor, project);
        if (membership == null) throw missing();
        return membership;
    }

    private static boolean canReadDrafts(
            ResearchProjectView membership, com.crdp.framework.security.SessionPrincipal session) {
        return membership.leadUserId().equals(session.userId().toString())
                && (session.permissionCodes().contains("research:protocol:edit")
                        || session.permissionCodes().contains("research:protocol:publish"));
    }

    @Transactional
    public ResearchProtocol create(long project, Draft draft) {
        requireLead(project);
        if (draft.baseVersion() != 0) throw invalid("新建草稿版本必须为 0");
        var baseline = draft.baseline();
        protocols.insert(
                project,
                draft.planId(),
                baseline.formCode(),
                baseline.formVersion(),
                encode(draft.nodes()));
        long id = projects.insertedId();
        return changed(project, id, "PROTOCOL_CREATE", "创建研究方案草稿");
    }

    @Transactional
    public ResearchProtocol save(long project, long id, Draft draft) {
        requireLead(project);
        editable(project, id, draft.baseVersion());
        var baseline = draft.baseline();
        protocols.save(
                project,
                id,
                draft.planId(),
                baseline.formCode(),
                baseline.formVersion(),
                encode(draft.nodes()));
        return changed(project, id, "PROTOCOL_SAVE", "保存研究方案草稿");
    }

    @Transactional
    public ResearchProtocol publish(long project, long id, int baseVersion) {
        requireLead(project);
        ResearchProtocol draft = view(editable(project, id, baseVersion));
        long plan = Long.parseLong(draft.planId());
        if (!"PUBLISHED".equals(protocols.planStatus(plan))) throw invalid("请选择已发布的计划版本");
        checkForm(draft.baseline(), "BASELINE");
        var expected = new HashSet<>(protocols.formNodes(plan));
        Set<FormRef> forms = new LinkedHashSet<>();
        for (var node : draft.nodes()) {
            if (!expected.remove(node.nodeId())) throw invalid("表单绑定包含重复节点或非本计划的采集节点");
            forms.add(node.form());
        }
        if (!expected.isEmpty()) throw invalid("采集节点缺少表单版本");
        for (var form : forms) checkForm(form, "FOLLOWUP");
        protocols.publish(project, id);
        return changed(project, id, "PROTOCOL_PUBLISH", "发布研究方案");
    }

    private void checkForm(FormRef form, String usage) {
        if (protocols.publishedForm(form.formCode(), form.formVersion(), usage) == null)
            throw invalid("表单用途或已发布版本无效");
    }

    private ResearchProtocolMapper.Row editable(long project, long id, int baseVersion) {
        var row = protocols.lock(project, id);
        if (row == null) throw missing();
        if (!"DRAFT".equals(row.status())) throw new ApiException(409, 40901, "已发布方案只读");
        if (row.version() != baseVersion)
            throw new ApiException(409, 40900, "方案版本已变更", Map.of("currentVersion", row.version()));
        return row;
    }

    private void requireLead(long project) {
        if (access.lockLedProject(ResearchAccessService.hospital().userId(), project) == null)
            throw missing();
    }

    private ResearchProtocol changed(long project, long id, String action, String message) {
        audit.append(
                AuditEntry.operation("research", action)
                        .objectType("rs_protocol")
                        .objectId(String.valueOf(id))
                        .description(message)
                        .build());
        return view(protocols.lock(project, id));
    }

    private ResearchProtocol view(ResearchProtocolMapper.Row row) {
        try {
            List<NodeBinding> nodes =
                    json.readValue(row.nodeForms(), new TypeReference<List<NodeBinding>>() {});
            return new ResearchProtocol(
                    String.valueOf(row.id()),
                    String.valueOf(row.projectId()),
                    String.valueOf(row.planId()),
                    new FormRef(row.baselineCode(), row.baselineVersion()),
                    nodes,
                    row.status(),
                    row.version());
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("研究方案节点读取失败", ex);
        }
    }

    private String encode(List<NodeBinding> nodes) {
        try {
            return json.writeValueAsString(nodes);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("研究方案节点序列化失败", ex);
        }
    }

    private static ApiException missing() {
        return new ApiException(404, 40400, "项目或方案不存在或不可访问");
    }

    private static ApiException invalid(String message) {
        return new ApiException(400, 40001, message);
    }
}
