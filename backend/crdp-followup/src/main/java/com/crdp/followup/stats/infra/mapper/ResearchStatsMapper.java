package com.crdp.followup.stats.infra.mapper;

import com.crdp.framework.datascope.IgnoreScope;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
@IgnoreScope(reason = "共用研究入组授权视图，以当前项目成员与患者范围交集过滤统计和导出")
public interface ResearchStatsMapper {
    String VISIBLE =
            """
        WITH visible AS (
          SELECT e.id AS enrollmentId,e.patient_id AS patientId,e.protocol_id AS protocolId,
                 e.status,DATE(e.created_at) AS enrolledOn,DATE(e.exited_at) AS exitedOn,p.ward_id AS wardId,COALESCE(p.responsible_user_id,0) AS doctorId
          FROM rs_enrollment_access a
          JOIN rs_enrollment e ON e.id=a.enrollment_id
          JOIN pt_patient p ON p.id=a.patient_id
          WHERE a.project_id=#{project} AND a.user_id=#{actor}
          <if test="filter.protocolId != null">AND e.protocol_id=#{filter.protocolId}</if>
          <if test="filter.wardId != null">AND p.ward_id=#{filter.wardId}</if>
          <if test="filter.doctorId != null">AND COALESCE(p.responsible_user_id,0)=#{filter.doctorId}</if>
        )
        """;

    String VISITS =
            """
        SELECT v.enrollmentId,v.patientId,v.protocolId,fr.id AS itemId,fr.id AS recordId,
               v.status,v.enrolledOn,v.exitedOn,fr.visit_date AS visitDate,fr.source,
               fr.form_code AS formCode,fr.template_version AS formVersion
        FROM visible v JOIN fu_record fr
          ON fr.research_enrollment_id=v.enrollmentId AND fr.patient_id=v.patientId
         AND fr.research_project_id=#{project}
        WHERE fr.status='SUBMITTED' AND fr.deleted=0 AND fr.visit_date IS NOT NULL
        """;

    String ROWS =
            """
        , metric_rows AS (
          <choose>
            <when test="metric == 'PATIENTS'">
              SELECT MIN(enrollmentId) AS enrollmentId,patientId,NULL AS protocolId,patientId AS itemId,
                     NULL AS recordId,NULL AS status,NULL AS enrolledOn,NULL AS exitedOn,NULL AS visitDate,
                     NULL AS source,NULL AS formCode,NULL AS formVersion
              FROM visible GROUP BY patientId
            </when>
            <when test="metric == 'ENROLLMENTS'">
              SELECT enrollmentId,patientId,protocolId,enrollmentId AS itemId,NULL AS recordId,
                     status,enrolledOn,exitedOn,NULL AS visitDate,NULL AS source,NULL AS formCode,NULL AS formVersion
              FROM visible
            </when>
            <otherwise>
        """
                    + VISITS
                    + """
            </otherwise>
          </choose>
        )
        """;

    String DETAIL =
            "enrollmentId,patientId,protocolId,itemId,recordId,status,enrolledOn,exitedOn,visitDate,source,formCode,formVersion";

    record Filter(Long protocolId, Long wardId, Long doctorId) {}

    record Counts(long patients, long enrollments, long visits) {}

    record Workload(String doctorId, String label, long patients, long enrollments, long visits) {}

    /**
     * 明细行。nameCipher / mrnCipher 是患者主档的信封密文，由应用层解密后交给 {@code @MaskedByPolicy} 按接收人的字段策略脱敏；
     * 其余标签（病区、责任医生、方案）供统计明细直接显示。
     */
    record Item(
            String enrollmentId,
            String patientId,
            String protocolId,
            String itemId,
            String recordId,
            String status,
            LocalDate enrolledOn,
            LocalDate exitedOn,
            LocalDate visitDate,
            String source,
            String formCode,
            Integer formVersion,
            String nameCipher,
            String mrnCipher,
            String wardLabel,
            String doctorLabel,
            String protocolLabel) {}

