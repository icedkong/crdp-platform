package com.crdp.followup.research.infra.mapper;

import com.crdp.framework.datascope.IgnoreScope;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface ResearchProtocolMapper {
    String COLUMNS =
            "SELECT id,project_id AS projectId,plan_id AS planId,baseline_code AS baselineCode,baseline_version AS baselineVersion,node_forms AS nodeForms,status,version FROM rs_protocol ";
    String VISIBLE = " WHERE project_id=#{project} AND (#{drafts} OR status='PUBLISHED') ";
    String PROJECT_SCOPE = "服务层先按当前会话校验项目成员，再按该项目查询方案元数据，不读取患者资料";

    record Row(
            long id,
            long projectId,
            long planId,
            String baselineCode,
            int baselineVersion,
            String nodeForms,
            String status,
            int version) {}

    @IgnoreScope(reason = PROJECT_SCOPE)
    @Select(COLUMNS + VISIBLE + " ORDER BY id DESC LIMIT #{size} OFFSET #{offset}")
    List<Row> list(long project, boolean drafts, long offset, int size);

    @IgnoreScope(reason = PROJECT_SCOPE)
    @Select("SELECT COUNT(*) FROM rs_protocol " + VISIBLE)
    long count(long project, boolean drafts);

    @IgnoreScope(reason = PROJECT_SCOPE)
    @Select(COLUMNS + VISIBLE + " AND id=#{id}")
    Row visible(long project, long id, boolean drafts);

    record PlanOption(String id, String code, String name, int version, String status) {}

    record NodeOption(String id, String planId, String name, String groupName, String taskType) {}

    record FormOption(String formCode, int formVersion, String name, String usage) {}

    @Select(
            "SELECT id,code,name,version,status FROM fu_plan WHERE status='PUBLISHED' ORDER BY name,version DESC,id")
    List<PlanOption> publishedPlans();

    @Select("SELECT id,code,name,version,status FROM fu_plan WHERE id=#{id}")
    PlanOption plan(long id);

    String NODES =
            """
        SELECT n.id,n.plan_id AS planId,n.name,p.name AS groupName,n.task_type AS taskType
        FROM fu_plan_node n JOIN fu_plan f ON f.id=n.plan_id
        LEFT JOIN fu_plan_node p ON p.id=n.parent_id AND p.plan_id=n.plan_id
        WHERE n.node_type='NODE'
        """;

    String NODE_ORDER = " ORDER BY n.plan_id,p.sort_no,p.id,n.sort_no,n.id";

    @Select(NODES + " AND f.status='PUBLISHED'" + NODE_ORDER)
    List<NodeOption> publishedNodes();

    @Select(NODES + " AND n.plan_id=#{plan}" + NODE_ORDER)
    List<NodeOption> nodes(long plan);

    @Select(
            """
        SELECT f.code AS formCode,v.version AS formVersion,f.name,f.usage_type AS `usage`
        FROM fe_form_version v JOIN fe_form f ON f.code=v.form_code
        WHERE f.status='ENABLED' AND f.usage_type IN ('BASELINE','FOLLOWUP')
        ORDER BY f.name,f.code,v.version DESC
        """)
    List<FormOption> publishedForms();

    @IgnoreScope(reason = "已锁定本项目负责人关系，只锁定属于该项目的目标方案")
    @Select(COLUMNS + " WHERE project_id=#{project} AND id=#{id} FOR UPDATE")
    Row lock(long project, long id);

    @Insert(
            "INSERT INTO rs_protocol(project_id,plan_id,baseline_code,baseline_version,node_forms) VALUES(#{project},#{plan},#{code},#{formVersion},#{nodes})")
    void insert(long project, long plan, String code, int formVersion, String nodes);

    @Update(
            "UPDATE rs_protocol SET plan_id=#{plan},baseline_code=#{code},baseline_version=#{formVersion},node_forms=#{nodes},version=version+1 WHERE project_id=#{project} AND id=#{id} AND status='DRAFT'")
    void save(long project, long id, long plan, String code, int formVersion, String nodes);

    @Update(
            "UPDATE rs_protocol SET status='PUBLISHED',version=version+1 WHERE project_id=#{project} AND id=#{id} AND status='DRAFT'")
    void publish(long project, long id);

    @Select("SELECT status FROM fu_plan WHERE id=#{plan} FOR SHARE")
    String planStatus(long plan);

    @Select(
            "SELECT id FROM fu_plan_node WHERE plan_id=#{plan} AND node_type='NODE' AND task_type='FORM' ORDER BY id")
    List<String> formNodes(long plan);

    @Select(
            "SELECT v.id FROM fe_form_version v JOIN fe_form f ON f.code=v.form_code WHERE v.form_code=#{code} AND v.version=#{version} AND f.usage_type=#{usage} AND f.status='ENABLED' FOR SHARE")
    Long publishedForm(String code, int version, String usage);
}
