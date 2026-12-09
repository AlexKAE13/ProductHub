package ru.eltex.producthub.crm.service;

import java.util.Optional;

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

    public CrmAccess(CrmRepository repo) {
        this.repo = repo;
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
        return repo.scope(user.getId())
                .filter(s -> user.getRoles().contains(s.leading() ? Role.HEAD : Role.SALES));
    }
}