    String DRILL =
            """
        m.enrollmentId,m.patientId,m.protocolId,m.itemId,m.recordId,m.status,m.enrolledOn,m.exitedOn,m.visitDate,m.source,m.formCode,m.formVersion,
        p.name_cipher AS nameCipher,p.mrn_cipher AS mrnCipher,w.name AS wardLabel,
        COALESCE(u.display_name,'未分配') AS doctorLabel,CONCAT('方案 #',m.protocolId) AS protocolLabel
        FROM metric_rows m
        LEFT JOIN pt_patient p ON p.id=m.patientId
        LEFT JOIN ward w ON w.id=p.ward_id
        LEFT JOIN sys_user u ON u.id=p.responsible_user_id
        """;

    record Option(String id, String label) {}

    record ExportItem(
            String enrollmentId,
            String patientId,
            String protocolId,
            String itemId,
            String recordId,
            String status,
            LocalDate enrolledOn,
            LocalDate exitedOn,
            LocalDate visitDate,
            String source,
            String formCode,
            Integer formVersion,
            String data) {}

    @Select(
            "<script>"
                    + VISIBLE
                    + ", visits AS ("
                    + VISITS
                    + ")"
                    + " SELECT COUNT(DISTINCT patientId) AS patients,COUNT(*) AS enrollments,"
                    + " (SELECT COUNT(*) FROM visits) AS visits FROM visible </script>")
    Counts counts(long project, long actor, Filter filter);

    @Select("<script>" + VISIBLE + ROWS + " SELECT COUNT(*) FROM metric_rows </script>")
    long count(long project, long actor, Filter filter, String metric);

    @Select(
            "<script>"
                    + VISIBLE
                    + ROWS
                    + " SELECT "
                    + DRILL
                    + " ORDER BY m.itemId LIMIT #{size} OFFSET #{offset} </script>")
    List<Item> list(long project, long actor, Filter filter, String metric, long offset, int size);

    @Select(
            "<script>"
                    + VISIBLE
                    + """
        SELECT DISTINCT p.id,CONCAT('方案 #',p.id) AS label
        FROM visible v JOIN rs_protocol p ON p.id=v.protocolId ORDER BY p.id
        </script>
        """)
    List<Option> protocols(long project, long actor, Filter filter);

    @Select(
            "<script>"
                    + VISIBLE
                    + """
        SELECT DISTINCT w.id,w.name AS label
        FROM visible v JOIN ward w ON w.id=v.wardId ORDER BY w.id
        </script>
        """)
    List<Option> wards(long project, long actor, Filter filter);

    @Select(
            "<script>"
                    + VISIBLE
                    + """
        SELECT DISTINCT v.doctorId AS id,COALESCE(u.display_name,'未分配') AS label
        FROM visible v LEFT JOIN sys_user u ON u.id=v.doctorId ORDER BY v.doctorId
        </script>
        """)
    List<Option> doctors(long project, long actor, Filter filter);

    @Select(
            "<script>"
                    + VISIBLE
                    + ", visits AS ("
                    + VISITS
                    + ")"
                    + """
        , visit_counts AS (
          SELECT p.doctorId,COUNT(*) AS visits
          FROM visible p JOIN visits v ON v.enrollmentId=p.enrollmentId GROUP BY p.doctorId
        )
        SELECT v.doctorId,COALESCE(u.display_name,'未分配') AS label,
               COUNT(DISTINCT v.patientId) AS patients,COUNT(*) AS enrollments,COALESCE(vc.visits,0) AS visits
        FROM visible v LEFT JOIN sys_user u ON u.id=v.doctorId
        LEFT JOIN visit_counts vc ON vc.doctorId=v.doctorId
        GROUP BY v.doctorId,u.display_name,vc.visits ORDER BY v.doctorId
        </script>
        """)
    List<Workload> workload(long project, long actor, Filter filter);

    @Insert("INSERT INTO rs_stats_export(export_id,project_id) VALUES(#{job},#{project})")
    int attach(long job, long project);

    @Insert(
            "<script> INSERT INTO rs_stats_export_row(export_id,item_id,enrollment_id,record_id) "
                    + VISIBLE
                    + ROWS
                    + " SELECT #{job},itemId,enrollmentId,recordId FROM metric_rows ORDER BY itemId LIMIT #{limit} </script>")
    int snapshot(long job, long project, long actor, Filter filter, String metric, int limit);

    @Update("UPDATE job_export SET row_count=#{rows} WHERE id=#{job} AND biz_type='RESEARCH_STATS'")
    int recordSnapshotSize(long job, int rows);

