package ru.fa.kpi.period;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Testcontainers;
import ru.fa.kpi.TestcontainersConfiguration;

/**
 * Отчётные периоды через REST API на настоящем PostgreSQL (ТК-11, ФР-09):
 * пересечение на один день, смежный период, закрытие со снимком, переоткрытие директором.
 * Проверяет совместную работу контроллера, Spring Security, сервиса, репозитория и миграций.
 */
@SpringBootTest(properties = {"app.admin.login=period-admin", "app.admin.password=period-pass-123"})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
class PeriodApiFlowTests {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    private MockHttpSession login(String login, String password) throws Exception {
        return (MockHttpSession) mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"login\": \"%s\", \"password\": \"%s\"}".formatted(login, password)))
                .andExpect(status().isOk())
                .andReturn().getRequest().getSession(false);
    }

    private MockHttpSession firstLogin(String login, String password, String newPassword) throws Exception {
        MockHttpSession session = login(login, password);
        send(session, "/api/auth/password", "{\"currentPassword\": \"%s\", \"newPassword\": \"%s\"}"
                .formatted(password, newPassword)).andExpect(status().isNoContent());
        return session;
    }

    private ResultActions send(MockHttpSession session, String url, String body) throws Exception {
        return mvc.perform(post(url).session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static String period(String name, String type, String start, String end) {
        return """
                {"name": "%s", "type": "%s", "startDate": "%s", "endDate": "%s"}""".formatted(name, type, start, end);
    }

    @Test
    void periodsDoNotOverlapAndClosedPeriodIsFrozen() throws Exception {
        MockHttpSession admin = firstLogin("period-admin", "period-pass-123", "period-pass-456");
        send(admin, "/api/users", """
                {"lastName": "Кузнецов", "firstName": "Олег", "middleName": null, "login": "period-director",
                 "roles": ["DIRECTOR"], "categories": [], "departmentId": null, "position": null, "programIds": [],
                 "reviewProgramIds": [], "permissions": [], "managerId": null, "externalId": null,
                 "password": "director-pass-1"}""").andExpect(status().isCreated());

        String november = send(admin, "/api/periods", period("Ноябрь 2026", "MONTH", "2026-11-01", "2026-11-30"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.closed").value(false))
                .andReturn().getResponse().getContentAsString();
        long id = ((Number) JsonPath.read(november, "$.id")).longValue();

        // Пересечение ровно на один день — 409 в формате ProblemDetail
        send(admin, "/api/periods", period("Декабрь 2026", "MONTH", "2026-11-30", "2026-12-31"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("Период этого типа пересекается с уже созданным"));
        // Смежный период того же типа создаётся, произвольный может накладываться
        send(admin, "/api/periods", period("Декабрь 2026", "MONTH", "2026-12-01", "2026-12-31"))
                .andExpect(status().isCreated());
        send(admin, "/api/periods", period("Конкурс грантов", "CUSTOM", "2026-11-15", "2026-12-15"))
                .andExpect(status().isCreated());
        // Окончание раньше начала — ошибка поля
        send(admin, "/api/periods", period("Ошибка", "QUARTER", "2026-12-31", "2026-10-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.endDate").value("Окончание раньше начала"));

        // Закрытие записано в базу вместе с автором, второе закрытие — 409
        send(admin, "/api/periods/" + id + "/close", "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.closed").value(true));
        assertThat(jdbc.queryForObject("select status from per_period where id = ?", String.class, id))
                .isEqualTo("CLOSED");
        assertThat(jdbc.queryForObject("select closed_by is not null from per_period where id = ?", Boolean.class, id))
                .isTrue();
        send(admin, "/api/periods/" + id + "/close", "").andExpect(status().isConflict());

        // Переоткрывает только директор и только с основанием
        send(admin, "/api/periods/" + id + "/reopen", "{\"comment\": \"Ошибка в отчёте\"}")
                .andExpect(status().isForbidden());
        MockHttpSession director = firstLogin("period-director", "director-pass-1", "director-pass-2");
        send(director, "/api/periods/" + id + "/reopen", "{\"comment\": \"\"}")
                .andExpect(status().isBadRequest());
        send(director, "/api/periods/" + id + "/reopen", "{\"comment\": \"Ошибка в отчёте\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.closed").value(false));

        mvc.perform(get("/api/periods").session(director))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3));
    }
}
