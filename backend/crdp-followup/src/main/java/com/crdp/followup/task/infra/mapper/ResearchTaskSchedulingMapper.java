package com.crdp.followup.task.infra.mapper;

import com.crdp.followup.plan.domain.PlanDateCalculator.NodeSchedule;
import com.crdp.framework.datascope.IgnoreScope;
import java.time.LocalDate;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
@IgnoreScope(reason = "逐院调度及已授权入组的任务初始化，按研究入组锁定排期，不返回患者数据")
public interface ResearchTaskSchedulingMapper {
    String ACTIVE =
            """
            FROM rs_enrollment r JOIN fu_enrollment e ON e.research_enrollment_id=r.id AND e.patient_id=r.patient_id
            JOIN rs_protocol v ON v.id=r.protocol_id AND v.project_id=r.project_id AND v.plan_id=e.plan_id
            JOIN pt_patient p ON p.id=r.patient_id JOIN fu_plan f ON f.id=e.plan_id
            WHERE r.status='ACTIVE' AND e.status='ACTIVE' AND p.deleted=0
              AND p.followup_status NOT IN ('DEAD','TERMINATED','LOST')
              AND f.status IN ('PUBLISHED','DISABLED') AND v.status='PUBLISHED'
            """;

    @Select("SELECT e.id " + ACTIVE + " ORDER BY e.id")
    List<Long> candidates();

    record Enrollment(
            long id,
            long researchId,
            long projectId,
            long patientId,
            long planId,
            String mode,
            LocalDate startDate,
            LocalDate enrolledOn,
            LocalDate lastVisitDate,
            String forms) {}

    @Select(
            """
            SELECT e.id,r.id AS researchId,r.project_id AS projectId,e.patient_id AS patientId,e.plan_id AS planId,
                   e.mode,e.start_date AS startDate,DATE(e.created_at) AS enrolledOn,e.last_visit_date AS lastVisitDate,v.node_forms AS forms
            """
                    + ACTIVE
                    + " AND e.id=#{id} FOR UPDATE OF r,e")
    Enrollment lock(long id);

    @Select(
            """
            SELECT node_id AS nodeId,occurrence,plan_date AS planDate FROM fu_task
            WHERE enrollment_id=#{id} AND research_enrollment_id IS NOT NULL AND followup_seq=0 AND occurrence>0
            ORDER BY node_id,occurrence
            """)
    List<FollowupTaskMapper.TaskOccurrenceRow> occurrences(long id);

    String UNSTARTED =
            """
             AND research_enrollment_id IS NOT NULL AND status IN ('PENDING','OVERDUE') AND followup_seq=0
             AND create_type IN ('NORMAL','BACKFILL')
             AND NOT EXISTS(SELECT 1 FROM fu_contact_log c WHERE c.task_id=fu_task.id)
             AND NOT EXISTS(SELECT 1 FROM rs_contact_log c WHERE c.task_id=fu_task.id AND c.deleted=0)
             AND NOT EXISTS(SELECT 1 FROM fu_record r WHERE r.task_id=fu_task.id AND r.deleted=0)
            """;

    @Select(
            "SELECT id,node_id AS nodeId,occurrence,create_type AS createType FROM fu_task WHERE enrollment_id=#{id} "
                    + UNSTARTED)
    List<FollowupTaskMapper.UnstartedTaskRow> unstarted(long id);

    @Delete("DELETE FROM fu_task WHERE id=#{id} " + UNSTARTED)
    int withdraw(long id);

    @Update(
            """
            UPDATE fu_task SET plan_date=#{dates.planDate},remind_start=#{dates.remindStart},
              window_start=#{dates.windowStart},window_end=#{dates.windowEnd},open_date=#{dates.openDate},
              status=IF(status='OVERDUE' AND #{dates.windowEnd}>=#{day},'PENDING',status),lock_version=lock_version+1
            WHERE id=#{id}
            """
                    + UNSTARTED)
    int reschedule(long id, NodeSchedule dates, LocalDate day);

    @Select(
            """
        SELECT id FROM fu_task
        WHERE enrollment_id=#{enrollment} AND research_enrollment_id IS NOT NULL
          AND status IN ('PENDING','IN_PROGRESS') AND create_type IN ('NORMAL','TEMP')
          AND task_type='FORM' AND window_end < #{day}
        ORDER BY id FOR UPDATE
        """)
    List<Long> overdueCandidates(long enrollment, LocalDate day);

    @Update(
            "UPDATE fu_task SET status='OVERDUE',lock_version=lock_version+1 WHERE id=#{task} AND status IN ('PENDING','IN_PROGRESS')")
    int markOverdue(long task);

    @Update(
            """
            UPDATE fu_enrollment SET start_date=#{start},next_plan_date=#{nextPlan},next_open_date=#{nextOpen}
            WHERE id=#{id} AND research_enrollment_id IS NOT NULL
            """)
    void dates(long id, LocalDate start, LocalDate nextPlan, LocalDate nextOpen);
}
