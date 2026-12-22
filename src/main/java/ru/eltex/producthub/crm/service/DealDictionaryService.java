package ru.eltex.producthub.crm.service;

import java.util.List;
import java.util.Objects;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ru.eltex.producthub.crm.domain.CrmData.Scope;
import ru.eltex.producthub.crm.domain.DealForms;
import ru.eltex.producthub.crm.repo.DealExtrasRepository;
import ru.eltex.producthub.crm.repo.DealExtrasRepository.DictionaryItem;
import ru.eltex.producthub.crm.repo.DealExtrasRepository.Kind;
import ru.eltex.producthub.security.HubUserDetails;

/** Роли в команде сделки и типы цены: правит руководитель, выбирают все участники CRM. */
@Service
@Transactional(readOnly = true)
public class DealDictionaryService {

    private final DealExtrasRepository repo;
    private final CrmAccess access;

    public DealDictionaryService(DealExtrasRepository repo, CrmAccess access) {
        this.repo = repo;
        this.access = access;
    }

    private static List<String> defaults(Kind kind) {
        return switch (kind) {
            case TEAM_ROLE -> List.of("Менеджер", "Аудитор", "МРП", "Продакт-менеджер", "Технический специалист");
            case PRICE_TYPE -> List.of("Базовая", "Партнерская", "Проектная");
        };
    }

    /** Значения справочника вместе со скрытыми. Пустой справочник команды получает набор по умолчанию. */
    @Transactional
    public List<DictionaryItem> all(HubUserDetails user, Kind kind) {
        String team = access.require(user).team();
        List<DictionaryItem> items = repo.dictionary(team, kind);
        if (items.isEmpty()) {
            defaults(kind).forEach(name -> repo.addDictionary(team, kind, name));
            items = repo.dictionary(team, kind);
        }
        return items;
    }

    @Transactional
    public void add(HubUserDetails user, Kind kind, String name) {
        Scope scope = lead(user);
        String value = DealForms.clean(name);
        if (value.isEmpty() || value.length() > 120
                || repo.dictionary(scope.team(), kind).stream().anyMatch(i -> i.name().equalsIgnoreCase(value))) {
            throw new CrmRuleException("crm.loss.error.name");
        }
        repo.addDictionary(scope.team(), kind, value);
    }

    @Transactional
    public void setActive(HubUserDetails user, Kind kind, long id, boolean active) {
        if (repo.activateDictionary(lead(user).team(), kind, id, active) == 0) {
            throw new CrmRuleException("crm.loss.error.name");
        }
    }

    /** Проверяет выбранное значение и возвращает его название. Скрытое значение можно только оставить, но не выбрать. */
    public String check(Scope scope, Kind kind, Long id, Long current) {
        if (id == null) {
            return "";
        }
        return repo.dictionary(scope.team(), kind).stream()
                .filter(i -> i.id() == id && (i.active() || Objects.equals(id, current))).findFirst()
                .orElseThrow(() -> new CrmRuleException("crm.deal.error.dictionary")).name();
    }

    private Scope lead(HubUserDetails user) {
        Scope scope = access.require(user);
        if (!scope.leading()) {
            throw new AccessDeniedException("CRM team lead required");
        }
        return scope;
    }
}
