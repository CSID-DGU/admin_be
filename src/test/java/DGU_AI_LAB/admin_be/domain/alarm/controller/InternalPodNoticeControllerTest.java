package DGU_AI_LAB.admin_be.domain.alarm.controller;

import DGU_AI_LAB.admin_be.domain.alarm.dto.PodDiskUsageNoticeDTO;
import DGU_AI_LAB.admin_be.domain.alarm.service.PodDiskUsageNoticeService;
import DGU_AI_LAB.admin_be.support.WebMvcTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(value = InternalPodNoticeController.class, excludeAutoConfiguration = {SecurityAutoConfiguration.class})
class InternalPodNoticeControllerTest extends WebMvcTestSupport {

    private static final String URL = "/api/internal/requests/24/notices/disk-usage";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PodDiskUsageNoticeService service;

    @Test
    void 유효한_요청이면_서비스를_부르고_발송_여부를_돌려준다() throws Exception {
        when(service.notifyDiskUsage(eq("LAB"), eq(24L), any())).thenReturn(true);
        mockMvc.perform(post(URL).requestAttr(DGU_AI_LAB.admin_be.global.auth.InternalTokenFilter.VERIFIED_CLUSTER_ATTRIBUTE, "LAB").contentType(MediaType.APPLICATION_JSON).content("""
                        {"level":"CRITICAL","usedBytes":46,"limitBytes":50,
                         "topDirs":[{"path":"/var/tmp/x","bytes":40}]}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sent").value(true));
        verify(service).notifyDiskUsage(eq("LAB"), eq(24L), any(PodDiskUsageNoticeDTO.class));
    }

    @Test
    void 단계가_틀리거나_한도가_0이면_400() throws Exception {
        mockMvc.perform(post(URL).requestAttr(DGU_AI_LAB.admin_be.global.auth.InternalTokenFilter.VERIFIED_CLUSTER_ATTRIBUTE, "LAB").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"level\":\"HIGH\",\"usedBytes\":1,\"limitBytes\":2}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post(URL).requestAttr(DGU_AI_LAB.admin_be.global.auth.InternalTokenFilter.VERIFIED_CLUSTER_ATTRIBUTE, "LAB").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"level\":\"WARNING\",\"usedBytes\":1,\"limitBytes\":0}"))
                .andExpect(status().isBadRequest());
        verify(service, never()).notifyDiskUsage(any(), any(), any());
    }
}
