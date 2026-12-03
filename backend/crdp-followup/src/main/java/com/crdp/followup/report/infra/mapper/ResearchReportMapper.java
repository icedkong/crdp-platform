package com.crdp.followup.report.infra.mapper;

import com.crdp.framework.datascope.IgnoreScope;
import java.time.LocalDate;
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

    record Summary(
            String id,
            String typeCode,
            String typeName,
            String nameSnapshot,
            LocalDate reportDate) {}

    @Select(
            "SELECT id,type_code AS typeCode,type_name AS typeName,name_snapshot AS nameSnapshot,report_date AS reportDate FROM rpt_report "
                    + TARGET
                    + " ORDER BY report_date DESC,id DESC LIMIT #{size} OFFSET #{offset}")
    List<Summary> list(long enrollment, long record, long offset, int size);

    @Select("SELECT COUNT(*) FROM rpt_report " + TARGET)
    long count(long enrollment, long record);

    @Select("SELECT file_id FROM rpt_report_file WHERE report_id=#{report} ORDER BY sort_no,id")
    List<String> files(long report);

    @Select(
            "SELECT item_code AS itemCode,result FROM rpt_indicator_value WHERE report_id=#{report} ORDER BY id")
    List<ReportMapper.IndicatorRow> indicators(long report);

    @Select(HEAD + TARGET + " AND research_upload_digest=#{digest} FOR UPDATE")
    ReportMapper.ReportHeadRow uploaded(long enrollment, long record, String digest);
}
