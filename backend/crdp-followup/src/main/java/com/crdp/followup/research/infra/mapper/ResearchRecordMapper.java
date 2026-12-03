package com.crdp.followup.research.infra.mapper;

import com.crdp.framework.datascope.IgnoreScope;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
@IgnoreScope(reason = "应用服务校验研究入组、当前项目成员及患者范围；记录和任务查询显式限定对应研究")
public interface ResearchRecordMapper {
    String RECORD =
            "SELECT id,task_id AS taskId,source,visit_date AS visitDate,form_code AS formCode,template_version AS formVersion,status,version,data,updated_at AS updatedAt,research_submit_digest AS submitDigest,(SELECT n.name FROM fu_plan_node n WHERE n.id=fu_record.research_node_id) AS nodeName FROM fu_record ";
    String TASK =
            "SELECT id,enrollment_id AS planEnrollmentId,node_id AS nodeId,occurrence,task_type AS taskType,form_code AS formCode,form_version AS formVersion,status,plan_date AS planDate,window_start AS windowStart,window_end AS windowEnd,record_id AS recordId,(SELECT n.name FROM fu_plan_node n WHERE n.id=fu_task.node_id) AS nodeName FROM fu_task ";
    String TASK_SCOPE = " WHERE research_enrollment_id=#{enrollment} ";
    String AVAILABLE = " AND status IN ('PENDING','IN_PROGRESS','OVERDUE','LOST_CANDIDATE') ";

    record Row(
            long id,
            Long taskId,
            String source,
            LocalDate visitDate,
            String formCode,
            int formVersion,
            String status,
            int version,
            String data,
            LocalDateTime updatedAt,
            String submitDigest,
            String nodeName) {}

    record Task(
            long id,
            long planEnrollmentId,
            long nodeId,
            int occurrence,
            String taskType,
            String formCode,
            Integer formVersion,
            String status,
            LocalDate planDate,
            LocalDate windowStart,
            LocalDate windowEnd,
            Long recordId,
            String nodeName) {}

    /** 患者概览的「最近研究活动」：访视日期与节点名。 */
    record Activity(LocalDate visitDate, String nodeName) {}

    @Select(
            """
            SELECT r.visit_date AS visitDate,(SELECT n.name FROM fu_plan_node n WHERE n.id=r.research_node_id) AS nodeName
            FROM fu_record r JOIN rs_enrollment e ON e.id=r.research_enrollment_id
            JOIN rs_project_member m ON m.project_id=e.project_id AND m.user_id=#{actor}
            WHERE e.patient_id=#{patient} AND r.status='SUBMITTED' AND r.deleted=0
            ORDER BY r.visit_date DESC,r.id DESC LIMIT 1
            """)
    Activity latestActivity(long patient, long actor);

    record PlanNode(
            long planEnrollmentId,
            long planId,
            long nodeId,
            String taskType,
            String ownerType,
            String formCode,
            Integer formVersion) {}

    @Select(TASK + TASK_SCOPE + " AND id=#{task} FOR UPDATE")
    Task task(long enrollment, long task);

    @Select(
            TASK
                    + TASK_SCOPE
                    + " AND node_id=#{node} AND task_type='FORM' AND occurrence>0 AND followup_seq=0 AND form_code=#{code} AND form_version=#{version} AND #{date} BETWEEN window_start AND window_end AND record_id IS NULL "
                    + AVAILABLE
                    + " ORDER BY plan_date,id")
    List<Task> candidates(long enrollment, long node, String code, int version, LocalDate date);

    @Select(TASK + TASK_SCOPE + " ORDER BY plan_date DESC,id DESC LIMIT #{size} OFFSET #{offset}")
    List<Task> tasks(long enrollment, long offset, int size);

    @Select("SELECT COUNT(*) FROM fu_task " + TASK_SCOPE)
    long taskCount(long enrollment);

    @Select(
            """
            SELECT e.id AS planEnrollmentId,e.plan_id AS planId,n.id AS nodeId,n.task_type AS taskType,
            n.owner_type AS ownerType, b.formCode,b.formVersion
            FROM rs_enrollment r JOIN rs_protocol p ON p.id=r.protocol_id AND p.project_id=r.project_id
            JOIN fu_enrollment e ON e.research_enrollment_id=r.id AND e.plan_id=p.plan_id
            JOIN fu_plan_node n ON n.plan_id=e.plan_id AND n.id=#{node} AND n.node_type='NODE'
            LEFT JOIN JSON_TABLE(p.node_forms,'$[*]' COLUMNS (
              nodeId BIGINT PATH '$.nodeId', formCode VARCHAR(64) PATH '$.form.formCode',
              formVersion INT PATH '$.form.formVersion'
            )) b ON b.nodeId=n.id
            WHERE r.id=#{enrollment} AND e.status='ACTIVE'
            """)
    PlanNode node(long enrollment, long node);

