package com.crdp.followup.research.infra.mapper;

import com.crdp.framework.datascope.IgnoreScope;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
@IgnoreScope(reason = "应用层核验项目成员、作业创建者和每个有效行的患者范围；查询仅通过已校验作业主键")
public interface ResearchImportMapper {
    record Job(String id, String status, int version, LocalDateTime createdAt) {}

    record Row(
            int rowNo,
            Long patientId,
            Long enrollmentId,
            Long nodeId,
            LocalDate visitDate,
            String answers,
            String issue,
            Long recordId) {}

    @Insert(
            "INSERT INTO rs_import_job(project_id,created_by,status) VALUES(#{project},#{actor},'READY')")
    void create(long project, long actor);

    @Select(
            "SELECT id,status,version,created_at AS createdAt FROM rs_import_job WHERE id=#{id} AND project_id=#{project} AND created_by=#{actor} FOR UPDATE")
    Job lock(long project, long id, long actor);

    @Select(
            "SELECT id,status,version,created_at AS createdAt FROM rs_import_job WHERE project_id=#{project} AND created_by=#{actor}"
                    + " ORDER BY id DESC LIMIT #{size} OFFSET #{offset}")
    List<Job> list(long project, long actor, long offset, int size);

    @Select(
            "SELECT COUNT(*) FROM rs_import_job WHERE project_id=#{project} AND created_by=#{actor}")
    long count(long project, long actor);

    @Select(
            "SELECT row_no AS rowNo,patient_id AS patientId,enrollment_id AS enrollmentId,node_id AS nodeId,visit_date AS visitDate,answers,issue,record_id AS recordId FROM rs_import_row WHERE job_id=#{job} ORDER BY enrollment_id,row_no")
    List<Row> rows(long job);

    @Insert(
            "INSERT INTO rs_import_row(job_id,row_no,patient_id,enrollment_id,node_id,visit_date,answers,issue) VALUES(#{job},#{row.rowNo},#{row.patientId},#{row.enrollmentId},#{row.nodeId},#{row.visitDate},#{row.answers},#{row.issue})")
    void insert(long job, Row row);

    @Delete("DELETE FROM rs_import_row WHERE job_id=#{job} AND record_id IS NULL")
    void clear(long job);

    @Update("UPDATE rs_import_job SET status=#{status},version=version+1 WHERE id=#{job}")
    void state(long job, String status);

    @Update(
            "UPDATE rs_import_row SET record_id=#{record},answers=NULL WHERE job_id=#{job} AND row_no=#{row} AND record_id IS NULL")
    void link(long job, int row, long record);

    @Update(
            """
            UPDATE fu_record r SET deleted=1,delete_reason='撤回本次研究导入',deleted_by=#{actor},
               deleted_at=CURRENT_TIMESTAMP(3),version=version+1
            WHERE r.id=#{record} AND r.research_enrollment_id=#{enrollment} AND r.research_project_id=#{project}
              AND r.source='BACKFILL' AND r.task_id IS NULL AND r.status='SUBMITTED' AND r.deleted=0 AND r.version=1
              AND NOT EXISTS(SELECT 1 FROM rpt_report p WHERE p.research_record_id=r.id AND p.status='NORMAL')
              AND NOT EXISTS(SELECT 1 FROM sys_file f WHERE f.research_record_id=r.id AND f.status<>'DELETED')
            """)
    int rollback(long project, long enrollment, long record, long actor);
}
