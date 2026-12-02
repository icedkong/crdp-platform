package com.crdp.followup.research.infra.mapper;

import com.crdp.framework.datascope.IgnoreScope;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

@Mapper
@IgnoreScope(reason = "应用服务校验项目成员及患者数据范围；所有基线查询按该次入组主键定位")
public interface ResearchBaselineMapper {
    record Context(
            long id,
            long patientId,
            long projectId,
            String projectName,
            String status,
            String formCode,
            int formVersion) {}

    record Section(
            long id,
            String categoryKey,
            String data,
            String savedData,
            int version,
            boolean hasDraft,
            String updatedBy,
            LocalDateTime updatedAt) {}

    record Lock(boolean locked, String reason, String operator, LocalDateTime changedAt) {}

    @Select(
            """
            SELECT e.id,e.patient_id AS patientId,e.project_id AS projectId,p.name AS projectName,e.status,
            v.baseline_code AS formCode,v.baseline_version AS formVersion
            FROM rs_enrollment e JOIN rs_project p ON p.id=e.project_id JOIN rs_protocol v ON v.id=e.protocol_id AND v.project_id=e.project_id
            WHERE e.id=#{id} AND e.patient_id=#{patient} FOR SHARE OF v
            """)
    Context context(long id, long patient);

    @Select("SELECT status FROM rs_enrollment WHERE id=#{id} FOR UPDATE")
    String lockEnrollment(long id);

    @Select(
            """
            SELECT b.id,b.category_key AS categoryKey,b.data,b.saved_data AS savedData,b.version,b.has_draft AS hasDraft,
                   u.display_name AS updatedBy,b.updated_at AS updatedAt
            FROM rs_baseline_section b JOIN sys_user u ON u.id=b.updated_by WHERE b.enrollment_id=#{id}
            """)
    List<Section> sections(long id);

    @Select(
            """
            SELECT b.locked,b.reason,u.display_name AS operator,b.changed_at AS changedAt
            FROM rs_baseline_lock b JOIN sys_user u ON u.id=b.operator_id WHERE b.enrollment_id=#{id}
            """)
    Lock lockState(long id);

    @Insert(
            """
            INSERT INTO rs_baseline_lock(enrollment_id,locked,reason,operator_id) VALUES(#{id},#{locked},#{reason},#{user})
            ON DUPLICATE KEY UPDATE locked=#{locked},reason=#{reason},operator_id=#{user},changed_at=CURRENT_TIMESTAMP(3)
            """)
    void changeLock(long id, boolean locked, String reason, long user);

    @Insert(
            """
            INSERT INTO rs_baseline_section(enrollment_id,category_key,data,saved_data,has_draft,updated_by)
            VALUES(#{id},#{category},#{data},#{saved},#{draft},#{user})
            ON DUPLICATE KEY UPDATE data=#{data},saved_data=#{saved},has_draft=#{draft},updated_by=#{user},
                                    version=version+1,updated_at=CURRENT_TIMESTAMP(3)
            """)
    void write(long id, String category, String data, String saved, boolean draft, long user);
}