    @Select(
            "SELECT COALESCE(MIN(occurrence),0) FROM fu_task WHERE research_enrollment_id=#{enrollment} AND node_id=#{node} AND occurrence<0")
    int tempFloor(long enrollment, long node);

    @Select(
            RECORD
                    + " WHERE research_enrollment_id=#{enrollment} AND id=#{id} AND deleted=0 FOR UPDATE")
    Row record(long enrollment, long id);

    @Select(
            RECORD
                    + " WHERE research_enrollment_id=#{enrollment} AND task_id=#{task} AND deleted=0 FOR UPDATE")
    Row taskRecord(long enrollment, long task);

    @Select(
            RECORD
                    + " WHERE research_enrollment_id=#{enrollment} AND deleted=0 ORDER BY id DESC LIMIT #{size} OFFSET #{offset}")
    List<Row> history(long enrollment, long offset, int size);

    @Select(
            "SELECT COUNT(*) FROM fu_record WHERE research_enrollment_id=#{enrollment} AND deleted=0")
    long recordCount(long enrollment);

    @Select(
            RECORD
                    + " WHERE research_project_id=#{project} AND patient_id=#{patient} AND form_code=#{code} AND deleted=0 AND status='SUBMITTED' AND id<>#{id} AND (visit_date<#{date} OR (visit_date=#{date} AND id<#{id})) ORDER BY visit_date DESC,id DESC LIMIT 1")
    Row previous(long project, long patient, String code, long id, LocalDate date);

    @Insert(
            """
            INSERT INTO fu_record(patient_id,task_id,source,visit_date,form_code,template_version,status,version,data,created_by,
              research_enrollment_id,research_project_id,research_node_id)
            VALUES(#{patient},#{task},#{source},#{date},#{code},#{version},'DRAFT',0,JSON_OBJECT(),#{actor},#{enrollment},#{project},#{node})
            """)
    void create(
            long patient,
            Long task,
            String source,
            LocalDate date,
            String code,
            int version,
            long actor,
            long enrollment,
            long project,
            long node);

    @Update(
            "UPDATE fu_task SET record_id=#{record},status=IF(status='PENDING','IN_PROGRESS',status),lock_version=lock_version+1 WHERE id=#{task} AND research_enrollment_id=#{enrollment} AND record_id IS NULL")
    int link(long enrollment, long task, long record);

    @Update(
            "UPDATE fu_record SET data=#{data},version=version+1,updated_by=#{actor} WHERE id=#{id} AND research_enrollment_id=#{enrollment} AND status='DRAFT' AND deleted=0")
    void draft(long enrollment, long id, String data, long actor);

    @Update(
            """
            UPDATE fu_record SET data=#{data},visit_date=#{date},status='SUBMITTED',version=version+1,
              first_submitted_at=CURRENT_TIMESTAMP(3),updated_by=#{actor},research_submit_digest=#{digest}
            WHERE id=#{id} AND research_enrollment_id=#{enrollment} AND status='DRAFT' AND deleted=0
            """)
    void submit(long enrollment, long id, String data, LocalDate date, long actor, String digest);

    @Update(
            "UPDATE fu_task SET status='COMPLETED',complete_kind=#{kind},completed_at=CURRENT_TIMESTAMP(3),completed_by=#{actor},lock_version=lock_version+1 WHERE id=#{task} AND research_enrollment_id=#{enrollment} AND record_id=#{record} "
                    + AVAILABLE)
    int complete(long enrollment, long task, long record, long actor, String kind);

    @Update(
            """
            UPDATE fu_enrollment SET last_visit_date=CASE WHEN last_visit_date IS NULL OR last_visit_date<#{date} THEN #{date} ELSE last_visit_date END
            WHERE research_enrollment_id=#{enrollment} AND status='ACTIVE'
            """)
    void recordVisit(long enrollment, LocalDate date);
}
