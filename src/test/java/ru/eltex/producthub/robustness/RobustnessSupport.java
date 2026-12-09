package ru.eltex.producthub.robustness;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import java.util.List;

import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

/** Общие вещи для проверок устойчивости: пользователи по ролям и выполнение запроса без падения теста на исключении. */
final class RobustnessSupport {

    /** Тестовые пользователи из миграций, по одному на роль, и аноним (null). */
    static final List<String> LOGINS = java.util.Arrays.asList("admin", "head", "product", "sales", "service", "rnd", "partner", null);

    /** Свойства отдельной базы: проверки устойчивости меняют данные и не должны мешать другим тестам. */
    static final String ISOLATED_DB = "spring.datasource.url=jdbc:h2:mem:robustness;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1";

    /** Отдельная база для проверок, которые засоряют и удаляют данные. */
    static final String FUZZ_DB = "spring.datasource.url=jdbc:h2:mem:robustness-fuzz;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1";

    private RobustnessSupport() {
    }

    /** Результат запроса: код ответа или исключение, которое долетело до сервлета (в настоящем сервере это 500). */
    record Outcome(int status, String body, String location, Throwable error) {
        boolean serverError() {
            return error != null || status >= 500;
        }

        String describe() {
            if (error != null) {
                Throwable root = error;
                while (root.getCause() != null && root.getCause() != root) {
                    root = root.getCause();
                }
                return "исключение " + root.getClass().getSimpleName() + ": " + root.getMessage();
            }
            return "код " + status;
        }
    }

    static Outcome perform(MockMvc mvc, UserDetailsService users, String login, AbstractMockHttpServletRequestBuilder<?> request) {
        if (login != null) {
            request.with(user(users.loadUserByUsername(login)));
        }
        try {
            MockHttpServletResponse r = mvc.perform(request).andReturn().getResponse();
            String body = r.getContentType() != null && (r.getContentType().startsWith("text") || r.getContentType().contains("json"))
                    ? r.getContentAsString(java.nio.charset.StandardCharsets.UTF_8) : "";
            return new Outcome(r.getStatus(), body, r.getRedirectedUrl(), null);
        } catch (Throwable e) {
            return new Outcome(500, "", null, e);
        }
    }

    static String who(String login) {
        return login == null ? "аноним" : login;
    }
}
