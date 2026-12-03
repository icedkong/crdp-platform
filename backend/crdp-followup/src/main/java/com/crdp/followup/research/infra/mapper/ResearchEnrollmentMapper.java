package com.crdp.followup.research.infra.mapper;

import com.crdp.followup.research.domain.ResearchEnrollmentView;
import com.crdp.framework.datascope.DataScope;
import com.crdp.framework.datascope.IgnoreScope;
import java.time.LocalDate;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface ResearchEnrollmentMapper {
    String FIELDS =
            "SELECT e.id,e.project_id AS projectId,e.patient_id AS patientId,e.protocol_id AS protocolId,e.status,e.version,p.name AS projectName ";
    String HISTORY =
            " FROM rs_enrollment e JOIN rs_project p ON p.id=e.project_id JOIN rs_project_member m ON m.project_id=e.project_id AND m.user_id=#{actor} WHERE e.patient_id=#{patient} ";
    String HISTORY_SCOPE = "已校验该患者数据范围；在 SQL 内仅取当前用户所属项目的该患者入组";

    record Candidate(
            String projectId,
            String projectName,
            String protocolId,
            String planName,
            int planVersion) {}

    @IgnoreScope(reason = HISTORY_SCOPE)
    @Select(
            """
        SELECT p.id AS projectId,p.name AS projectName,v.id AS protocolId,f.name AS planName,f.version AS planVersion
        FROM rs_project_member m JOIN rs_project p ON p.id=m.project_id
        JOIN rs_protocol v ON v.project_id=p.id AND v.status='PUBLISHED'
        JOIN fu_plan f ON f.id=v.plan_id AND f.status='PUBLISHED'
        WHERE m.user_id=#{actor} AND NOT EXISTS (
          SELECT 1 FROM rs_enrollment e WHERE e.project_id=p.id AND e.active_patient=#{patient})
        ORDER BY p.name,p.id,v.id DESC
        """)
    List<Candidate> candidates(long patient, long actor);

    @DataScope(resource = "patient")
    @Select(
            "SELECT p.followup_status FROM pt_patient p WHERE p.id=#{patient} AND p.deleted=0 FOR SHARE")
    String scopedPatientStatus(long patient);

    @DataScope(resource = "patient")
    @Select(
            "SELECT p.followup_status FROM pt_patient p WHERE p.id=#{patient} AND p.deleted=0 FOR UPDATE")
    String lockScopedPatientStatus(long patient);

    @IgnoreScope(reason = "校验并锁定本项目当前操作者的成员关系，撤权与入组写操作串行")
    @Select(
            "SELECT user_id FROM rs_project_member WHERE project_id=#{project} AND user_id=#{actor} FOR SHARE")
    Long member(long project, long actor);

    record Plan(long planId, String planCode, String status) {}

    @IgnoreScope(reason = "已校验项目成员关系，仅按项目和方案读取固定的计划版本")
    @Select(
            "SELECT p.id AS planId,p.code AS planCode,p.status FROM rs_protocol v JOIN fu_plan p ON p.id=v.plan_id WHERE v.project_id=#{project} AND v.id=#{protocol} AND v.status='PUBLISHED' FOR SHARE")
    Plan plan(long project, long protocol);

    @Insert(
            "INSERT INTO rs_enrollment(project_id,patient_id,protocol_id,created_by) VALUES(#{project},#{patient},#{protocol},#{actor})")
    void insert(long project, long patient, long protocol, long actor);

    @Insert(
            "INSERT INTO fu_enrollment(patient_id,plan_id,plan_code,start_date,created_by,research_enrollment_id) VALUES(#{patient},#{plan},#{code},#{start},#{actor},#{enrollment})")
    void attach(long patient, long plan, String code, LocalDate start, long actor, long enrollment);

    @IgnoreScope(reason = HISTORY_SCOPE)
    @Select(FIELDS + HISTORY + " ORDER BY e.id DESC LIMIT #{size} OFFSET #{offset}")
    List<ResearchEnrollmentView> history(long patient, long actor, long offset, int size);

    @IgnoreScope(reason = HISTORY_SCOPE)
    @Select("SELECT COUNT(*)" + HISTORY)
    long count(long patient, long actor);

    /** 平台端关闭模块的影响评估（RS-16a）：全院在组人数，只计数、不读取患者数据。 */
    @IgnoreScope(reason = "平台端关闭模块的影响评估：只统计在组人数，不读取患者数据")
    @Select("SELECT COUNT(*) FROM rs_enrollment WHERE status = 'ACTIVE'")
    long countActive();

    @IgnoreScope(reason = "先验证项目成员；锁定本项目入组以解析患者，患者范围通过后方可返回或退出")
    @Select(
            FIELDS
                    + " FROM rs_enrollment e JOIN rs_project p ON p.id=e.project_id WHERE e.project_id=#{project} AND e.id=#{id} FOR UPDATE OF e")
    ResearchEnrollmentView lock(long project, long id);

    @IgnoreScope(reason = "退出已同时验证患者、项目、研究入组；仅锁定该次入组的活动计划")
    @Select(
            "SELECT id FROM fu_enrollment WHERE research_enrollment_id=#{id} AND status IN ('ACTIVE','PAUSED') ORDER BY id FOR UPDATE")
    List<Long> activePlans(long id);

    @Update(
            "UPDATE fu_enrollment SET status='REMOVED',remove_reason='退出研究',next_plan_date=NULL,next_open_date=NULL WHERE research_enrollment_id=#{id} AND status IN ('ACTIVE','PAUSED')")
    void endPlans(long id);

    @Update(
            "UPDATE rs_enrollment SET status='EXITED',version=version+1,exited_at=CURRENT_TIMESTAMP(3),exited_by=#{actor} WHERE id=#{id} AND project_id=#{project} AND status='ACTIVE'")
    void exit(long project, long id, long actor);
}
