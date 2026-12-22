package ru.eltex.producthub.robustness;

import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Список всех адресов приложения, собранный из контроллеров во время теста, и подстановка реальных id из базы.
 * Новый контроллер попадает в проверки автоматически: перечислять адреса вручную не нужно.
 */
final class RouteCatalog {

    /** Один адрес: метод, шаблон пути и контроллер, который его обслуживает. */
    record Route(RequestMethod method, String pattern, HandlerMethod handler) {
        boolean hasVariables() {
            return pattern.contains("{");
        }

        @Override
        public String toString() {
            return method + " " + pattern;
        }
    }

    /**
     * Откуда брать id для переменной пути: первый подходящий префикс адреса и имя переменной.
     * Если строки в таблице нет, подставляется 1: тогда проверяем, что адрес отвечает 404, а не падает.
     */
    private static final List<String[]> ID_SOURCES = List.of(
            new String[] {"/artifacts/files/", "id", "select min(id) from artifact_file"},
            new String[] {"/artifacts/import/runs/", "id", "select min(id) from import_run"},
            new String[] {"/artifacts/", "id", "select min(id) from artifact where deleted = false"},
            new String[] {"/boards/", "id", "select min(id) from task_board"},
            new String[] {"/boards/", "userId", "select min(user_id) from task_board_member"},
            new String[] {"/cases/", "id", "select min(id) from case_study where deleted = false"},
            new String[] {"/cases/", "artifactId", "select min(artifact_id) from case_artifact"},
            new String[] {"/chat/", "messageId", "select min(id) from task_message"},
            new String[] {"/crm/companies/", "id", "select min(id) from crm_company"},
            new String[] {"/crm/companies/", "contactId", "select min(id) from crm_contact"},
            new String[] {"/crm/deals/", "id", "select min(id) from crm_deal"},
            new String[] {"/crm/deals/", "proposal", "select min(id) from crm_deal_proposal"},
            new String[] {"/crm/deals/", "task", "select min(id) from crm_deal_task"},
            new String[] {"/crm/deals/", "item", "select min(id) from crm_deal_item"},
            new String[] {"/crm/deals/", "comment", "select min(id) from crm_deal_comment"},
            new String[] {"/crm/deals/", "file", "select min(id) from crm_deal_comment_file"},
            new String[] {"/crm/deals/", "member", "select min(user_id) from crm_deal_team"},
            new String[] {"/crm/deals/", "party", "select min(id) from crm_deal_party"},
            new String[] {"/crm/deals/", "event", "select min(id) from crm_marketing_event"},
            new String[] {"/crm/deals/views/", "view", "select min(id) from crm_saved_view"},
            new String[] {"/crm/companies/", "event", "select min(id) from crm_marketing_event"},
            new String[] {"/crm/deal-dictionaries/", "id", "select min(id) from crm_deal_dictionary"},
            new String[] {"/crm/portal-statuses/", "id", "select min(id) from crm_portal_status"},
            new String[] {"/crm/events/", "id", "select min(id) from crm_marketing_event"},
            new String[] {"/crm/pipelines/", "id", "select min(id) from crm_pipeline"},
            new String[] {"/crm/pipelines/", "stage", "select min(id) from crm_stage"},
            new String[] {"/directories/tags/", "id", "select min(id) from tag"},
            new String[] {"/feedback/comments/", "id", "select min(id) from feedback_comment"},
            new String[] {"/firmware/", "id", "select min(id) from firmware where deleted = false"},
            new String[] {"/mail/accounts/", "id", "select min(id) from mail_account"},
            new String[] {"/mail/box/files/", "id", "select min(id) from mail_file"},
            new String[] {"/mail/box/drafts/", "id", "select min(id) from mail_message where folder = 'DRAFTS'"},
            new String[] {"/mail/box/folders/", "id", "select min(id) from mail_folder"},
            new String[] {"/mail/box/letters/", "id", "select min(id) from mail_message"},
            new String[] {"/mail/companies/", "id", "select min(id) from crm_company"},
            new String[] {"/mail/deals/", "id", "select min(id) from crm_deal"},
            new String[] {"/mail/templates/", "id", "select min(id) from mail_template"},
            new String[] {"/questions/", "id", "select min(id) from question"},
            new String[] {"/scheme-builder/saved/", "id", "select min(id) from saved_scheme"},
            new String[] {"/skus/", "id", "select min(id) from sku where deleted = false"},
            new String[] {"/sku/", "model", "select min(model) from sku where deleted = false"},
            new String[] {"/tasks/", "id", "select min(id) from task"},
            new String[] {"/tasks/", "fileId", "select min(id) from task_attachment"});