    String INACCESSIBLE =
            """
         AND (NOT EXISTS (
            SELECT 1 FROM rs_enrollment_access a WHERE a.enrollment_id=x.enrollment_id
              AND a.project_id=#{project} AND a.user_id=#{actor})
          OR (x.record_id IS NOT NULL AND NOT EXISTS (
            SELECT 1 FROM fu_record r WHERE r.id=x.record_id AND r.research_enrollment_id=x.enrollment_id
              AND r.research_project_id=#{project} AND r.deleted=0 AND r.status='SUBMITTED'
              AND r.visit_date IS NOT NULL)))
        """;

    @Select("SELECT COUNT(*) FROM rs_stats_export_row x WHERE x.export_id=#{job}" + INACCESSIBLE)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    long rejected(long job, long project, long actor);

    @Select("SELECT COUNT(*) FROM rs_stats_export_row WHERE export_id=#{job}")
    long snapshotSize(long job);

    @Select(
            """
        SELECT COALESCE(SUM(OCTET_LENGTH(r.data)),0)
        FROM rs_stats_export_row x JOIN fu_record r ON r.id=x.record_id
        WHERE x.export_id=#{job}
        """)
    long exportDataBytes(long job);

    String JOB_FIELDS =
            """
        j.id,j.applicant_id AS applicantId,j.export_type AS metric,j.condition_json AS conditionJson,
        j.status,j.row_count AS rowCount,j.reason,j.file_name AS fileName,j.file_hash AS fileHash,
        j.fail_reason AS failReason,j.created_at AS createdAt,j.expires_at AS expiresAt,
        j.applicant_name AS applicantName,j.approve_comment AS approveComment
        """;

    String JOB_SCOPE =
            """
        FROM job_export j JOIN rs_stats_export b ON b.export_id=j.id
        WHERE j.biz_type='RESEARCH_STATS' AND b.project_id=#{project}
        """;

    String JOB_PAGE =
            """
        <choose>
          <when test="pending">AND j.status='PENDING_APPROVAL'</when>
          <otherwise>AND j.applicant_id=#{actor}</otherwise>
        </choose>
        AND NOT EXISTS (SELECT 1 FROM rs_stats_export_row x WHERE x.export_id=j.id
        """
                    + INACCESSIBLE
                    + ") ";

    record Job(
            String id,
            long applicantId,
            String metric,
            String conditionJson,
            String status,
            Long rowCount,
            String reason,
            String fileName,
            String fileHash,
            String failReason,
            LocalDateTime createdAt,
            LocalDateTime expiresAt,
            String applicantName,
            String approveComment) {}

    @Select("SELECT " + JOB_FIELDS + JOB_SCOPE + " AND j.id=#{job}")
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    Job job(long project, long job);

    @Select(
            "<script> SELECT "
                    + JOB_FIELDS
                    + JOB_SCOPE
                    + JOB_PAGE
                    + " ORDER BY j.id DESC LIMIT #{size} OFFSET #{offset} </script>")
    List<Job> jobs(long project, long actor, boolean pending, long offset, int size);

    @Select("<script> SELECT COUNT(*) " + JOB_SCOPE + JOB_PAGE + " </script>")
    long jobCount(long project, long actor, boolean pending);

    record File(byte[] body) {}

    @Select(
            "SELECT j.file_body AS body "
                    + JOB_SCOPE
                    + " AND j.id=#{job} AND j.applicant_id=#{actor} "
                    + " AND j.status='READY' AND j.expires_at > CURRENT_TIMESTAMP(3)"
                    + " AND NOT EXISTS (SELECT 1 FROM rs_stats_export_row x WHERE x.export_id=j.id"
                    + INACCESSIBLE
                    + ")")
    File file(long project, long job, long actor);

    @Select(
            "<script>"
                    + VISIBLE
                    + ROWS
                    + " SELECT m.*,r.data "
                    + " FROM metric_rows m JOIN rs_stats_export_row x ON x.export_id=#{job} "
                    + " AND x.item_id=m.itemId AND x.enrollment_id=m.enrollmentId "
                    + " LEFT JOIN fu_record r ON r.id=m.recordId "
                    + " ORDER BY m.itemId </script>")
    List<ExportItem> export(long job, long project, long actor, Filter filter, String metric);
}
