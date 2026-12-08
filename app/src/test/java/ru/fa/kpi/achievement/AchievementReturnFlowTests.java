package ru.fa.kpi.achievement;

import static org.hamcrest.Matchers.contains;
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
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Testcontainers;
import ru.fa.kpi.TestcontainersConfiguration;

/**
 * Возврат на доработку, исправление, повторная отправка и отклонение через REST API
 * на настоящем PostgreSQL (PI25_VAK-143, ТЗ 4.1). Отклонённое достижение баллов не даёт.
 */
@SpringBootTest(properties = {"app.admin.login=return-admin", "app.admin.password=return-pass-123"})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
class AchievementReturnFlowTests {

    private static final String PASSWORD = "secret-123";
    private static final String CHANGED_PASSWORD = "secret-456";

    @Autowired
    private MockMvc mvc;

    private MockHttpSession firstLogin(String login, String password, String newPassword) throws Exception {
        MockHttpSession session = (MockHttpSession) mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"login\": \"%s\", \"password\": \"%s\"}".formatted(login, password)))
                .andExpect(status().isOk())
                .andReturn().getRequest().getSession(false);
        send(session, "/api/auth/password", "{\"currentPassword\": \"%s\", \"newPassword\": \"%s\"}"
                .formatted(password, newPassword)).andExpect(status().isNoContent());
        return session;
    }

    private ResultActions send(MockHttpSession session, String url, String body) throws Exception {
        return mvc.perform(post(url).session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private long create(MockHttpSession session, String url, String body) throws Exception {
        String response = send(session, url, body).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(response, "$.id")).longValue();
    }

    private static String user(String login, String roles, String categories, long program, String reviewPrograms) {
        return """
                {"lastName": "Тестова", "firstName": "Анна", "middleName": null, "login": "%s", "roles": %s,
                 "categories": %s, "departmentId": null, "position": null, "programIds": [%d],
                 "reviewProgramIds": %s, "permissions": [], "managerId": null, "externalId": null, "password": "%s"}
                """.formatted(login, roles, categories, program, reviewPrograms, PASSWORD);
    }

    private static String achievement(long indicator, long period, String doi) {
        return """
                {"indicatorId": %d, "periodId": %d, "title": "Оценка эффективности кафедры",
                 "eventDate": "2026-11-10", "identifierType": "DOI", "identifier": "%s", "programId": null,
                 "discipline": null, "description": null, "quantity": null, "coauthors": [],
                 "ownerId": null, "basis": null}
                """.formatted(indicator, period, doi);
    }

    @Test
    void returnedAchievementIsFixedResubmittedAndThenRejectedWithoutPoints() throws Exception {
        MockHttpSession admin = firstLogin("return-admin", "return-pass-123", "return-pass-456");
        long program = create(admin, "/api/programs", """
                {"code": "38.03.05", "name": "Бизнес-информатика", "topIt": false}""");
        create(admin, "/api/users", user("ret-employee", "[\"EMPLOYEE\"]", "[\"PPS\"]", program, "[]"));
        create(admin, "/api/users", user("ret-rop", "[\"REVIEWER\"]", "[\"ROP\"]", program, "[" + program + "]"));
        create(admin, "/api/users", user("ret-director", "[\"DIRECTOR\"]", "[]", program, "[]"));
        long indicator = create(admin, "/api/indicators", """
                {"code": "В-1", "name": "Статья в журнале из перечня ВАК", "category": "PPS", "evaluationType": "POINTS",
                 "unit": "статья", "basePoints": 20, "accrualMethod": "SHARED", "achievementType": "PUBLICATION",
                 "coefficient": 1, "maxPoints": 40, "requiresProgram": false, "evidence": "Ссылка на статью",
                 "evidenceRequired": false, "validFrom": "2026-09-01"}""");
        long period = create(admin, "/api/periods", """
                {"name": "IV квартал 2026", "type": "QUARTER", "startDate": "2026-10-01", "endDate": "2026-12-31"}""");

        MockHttpSession employee = firstLogin("ret-employee", PASSWORD, CHANGED_PASSWORD);
        long id = create(employee, "/api/achievements", achievement(indicator, period, "10.2000/return.1"));
        String url = "/api/achievements/" + id;
        send(employee, url + "/submit", "").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ON_REVIEW"));

        // РОП возвращает: без комментария нельзя, с комментарием — RETURNED и комментарий виден автору
        MockHttpSession rop = firstLogin("ret-rop", PASSWORD, CHANGED_PASSWORD);
        send(rop, url + "/return", "{\"comment\": \"\"}").andExpect(status().isBadRequest());
        send(rop, url + "/return", "{\"comment\": \"Укажите DOI из сайта журнала\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RETURNED"))
                .andExpect(jsonPath("$.lastComment").value("Укажите DOI из сайта журнала"));
        send(rop, url + "/review", "{}").andExpect(status().isConflict());

        // Автор исправляет возвращённую запись и отправляет снова; комментарий возврата снимается
        mvc.perform(put(url).session(employee).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(achievement(indicator, period, "10.2000/return.2")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RETURNED"));
        send(employee, url + "/submit", "").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ON_REVIEW"))
                .andExpect(jsonPath("$.lastComment").doesNotExist());

        // Проверка и отклонение директором на этапе утверждения
        send(rop, url + "/review", "{}").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REVIEWED"));
        MockHttpSession director = firstLogin("ret-director", PASSWORD, CHANGED_PASSWORD);
        send(director, url + "/reject", "{\"comment\": \"Журнал исключён из перечня ВАК\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.history[*].action").value(contains(
                        "CREATED", "SUBMITTED", "RETURNED", "SUBMITTED", "REVIEWED", "REJECTED")));
        send(director, url + "/approve", "{}").andExpect(status().isConflict());
        send(employee, url + "/submit", "").andExpect(status().isConflict());

        mvc.perform(get("/api/scores/my").param("periodId", String.valueOf(period)).session(employee))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.approvedTotal").value(0.0))
                .andExpect(jsonPath("$.onReviewTotal").value(0.0));
    }
}
