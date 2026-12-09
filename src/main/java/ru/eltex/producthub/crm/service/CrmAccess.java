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

    private Optional<Scope> scope(HubUserDetails user) {
        if (user == null || user.getId() == null
                || !(user.getRoles().contains(Role.SALES) || user.getRoles().contains(Role.HEAD))) {
            return Optional.empty();
        }
        boolean head = user.getRoles().contains(Role.HEAD);
        Optional<Scope> scope = repo.scope(user.getId());
        // Роли SALES и HEAD приходят из LDAP. Если задана общая команда, участник появляется при первом входе,
        // а признак руководителя следует за ролью HEAD.
        if (!defaultTeam.isEmpty() && (scope.isEmpty() || scope.get().leading() != head)) {
            try {
                repo.ensureMember(user.getId(), defaultTeam, head);
            } catch (DataIntegrityViolationException e) {
                // параллельный запрос того же пользователя уже добавил запись
            }
            scope = repo.scope(user.getId());
        }
        return scope.filter(s -> user.getRoles().contains(s.leading() ? Role.HEAD : Role.SALES));
    }
}
