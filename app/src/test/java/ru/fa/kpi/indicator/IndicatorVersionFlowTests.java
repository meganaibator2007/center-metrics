package ru.fa.kpi.indicator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Testcontainers;
import ru.fa.kpi.TestcontainersConfiguration;

/**
 * Редакции показателя через REST API на PostgreSQL (ТК-13, ФР-02): правка создаёт новую редакцию,
 * прежняя закрывается датой и не меняется, пересечение дат редакций отклоняется.
 */
@SpringBootTest(properties = {"app.admin.login=ind-admin", "app.admin.password=ind-pass-123"})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
class IndicatorVersionFlowTests {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    private MockHttpSession admin() throws Exception {
        MockHttpSession session = (MockHttpSession) mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"login\": \"ind-admin\", \"password\": \"ind-pass-123\"}"))
                .andExpect(status().isOk())
                .andReturn().getRequest().getSession(false);
        mvc.perform(post("/api/auth/password").session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\": \"ind-pass-123\", \"newPassword\": \"ind-pass-456\"}"))
                .andExpect(status().isNoContent());
        return session;
    }

    private static String indicator(int basePoints, String validFrom) {
        return """
                {"code": "ППС-01", "name": "Статья в журнале из перечня ВАК", "category": "PPS",
                 "evaluationType": "POINTS", "unit": "статья", "basePoints": %d, "accrualMethod": "SHARED",
                 "achievementType": "PUBLICATION", "coefficient": 1, "maxPoints": 40, "requiresProgram": false,
                 "evidence": "Ссылка на статью", "evidenceRequired": true, "validFrom": "%s"}"""
                .formatted(basePoints, validFrom);
    }

    @Test
    void editCreatesNewVersionAndKeepsPrevious() throws Exception {
        MockHttpSession admin = admin();
        String created = mvc.perform(post("/api/indicators").session(admin).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(indicator(20, "2026-09-01")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(1))
                .andReturn().getResponse().getContentAsString();
        long id = ((Number) JsonPath.read(created, "$.id")).longValue();

        // Повторный код — 409
        mvc.perform(post("/api/indicators").session(admin).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(indicator(25, "2026-09-01")))
                .andExpect(status().isConflict());

        // Новая редакция не может начинаться раньше действующей
        mvc.perform(put("/api/indicators/" + id).session(admin).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(indicator(30, "2026-08-01")))
                .andExpect(status().isConflict());

        mvc.perform(put("/api/indicators/" + id).session(admin).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(indicator(30, "2027-01-01")))
                .andExpect(status().isOk());

        mvc.perform(get("/api/indicators/" + id + "/versions").session(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].basePoints").value(20))
                .andExpect(jsonPath("$[0].validTo").value("2026-12-31"))
                .andExpect(jsonPath("$[1].basePoints").value(30))
                .andExpect(jsonPath("$[1].validFrom").value("2027-01-01"));

        // В базе ровно две редакции без пересечения дат
        assertThat(jdbc.queryForObject("select count(*) from ind_indicator_version where indicator_id = ?",
                Integer.class, id)).isEqualTo(2);
        assertThat(jdbc.queryForObject("""
                select count(*) from ind_indicator_version a join ind_indicator_version b
                  on a.indicator_id = b.indicator_id and a.id < b.id
                 where a.indicator_id = ? and coalesce(a.valid_to, date '9999-12-31') >= b.valid_from""",
                Integer.class, id)).isZero();
    }
}
