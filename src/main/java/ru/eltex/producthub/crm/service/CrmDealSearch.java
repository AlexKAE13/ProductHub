package ru.eltex.producthub.crm.service;

import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Service;

import ru.eltex.producthub.crm.domain.CrmData.Scope;
import ru.eltex.producthub.crm.repo.DealRepository;
import ru.eltex.producthub.search.service.DealSearchProvider;
import ru.eltex.producthub.search.service.SearchService;
import ru.eltex.producthub.search.service.SearchService.DealScope;
import ru.eltex.producthub.search.service.SearchService.Group;
import ru.eltex.producthub.search.service.SearchService.Hit;
import ru.eltex.producthub.security.HubUserDetails;

/** Сделки CRM в поиске: название, описание, комментарии, события, спецификация и участники. */
@Service
public class CrmDealSearch implements DealSearchProvider {

    /** Сколько найденных сделок уходит в фильтр реестра. */
    private static final int REGISTRY_LIMIT = 1000;

    private final CrmAccess access;
    private final DealRepository deals;
    private final SearchService search;

    public CrmDealSearch(CrmAccess access, DealRepository deals, SearchService search) {
        this.access = access;
        this.deals = deals;
        this.search = search;
    }

    @Override
    public Group search(HubUserDetails user, String q, int offset, int limit) {
        return access.find(user).map(scope -> {
            Group found = search.deals(q, limits(scope), offset, limit);
            // Индекс мог отстать от базы (сменили команду или скрыли компанию): последнее слово за базой
            Set<Long> visible = deals.visibleIds(scope, found.hits().stream().map(Hit::id).toList());
            List<Hit> hits = found.hits().stream().filter(h -> visible.contains(h.id())).toList();
            return new Group(found.type(), found.total() - found.hits().size() + hits.size(), hits);
        }).orElseGet(() -> new Group(SearchService.DEAL, 0, List.of()));
    }

    /** Номера сделок для фильтра реестра. Права еще раз проверяет сам реестр. */
    List<Long> ids(Scope scope, String q) {
        return search.acceptable(q) ? search.dealIds(q, limits(scope), REGISTRY_LIMIT) : List.of();
    }

    private static DealScope limits(Scope scope) {
        return new DealScope(scope.team(), scope.leading() ? null : scope.userId());
    }
}