    private static final Pattern VARIABLE = Pattern.compile("\\{\\*?([A-Za-z]+)(?::[^}]*)?}");

    private final RequestMappingHandlerMapping mapping;
    private final JdbcTemplate db;

    RouteCatalog(RequestMappingHandlerMapping mapping, JdbcTemplate db) {
        this.mapping = mapping;
        this.db = db;
    }

    /** Все адреса приложения (без служебных адресов Spring). */
    List<Route> routes() {
        List<Route> result = new ArrayList<>();
        for (Map.Entry<RequestMappingInfo, HandlerMethod> e : mapping.getHandlerMethods().entrySet()) {
            HandlerMethod handler = e.getValue();
            if (!handler.getBeanType().getPackageName().startsWith("ru.eltex.producthub")) {
                continue;
            }
            Set<RequestMethod> methods = e.getKey().getMethodsCondition().getMethods();
            Set<String> patterns = e.getKey().getPatternValues();
            for (String pattern : patterns) {
                if (methods.isEmpty()) {
                    result.add(new Route(RequestMethod.GET, pattern, handler));
                }
                for (RequestMethod m : methods) {
                    result.add(new Route(m, pattern, handler));
                }
            }
        }
        result.sort(Comparator.comparing(Route::pattern).thenComparing(Route::method));
        return result;
    }

    /** Адрес с реальными значениями переменных. */
    String realUrl(Route route) {
        return fill(route, null);
    }

    /** Адрес, где все переменные заменены одним и тем же (обычно неправильным) значением. */
    String urlWith(Route route, String value) {
        return fill(route, value);
    }

    private String fill(Route route, String forced) {
        Map<String, Parameter> params = pathParameters(route.handler());
        Matcher m = VARIABLE.matcher(route.pattern());
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String name = m.group(1);
            String value = forced != null ? forced : realValue(route.pattern(), name, params.get(name));
            m.appendReplacement(sb, Matcher.quoteReplacement(encode(value)));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String encode(String value) {
        return org.springframework.web.util.UriUtils.encodePathSegment(value, java.nio.charset.StandardCharsets.UTF_8)
                .replace("%2F", "/");
    }

    private String realValue(String pattern, String name, Parameter param) {
        if (param != null && param.getType().isEnum()) {
            Object first = param.getType().getEnumConstants()[0];
            return first.toString();
        }
        if ("block".equals(name)) {
            return "main";
        }
        if ("token".equals(name)) {
            return "00000000-0000-0000-0000-000000000000";
        }
        for (String[] source : ID_SOURCES) {
            if (pattern.startsWith(source[0]) && source[1].equals(name)) {
                Object value = db.queryForObject(source[2], Object.class);
                return value == null ? "1" : value.toString();
            }
        }
        return "1";
    }

    static Map<String, Parameter> pathParameters(HandlerMethod handler) {
        Map<String, Parameter> result = new LinkedHashMap<>();
        for (Parameter p : handler.getMethod().getParameters()) {
            PathVariable pv = p.getAnnotation(PathVariable.class);
            if (pv != null) {
                String name = !pv.value().isEmpty() ? pv.value() : !pv.name().isEmpty() ? pv.name() : p.getName();
                result.put(name, p);
            }
        }
        return result;
    }
}
