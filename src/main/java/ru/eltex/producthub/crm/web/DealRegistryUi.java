package ru.eltex.producthub.crm.web;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

final class DealRegistryUi {

    static final String DEALS = "/crm/deals";
    static final String WORK = DEALS + "/work";
    static final List<String> CONDITIONS = List.of("pipeline", "stage", "state", "owner", "direction",
            "company", "site", "partner", "from", "through", "registrationThrough", "registrationExpired", "noNext", "resumeDue",
            "article", "priority", "priceType", "marketing");
    private static final List<String> QUERY = Stream.concat(CONDITIONS.stream(), Stream.of("q", "deep", "sort", "board", "page", "mine"))
            .toList();

    /** Колонки реестра после номера и названия. Первые шесть показываются, пока человек не выбрал свои. */
    enum Column { COMPANY, STAGE, STATE, OWNER, NEXT, AMOUNT, PRIORITY, PRICE_TYPE, PARTNER, TYPE, CATEGORY, PAYMENT, REGISTRATION, CREATED, UPDATED }

    static final Set<Column> DEFAULT_COLUMNS = Collections.unmodifiableSet(EnumSet.range(Column.COMPANY, Column.AMOUNT));

    /** Выбранные колонки в порядке справочника; неизвестные значения из адреса пропускаются. */
    static Set<Column> columns(HttpServletRequest request) {
        String[] raw = request.getParameterValues("cols");
        Set<String> chosen = raw == null ? Set.of() : Set.of(Stream.of(raw).distinct().toArray(String[]::new));
        EnumSet<Column> result = EnumSet.noneOf(Column.class);
        Stream.of(Column.values()).filter(c -> chosen.contains(c.name())).forEach(result::add);
        return result.isEmpty() ? DEFAULT_COLUMNS : result;
    }

    record Chip(String label, String value, String remove) {
    }

    private DealRegistryUi() {
    }

    static String registryAddress(HttpServletRequest request, String omit) {
        var url = UriComponentsBuilder.fromPath(DEALS);
        for (String parameter : QUERY) {
            String value = request.getParameter(parameter);
            if (!parameter.equals(omit) && value != null && !value.isBlank()) {
                url.queryParam(parameter, encode(value));
            }
        }
        Set<Column> columns = columns(request);
        if (!columns.equals(DEFAULT_COLUMNS)) {
            columns.forEach(column -> url.queryParam("cols", column.name()));
        }
        return url.build(true).toUriString();
    }

    /** Адрес без номера страницы для сохранения вида. Чужие адреса отбрасываются. */
    static String viewAddress(String address) {
        String safe = backAddress(address);
        if (safe == null || !DEALS.equals(URI.create(safe).getRawPath())) {
            return null;
        }
        return UriComponentsBuilder.fromUriString(safe).replaceQueryParam("page").fragment(null).build(true).toUriString();
    }

    static List<Chip> chips(HttpServletRequest request, Map<String, String> labels, Map<String, String> values) {
        List<Chip> result = new ArrayList<>();
        for (String parameter : CONDITIONS) {
            String value = request.getParameter(parameter);
            if (value == null || value.isBlank() || labels.get(parameter) == null) {
                continue;
            }
            if (List.of("registrationExpired", "noNext", "resumeDue").contains(parameter)) {
                if (!"true".equals(value)) {
                    continue;
                }
                value = "";
            }
            String label = labels.get(parameter);
            result.add(new Chip(label, values.getOrDefault(parameter, value), registryAddressWithoutPage(request, parameter)));
        }
        return result;
    }

    private static String registryAddressWithoutPage(HttpServletRequest request, String omit) {
        return UriComponentsBuilder.fromUriString(registryAddress(request, omit))
                .replaceQueryParam("page").build(true).toUriString();
    }

    static String backAddress(String back) {
        if (back == null || back.length() > 4096) {
            return null;
        }
        try {
            URI address = URI.create(back);
            String path = address.getRawPath();
            if (!address.isAbsolute() && address.getRawAuthority() == null && (DEALS.equals(path) || WORK.equals(path))) {
                return back;
            }
        } catch (IllegalArgumentException ignored) {
            return null;
        }
        return null;
    }

    static String encode(String value) {
        return UriUtils.encodeQueryParam(value, StandardCharsets.UTF_8).replace("+", "%2B");
    }
}
