package com.minierp.backend.integration;

import com.minierp.backend.domain.demo.repository.DemoSessionStore;
import com.minierp.backend.domain.demo.service.DemoSpaceFactory;
import com.minierp.backend.support.BoardTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import java.time.LocalDateTime;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** workflow.demo.enabled의 기본값(false)이면 시연 경로는 모두 404이고, 이미 받은 시연 토큰도 쓸 수 없다. */
class DemoModeDisabledTest extends BoardTestSupport {
    @Autowired
    DemoSessionStore sessions;
    @Autowired
    DemoSpaceFactory factory;
    @Test
    void everyDemoRouteIs404AndLeftoverDemoTokensAre401() throws Exception {
        mvc.perform(MockMvcRequestBuilders.get("/api/v1/demo/available")).andExpect(status().isNotFound());
        for (String path : new String[] { "/api/v1/demo/start", "/api/v1/demo/switch", "/api/v1/demo/end" }) {
            mvc.perform(MockMvcRequestBuilders.post(path).contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isNotFound());
            mvc.perform(MockMvcRequestBuilders.post(path).header("Authorization", "Bearer " + chiefToken)
                    .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isNotFound());
        }
        mvc.perform(MockMvcRequestBuilders.get("/api/v1/demo/status")).andExpect(status().isNotFound());
        mvc.perform(MockMvcRequestBuilders.get("/api/v1/demo/status").header("Authorization", "Bearer " + chiefToken))
                .andExpect(status().isNotFound());
        // 기능을 켰을 때 받은 시연 토큰은, 기능을 끄면 만료 전이어도 쓸 수 없다.
        var now = LocalDateTime.now(clock);
        long session = sessions.insert(now, now.plusHours(2), "0".repeat(64));
        var space = factory.create(session, now);
        String leftover = jwt.generateAccessToken(String.valueOf(space.employeeId()), 0);
        mvc.perform(MockMvcRequestBuilders.request(HttpMethod.GET, "/api/v1/me").header("Authorization", "Bearer " + leftover))
                .andExpect(status().isUnauthorized());
        mvc.perform(MockMvcRequestBuilders.get("/api/v1/me").header("Authorization", "Bearer " + chiefToken))
                .andExpect(status().isOk());
    }
}
