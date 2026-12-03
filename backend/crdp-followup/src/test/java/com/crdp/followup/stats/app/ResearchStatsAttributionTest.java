package com.crdp.followup.stats.app;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.crdp.followup.stats.infra.mapper.ResearchStatsMapper;
import org.junit.jupiter.api.Test;

/**
 * RS-16a：研究统计的病区 / 责任医生归属取患者主档的**当前**值，入组时不保存患者快照。 患者转病区或更换责任医生后，历史统计的归属随之变化。
 *
 * <p>是否改为「入组时快照」尚未定论（OQ-164）。这里固定现行口径：改口径时须同步修改本测试、统计说明与 OQ-164。
 */
class ResearchStatsAttributionTest {

    @Test
    void wardAndDoctorAreTakenFromThePatientMasterAtQueryTime() {
        String visible = ResearchStatsMapper.VISIBLE;

        assertTrue(visible.contains("JOIN pt_patient p ON p.id=a.patient_id"));
        assertTrue(visible.contains("p.ward_id AS wardId"));
        assertTrue(visible.contains("COALESCE(p.responsible_user_id,0) AS doctorId"));
        // 归属不来自入组行（rs_enrollment 没有病区 / 医生列）
        assertFalse(visible.contains("e.ward_id"));
        assertFalse(visible.contains("e.responsible"));
        // 筛选与分组同口径：都按患者主档的当前值
        assertTrue(visible.contains("AND p.ward_id=#{filter.wardId}"));
        assertTrue(visible.contains("AND COALESCE(p.responsible_user_id,0)=#{filter.doctorId}"));
    }
}
