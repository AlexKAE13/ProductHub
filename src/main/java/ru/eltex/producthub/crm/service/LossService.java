package ru.eltex.producthub.crm.service;

import java.time.LocalDate;
import java.util.List;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ru.eltex.producthub.crm.domain.CrmData.Scope;
import ru.eltex.producthub.crm.repo.LossRepository;
import ru.eltex.producthub.crm.repo.LossRepository.Item;
import ru.eltex.producthub.crm.repo.LossRepository.Kind;
import ru.eltex.producthub.crm.repo.LossRepository.Row;
import ru.eltex.producthub.security.HubUserDetails;

/** Справочники причин проигрыша и конкурентов: правит руководитель (HEAD), выбирают все, у кого есть сделка. */
@Service
public class LossService {

    static final List<String> DEFAULT_REASONS = List.of("Цена", "Функциональность", "Выбрали конкурента", "Сроки поставки",
            "Бюджет заморожен", "Сертификация и импортозамещение", "Проект отменен", "Нет ответа от клиента", "Другое");

    private final LossRepository repo;
    private final CrmAccess access;

    public LossService(LossRepository repo, CrmAccess access) {
        this.repo = repo;
        this.access = access;
    }

    /** Активные значения для формы закрытия. Если у команды справочник причин пуст, в него попадает набор по умолчанию. */
    @Transactional
    public List<Item> options(HubUserDetails user, Kind kind) {
        Scope scope = access.require(user);
        ensureDefaults(scope.team());
        return repo.items(scope.team(), kind, true);
    }

    /** Все значения вместе со скрытыми для страницы настройки. */
    @Transactional
    public List<Item> all(HubUserDetails user, Kind kind) {
        Scope scope = lead(user);
        ensureDefaults(scope.team());
        return repo.items(scope.team(), kind, false);
    }

    @Transactional
    public void add(HubUserDetails user, Kind kind, String name) {
        Scope scope = lead(user);
        String clean = name == null ? "" : name.strip();
        if (clean.isEmpty() || clean.length() > 120 || repo.exists(scope.team(), kind, clean)) {
            throw new CrmRuleException("crm.loss.error.name");
        }
        repo.add(scope.team(), kind, clean);
    }

    @Transactional
    public void setActive(HubUserDetails user, Kind kind, long id, boolean active) {
        Scope scope = lead(user);
        if (repo.setActive(scope.team(), kind, id, active) == 0) {
            throw new CrmRuleException("crm.loss.error.name");
        }
    }

    /** Проверяет выбор при закрытии сделки как проигранной и возвращает название причины для истории. */
    String checkReason(Scope scope, Long id) {
        if (id == null || !repo.usable(scope.team(), Kind.REASON, id)) {
            throw new CrmRuleException("crm.deal.error.loss");
        }
        return repo.name(Kind.REASON, id);
    }

    String checkCompetitor(Scope scope, Long id) {
        if (id == null) {
            return "";
        }
        if (!repo.usable(scope.team(), Kind.COMPETITOR, id)) {
            throw new CrmRuleException("crm.loss.error.competitor");
        }
        return repo.name(Kind.COMPETITOR, id);
    }

    public List<Row> report(HubUserDetails user, Kind kind, LocalDate from, LocalDate through) {
        Scope scope = access.require(user);
        return repo.report(scope.team(), scope.leading(), scope.userId(), kind, from, through);
    }

    public boolean canEdit(HubUserDetails user) {
        return access.require(user).leading();
    }

    private void ensureDefaults(String team) {
        if (repo.count(team, Kind.REASON) == 0) {
            repo.addDefaults(team, DEFAULT_REASONS);
        }
    }

    private Scope lead(HubUserDetails user) {
        Scope scope = access.require(user);
        if (!scope.leading()) {
            throw new AccessDeniedException("CRM team lead required");
        }
        return scope;
    }
}
