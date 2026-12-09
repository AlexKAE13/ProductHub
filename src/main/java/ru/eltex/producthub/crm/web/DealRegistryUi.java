package ru.eltex.producthub.crm.web;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

final class DealRegistryUi {

    static final String DEALS = "/crm/deals";
    static final String WORK = DEALS + "/work";
    static final List<String> CONDITIONS = List.of("pipeline", "stage", "state", "owner", "direction",
            "company", "site", "partner", "from", "through", "registrationThrough", "registrationExpired", "noNext", "resumeDue");
    private static final List<String> QUERY = Stream.concat(CONDITIONS.stream(), Stream.of("q", "sort", "board", "page", "mine"))
            .toList();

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
        return url.build(true).toUriString();
    }

    static String viewScope(HttpServletRequest request, boolean mine) {
        var url = UriComponentsBuilder.fromUriString(registryAddressWithoutPage(request, "mine"));
        if (mine) {
            url.queryParam("mine", "true");
        }
        return url.build(true).toUriString();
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
