package ru.eltex.producthub.crm.service;

import java.util.List;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import ru.eltex.producthub.crm.repo.CrmRepository;
import ru.eltex.producthub.search.service.CompanySearchProvider;
import ru.eltex.producthub.search.service.SearchService.Group;
import ru.eltex.producthub.search.service.SearchService.Hit;
import ru.eltex.producthub.security.HubUserDetails;

/** Компании CRM в общем поиске шапки: по названию и ИНН, с теми же правами, что и в самой CRM. */
@Service
public class CrmCompanySearch implements CompanySearchProvider {

    public static final String TYPE = "COMPANY";

    private final CrmAccess access;
    private final CrmRepository repo;

    public CrmCompanySearch(CrmAccess access, CrmRepository repo) {
        this.access = access;
        this.repo = repo;
    }

    @Override
    public Group search(HubUserDetails user, String q, int offset, int limit) {
        if (user == null || q == null || q.isBlank() || limit <= 0) {
            return new Group(TYPE, 0, List.of());
        }
        return access.find(user).map(scope -> {
            var page = repo.searchForHub(scope, q.strip(), PageRequest.of(offset / limit, limit));
            List<Hit> hits = page.getContent().stream().map(c -> new Hit(TYPE, c.id(), c.name(),
                    sub(c.inn(), c.category(), c.region()), null, "/crm/companies/" + c.id(), null)).toList();
            return new Group(TYPE, page.getTotalElements(), hits);
        }).orElseGet(() -> new Group(TYPE, 0, List.of()));
    }

    private static String sub(String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p != null && !p.isBlank()) {
                sb.append(sb.length() == 0 ? "" : " · ").append(p.trim());
            }
        }
        return sb.length() == 0 ? null : sb.toString();
    }
}
