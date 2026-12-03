package com.crdp.followup.stats.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.crdp.followup.research.infra.mapper.ResearchEnrollmentMapper;
import com.crdp.followup.stats.infra.mapper.ResearchStatsMapper;
import com.crdp.framework.audit.AuditLogger;
import com.crdp.framework.crypto.CryptoService;
import com.crdp.framework.security.ScopeSnapshot;
import com.crdp.framework.security.SessionPrincipal;
import com.crdp.framework.web.ApiException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class ResearchStatsServiceTest {
    @Test
    void tenantViewCannotUseMatchingHospitalUserIdToReadResearch() {
        var mapper = mock(ResearchStatsMapper.class);
        var enrollments = mock(ResearchEnrollmentMapper.class);
        var service =
                new ResearchStatsService(
                        mapper, enrollments, mock(AuditLogger.class), mock(CryptoService.class));
        var view =
                new SessionPrincipal(
                        "test",
                        "TENANT_VIEW",
                        1L,
                        "demo",
                        "医院（示例）",
                        7L,
                        "viewer",
                        "平台人员（示例）",
                        List.of(),
                        List.of(),
                        List.of("research:stats:view"),
                        List.of("research", "followup"),
                        0L,
                        ScopeSnapshot.allowAll(),
                        false,
                        null);
        try {
            SecurityContextHolder.getContext()
                    .setAuthentication(
                            new UsernamePasswordAuthenticationToken(view, null, List.of()));
            assertEquals(
                    40400,
                    assertThrows(
                                    ApiException.class,
                                    () ->
                                            service.summary(
                                                    1,
                                                    ResearchStatsService.filter(null, null, null)))
                            .code());
            verifyNoInteractions(enrollments, mapper);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
