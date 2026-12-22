package ru.eltex.producthub.crm.service;

import static ru.eltex.producthub.crm.domain.DealForms.clean;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import ru.eltex.producthub.crm.domain.DealData.SavedView;
import ru.eltex.producthub.crm.repo.DealExtrasRepository;
import ru.eltex.producthub.security.HubUserDetails;

/** Личные виды реестра сделок: название и строка запроса. Видит и удаляет их только владелец. */
@Service
@Transactional(readOnly = true)
public class SavedViewService {

    private static final int MAX_VIEWS = 30;

    private final DealExtrasRepository repo;
    private final CrmAccess access;

    public SavedViewService(DealExtrasRepository repo, CrmAccess access) {
        this.repo = repo;
        this.access = access;
    }

    public List<SavedView> views(HubUserDetails user) {
        return repo.views(access.require(user).userId());
    }

    /** Вид с уже существующим названием заменяется. */
    @Transactional
    public void save(HubUserDetails user, String name, String query) {
        long owner = access.require(user).userId();
        String title = clean(name);
        List<SavedView> existing = repo.views(owner);
        if (title.isEmpty() || title.length() > 80 || query == null || query.length() > 3000) {
            throw new CrmRuleException("crm.view.error.name");
        }
        if (existing.size() >= MAX_VIEWS && existing.stream().noneMatch(v -> v.name().equals(title))) {
            throw new CrmRuleException("crm.view.error.limit");
        }
        repo.saveView(owner, title, query);
    }

    @Transactional
    public void remove(HubUserDetails user, long id) {
        if (repo.removeView(access.require(user).userId(), id) == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }
}
