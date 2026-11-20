package br.pdm.geo.support;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(OutputCaptureExtension.class)
class UnexpectedErrorIT extends GeoTestBase {

    @Test
    void unexpectedErrorLogsOnlyClassAndTraceIdNeverMessage(CapturedOutput output) throws Exception {
        mvc.perform(get("/test-only/boom").header("X-Request-Id", "trace-boom-1"))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.traceId").value("trace-boom-1"))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString(BoomTestController.SECRET))));
        assertThat(output.getAll())
                .contains("java.lang.IllegalStateException")
                .contains("trace-boom-1")
                .doesNotContain(BoomTestController.SECRET);
    }
}
