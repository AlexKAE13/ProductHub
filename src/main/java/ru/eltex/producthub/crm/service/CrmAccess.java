package ru.eltex.producthub.crm.service;

import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import ru.eltex.producthub.crm.domain.CrmData.Scope;
import ru.eltex.producthub.crm.repo.CrmRepository;
import ru.eltex.producthub.security.HubUserDetails;
import ru.eltex.producthub.security.Role;

@Service
public class CrmAccess {

    private final CrmRepository repo;
    private final String defaultTeam;

    public CrmAccess(CrmRepository repo, @Value("${producthub.crm.default-team:}") String defaultTeam) {
        this.repo = repo;
        this.defaultTeam = defaultTeam == null ? "" : defaultTeam.trim();
    }

    public boolean canOpen() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getPrincipal() instanceof HubUserDetails user
                && scope(user).isPresent();
    }

    public Scope require(HubUserDetails user) {
        return scope(user).orElseThrow(() -> new AccessDeniedException("CRM membership required"));
    }

    /** Область CRM пользователя без исключения: пусто, если CRM ему недоступна (дашборд, подсказки). */
    public Optional<Scope> find(HubUserDetails user) {
        return scope(user);
    }

    private Optional<Scope> scope(HubUserDetails user) {
        if (user == null || user.getId() == null
                || !(user.getRoles().contains(Role.SALES) || leads(user))) {
            return Optional.empty();
        }
        boolean head = leads(user);
        Optional<Scope> scope = repo.scope(user.getId());
        // Роли SALES и HEAD приходят из LDAP. Если задана общая команда, участник появляется при первом входе,
        // а признак руководителя следует за ролями HEAD и PRODUCT.
        if (!defaultTeam.isEmpty() && (scope.isEmpty() || scope.get().leading() != head)) {
            try {
                repo.ensureMember(user.getId(), defaultTeam, head);
            } catch (DataIntegrityViolationException e) {
                // параллельный запрос того же пользователя уже добавил запись
            }
            scope = repo.scope(user.getId());
        }
        return scope.filter(s -> s.leading() ? leads(user) : user.getRoles().contains(Role.SALES));
    }

    /** Руководитель продаж и продакт-менеджер видят все компании и сделки команды, как руководитель. */
    private static boolean leads(HubUserDetails user) {
        return user.getRoles().contains(Role.HEAD) || user.getRoles().contains(Role.PRODUCT);
    }
}
