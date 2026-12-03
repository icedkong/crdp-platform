package com.crdp.followup.research.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.crdp.followup.research.domain.ResearchEnrollmentView;
import com.crdp.followup.research.infra.mapper.ResearchEnrollmentMapper;
import com.crdp.followup.research.infra.mapper.ResearchRecordMapper;
import com.crdp.framework.fieldpolicy.FieldPolicySnapshot;
import com.crdp.framework.security.ScopeSnapshot;
import com.crdp.framework.security.SessionPrincipal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** RS-REQ-02：患者概览的项目标签与最近研究活动只从获授权入组计算。 */
class ResearchPatientOverviewServiceTest {
    private static final long PATIENT = 11L;
    private static final long ACTOR = 7L;

    private final ResearchEnrollmentMapper enrollments = mock(ResearchEnrollmentMapper.class);
    private final ResearchRecordMapper records = mock(ResearchRecordMapper.class);
    private final ResearchPatientOverviewService service =
            new ResearchPatientOverviewService(enrollments, records);

    @AfterEach
    void logout() {
        SecurityContextHolder.clearContext();
    }

    private void login(List<String> modules, List<String> permissions) {
        SecurityContextHolder.getContext()
                .setAuthentication(
                        new UsernamePasswordAuthenticationToken(
                                new SessionPrincipal(
                                        "token",
                                        "HOSPITAL",
                                        1L,
                                        "demoa",
                                        "医院 A（示例租户）",
                                        ACTOR,
                                        "doctor.demo",
                                        "王医生（示例）",
                                        List.of("FOLLOWUP_DOCTOR"),
                                        List.of(),
                                        permissions,
                                        modules,
                                        1L,
                                        ScopeSnapshot.allowAll(),
                                        false,
                                        null,
                                        "127.0.0.1",
                                        0L,
                                        0L,
                                        900L,
                                        7200L,
                                        FieldPolicySnapshot.defaults()),
                                null,
                                List.of()));
    }

    private static ResearchEnrollmentView enrollment(String project, String name, String status) {
        return new ResearchEnrollmentView("31", project, "11", "3", status, 0, name);
    }

    @Test
    void researchModuleClosedReturnsEmptyWithoutTouchingTables() {
        login(List.of("followup"), List.of("research:enrollment:view"));
        var overview = service.overview(PATIENT);
        assertTrue(overview.projects().isEmpty());
        assertNull(overview.latest());
        verifyNoInteractions(enrollments, records);
    }

    @Test
    void viewerWithoutEnrollmentPermissionCannotInferParticipation() {
        login(List.of("followup", "research"), List.of("research:record:view"));
        var overview = service.overview(PATIENT);
        assertTrue(overview.projects().isEmpty(), "没有入组查看权限时不给项目标签");
        assertNull(overview.latest());
        verifyNoInteractions(enrollments, records);
    }

    @Test
    void memberGetsOneTagPerProjectWithLatestStatusAndLatestActivity() {
        login(List.of("followup", "research"), List.of("research:enrollment:view"));
        when(enrollments.history(eq(PATIENT), eq(ACTOR), eq(0L), eq(100)))
                .thenReturn(
                        List.of(
                                enrollment("21", "课题甲（示例）", "ACTIVE"),
                                enrollment("21", "课题甲（示例）", "EXITED"),
                                enrollment("22", "课题乙（示例）", "EXITED")));
        var latest = new ResearchRecordMapper.Activity(LocalDate.of(2026, 11, 20), "1 年随访（示例）");
        when(records.latestActivity(PATIENT, ACTOR)).thenReturn(latest);

        var overview = service.overview(PATIENT);

        assertEquals(
                List.of(
                        new ResearchPatientOverviewService.ProjectTag("21", "课题甲（示例）", "ACTIVE"),
                        new ResearchPatientOverviewService.ProjectTag("22", "课题乙（示例）", "EXITED")),
                overview.projects());
        assertEquals(latest, overview.latest());
    }

    @Test
    void noAuthorizedEnrollmentMeansNoProjectsAndNoActivityLookup() {
        login(List.of("followup", "research"), List.of("research:enrollment:view"));
        when(enrollments.history(anyLong(), anyLong(), anyLong(), anyInt())).thenReturn(List.of());

        var overview = service.overview(PATIENT);

        assertTrue(overview.projects().isEmpty());
        assertNull(overview.latest());
        verify(records, never()).latestActivity(anyLong(), anyLong());
    }
}
