package com.crdp.followup.notice.infra.mapper;

import com.crdp.framework.datascope.IgnoreScope;
import java.time.LocalDate;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

@Mapper
@IgnoreScope(reason = "后台事件只按真实任务加载目标，投递与读取由研究成员和患者实时数据范围交集约束")
public interface ResearchNoticeMapper {
    String ACTIVE =
            " AND e.status='ACTIVE' AND t.status IN ('PENDING','IN_PROGRESS','OVERDUE','LOST_CANDIDATE') ";
    String CURRENT_EVENT =
            """
        AND (#{eventType}<>'TASK_OVERDUE' OR t.status='OVERDUE')
        AND (#{eventType}<>'TASK_OPENED' OR t.status<>'OVERDUE')
        """;
    String WORK =
            """
        FROM rs_notice_task_access a JOIN fu_task t ON t.id=a.task_id
        JOIN rs_enrollment e ON e.id=a.enrollment_id JOIN fu_plan_node n ON n.id=t.node_id
        WHERE a.user_id=#{actor} AND a.project_id=#{project}
        """
                    + ACTIVE;

    record Source(
            long patientId,
            Long ownerId,
            Long wardId,
            String nodeName,
            LocalDate windowStart,
            LocalDate windowEnd) {}

    record Task(
            String taskId,
            String enrollmentId,
            String patientId,
            String nodeName,
            String taskType,
            String status,
            LocalDate planDate,
            LocalDate windowStart,
            LocalDate windowEnd) {}

    @Select(
            """
        SELECT p.id AS patientId,t.assignee_id AS ownerId,p.ward_id AS wardId,n.name AS nodeName,
            t.window_start AS windowStart,t.window_end AS windowEnd
        FROM fu_task t JOIN rs_enrollment e ON e.id=t.research_enrollment_id AND e.project_id=t.research_project_id
        JOIN pt_patient p ON p.id=e.patient_id AND p.id=t.patient_id AND p.deleted=0
        JOIN fu_plan_node n ON n.id=t.node_id
        WHERE t.id=#{task}
        """
                    + ACTIVE
                    + CURRENT_EVENT)
    Source source(long task, String eventType);

    @Select(
            """
        SELECT a.user_id FROM rs_notice_task_access a JOIN rs_enrollment e ON e.id=a.enrollment_id
        JOIN fu_task t ON t.id=a.task_id WHERE a.task_id=#{task} AND a.user_id=#{user}
        """
                    + ACTIVE
                    + CURRENT_EVENT
                    + " FOR SHARE")
    Long deliveryUser(long task, long user, String eventType);

    @Select(
            """
        SELECT a.task_id AS taskId,a.enrollment_id AS enrollmentId,a.patient_id AS patientId,
            n.name AS nodeName,t.task_type AS taskType,t.status,t.plan_date AS planDate,t.window_start AS windowStart,t.window_end AS windowEnd
        FROM rs_notice_task_access a JOIN fu_task t ON t.id=a.task_id
        JOIN fu_plan_node n ON n.id=t.node_id
        WHERE a.user_id=#{actor} AND a.task_id=#{task}
        """)
    Task detail(long task, long actor);

    @Select("SELECT COUNT(*) " + WORK)
    long count(long project, long actor);

    @Select(
            """
        SELECT a.task_id AS taskId,a.enrollment_id AS enrollmentId,a.patient_id AS patientId,
            n.name AS nodeName,t.task_type AS taskType,t.status,t.plan_date AS planDate,t.window_start AS windowStart,t.window_end AS windowEnd
        """
                    + WORK
                    + " ORDER BY t.window_end,t.id LIMIT #{size} OFFSET #{offset}")
    List<Task> work(long project, long actor, long offset, int size);
}
