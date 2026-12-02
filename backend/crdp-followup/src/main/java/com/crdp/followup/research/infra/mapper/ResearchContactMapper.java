package com.crdp.followup.research.infra.mapper;

import com.crdp.framework.datascope.IgnoreScope;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
@IgnoreScope(reason = "应用层核验项目成员和患者范围，联系查询只返回已验证入组内记录")
public interface ResearchContactMapper {
    String FIELDS =
            "SELECT id,task_id AS taskId,method,result,contact_time AS contactTime,next_contact_time AS nextContactTime,note,version,created_by AS createdBy,updated_at AS updatedAt FROM rs_contact_log";
    String SCOPE = " WHERE enrollment_id=#{enrollment} AND deleted=0 ";

    record Row(
            String id,
            String taskId,
            String method,
            String result,
            LocalDateTime contactTime,
            LocalDateTime nextContactTime,
            String note,
            int version,
            String createdBy,
            LocalDateTime updatedAt) {}

    @Select(FIELDS + SCOPE + " ORDER BY contact_time DESC,id DESC LIMIT #{size} OFFSET #{offset}")
    List<Row> list(long enrollment, long offset, int size);

    @Select("SELECT COUNT(*) FROM rs_contact_log" + SCOPE)
    long count(long enrollment);

    @Select(FIELDS + SCOPE + " AND id=#{id} FOR UPDATE")
    Row row(long enrollment, long id);

    @Select(
            "SELECT id FROM fu_task WHERE research_enrollment_id=#{enrollment} AND id=#{task} FOR SHARE")
    Long task(long enrollment, long task);

    @Insert(
            """
            INSERT INTO rs_contact_log(patient_id,enrollment_id,task_id,method,result,contact_time,next_contact_time,note,created_by)
            VALUES(#{patient},#{enrollment},#{row.taskId},#{row.method},#{row.result},#{row.contactTime},#{row.nextContactTime},#{row.note},#{actor})
            """)
    void insert(long patient, long enrollment, Row row, long actor);

    @Update(
            """
            UPDATE rs_contact_log SET task_id=#{row.taskId},method=#{row.method},result=#{row.result},
              contact_time=#{row.contactTime},next_contact_time=#{row.nextContactTime},note=#{row.note},version=version+1
            WHERE enrollment_id=#{enrollment} AND id=#{id} AND deleted=0 AND version=#{row.version}
            """)
    int update(long enrollment, long id, Row row);

    @Update(
            "UPDATE rs_contact_log SET deleted=1,version=version+1 WHERE enrollment_id=#{enrollment} AND id=#{id} AND deleted=0 AND version=#{version}")
    int delete(long enrollment, long id, int version);
}
