package com.crdp.followup.report.infra.mapper;

import com.crdp.framework.datascope.IgnoreScope;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

@Mapper
@IgnoreScope(reason = "报告接口先校验入组及患者范围；附件读取先识别研究归属，再核验相应项目和患者权限")
public interface ResearchReportMapper {
    record FileContext(
            Long enrollmentId,
            Long recordId,
            long owner,
            String status,
            long patientId,
            Long reportId,
            String typeCode,
            String typeName,
            String nameSnapshot) {}

    @Select(
            """
            SELECT f.research_enrollment_id AS enrollmentId,f.research_record_id AS recordId,f.uploader_id AS owner,f.status,
                   e.patient_id AS patientId,r.id AS reportId,r.type_code AS typeCode,r.type_name AS typeName,r.name_snapshot AS nameSnapshot
            FROM sys_file f JOIN rs_enrollment e ON e.id=f.research_enrollment_id
            LEFT JOIN rpt_report_file rf ON rf.file_id=f.id
            LEFT JOIN rpt_report r ON r.id=rf.report_id AND r.research_enrollment_id=f.research_enrollment_id
                 AND r.research_record_id=f.research_record_id AND r.patient_id=e.patient_id AND r.status='NORMAL'
            WHERE f.id=#{file} ORDER BY r.id DESC LIMIT 1
            """)
    FileContext file(long file);

    @Select("SELECT research_enrollment_id FROM sys_file WHERE id=#{file}")
    Long researchEnrollment(long file);

    String TARGET =
            " WHERE research_enrollment_id=#{enrollment} AND research_record_id=#{record} AND status='NORMAL' ";
    String HEAD =
            "SELECT id,patient_id AS patientId,type_code AS typeCode,type_name AS typeName,name_snapshot AS nameSnapshot,report_date AS reportDate FROM rpt_report ";

    @Select(HEAD + TARGET + " AND id=#{report}")
    ReportMapper.ReportHeadRow head(long enrollment, long record, long report);

    /** 报告摘要；creatorName 是上传人显示名（账号已删除时为 null），createdAt 是库内北京时间。 */
    record Summary(
            String id,
            String typeCode,
            String typeName,
            String nameSnapshot,
            LocalDate reportDate,
            String creatorName,
            LocalDateTime createdAt) {}

    /** 附件的基本信息：格式供查看器选择渲染方式，名称供下载与列表显示。 */
    record FileView(String fileId, String format, String name) {}

    @Select(
            """
            SELECT r.id,r.type_code AS typeCode,r.type_name AS typeName,r.name_snapshot AS nameSnapshot,r.report_date AS reportDate,
                   u.display_name AS creatorName,r.created_at AS createdAt
            FROM rpt_report r LEFT JOIN sys_user u ON u.id=r.created_by
            WHERE r.research_enrollment_id=#{enrollment} AND r.research_record_id=#{record} AND r.status='NORMAL'
            ORDER BY r.report_date DESC,r.id DESC LIMIT #{size} OFFSET #{offset}
            """)
    List<Summary> list(long enrollment, long record, long offset, int size);

    @Select("SELECT COUNT(*) FROM rpt_report " + TARGET)
    long count(long enrollment, long record);

    @Select("SELECT file_id FROM rpt_report_file WHERE report_id=#{report} ORDER BY sort_no,id")
    List<String> files(long report);

    @Select(
            """
            SELECT f.id AS fileId,f.format_code AS format,f.original_name AS name
            FROM rpt_report_file rf JOIN sys_file f ON f.id=rf.file_id
            WHERE rf.report_id=#{report} ORDER BY rf.sort_no,rf.id
            """)
    List<FileView> filesOf(long report);

    @Select(
            "SELECT item_code AS itemCode,result FROM rpt_indicator_value WHERE report_id=#{report} ORDER BY id")
    List<ReportMapper.IndicatorRow> indicators(long report);

    @Select(HEAD + TARGET + " AND research_upload_digest=#{digest} FOR UPDATE")
    ReportMapper.ReportHeadRow uploaded(long enrollment, long record, String digest);
}
