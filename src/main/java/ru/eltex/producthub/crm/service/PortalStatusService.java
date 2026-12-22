package ru.eltex.producthub.crm.service;

import static ru.eltex.producthub.crm.domain.DealForms.clean;

import java.util.List;
import java.util.Optional;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import ru.eltex.producthub.crm.domain.CrmData.Scope;
import ru.eltex.producthub.crm.domain.DealData.PortalStatus;
import ru.eltex.producthub.crm.domain.DealData.Stage;
import ru.eltex.producthub.crm.domain.DealData.State;
import ru.eltex.producthub.crm.domain.DealData.UnmappedStatus;
import ru.eltex.producthub.crm.domain.DealForms.PortalStatusForm;
import ru.eltex.producthub.crm.repo.DealExtrasRepository;
import ru.eltex.producthub.crm.repo.PipelineRepository;
import ru.eltex.producthub.security.HubUserDetails;

/**
 * Соответствие статусов портала (Megaplan) нашим стадиям и исходам. Правит руководитель. Сделки сама таблица не меняет:
 * по ней импорт решит, на какую стадию положить сделку, а карточка показывает, чему равен старый статус.
 */
@Service
@Transactional(readOnly = true)
public class PortalStatusService {

    private final DealExtrasRepository repo;
    private final PipelineRepository pipelines;
    private final CrmAccess access;

    public PortalStatusService(DealExtrasRepository repo, PipelineRepository pipelines, CrmAccess access) {
        this.repo = repo;
        this.pipelines = pipelines;
        this.access = access;
    }

    public record StageOption(long id, String name) {
    }

    public record Page(List<PortalStatus> statuses, List<UnmappedStatus> unmapped, List<StageOption> stages) {
    }

    public Page page(HubUserDetails user) {
        Scope scope = lead(user);
        return new Page(repo.portalStatuses(scope.team()), repo.unmappedStatuses(scope.team()), stages(scope));
    }

    /** Чему соответствует статус портала. Пусто, если его еще не сопоставили. */
    public Optional<PortalStatus> resolve(HubUserDetails user, String status) {
        String name = clean(status);
        return name.isEmpty() ? Optional.empty() : repo.portalStatuses(access.require(user).team()).stream()
                .filter(s -> s.name().equalsIgnoreCase(name)).findFirst();
    }

    /** Новая строка при id = null, иначе правка существующей. */
    @Transactional
    public void save(HubUserDetails user, Long id, PortalStatusForm form) {
        Scope scope = lead(user);
        List<PortalStatus> all = repo.portalStatuses(scope.team());
        if (id != null && all.stream().noneMatch(s -> s.id() == id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        String name = clean(form.name());
        if (all.stream().anyMatch(s -> s.name().equalsIgnoreCase(name) && (id == null || s.id() != id))) {
            throw new CrmRuleException("crm.portalStatus.error.name");
        }
        if ((form.state() == State.CLOSED) != (form.outcome() != null)) {
            throw new CrmRuleException("crm.portalStatus.error.outcome");
        }
        long pipeline = pipelines.pipelines(scope.team(), true).stream()
                .filter(p -> pipelines.stages(p.id(), false).stream().anyMatch(s -> s.id() == form.stageId()))
                .findFirst().orElseThrow(() -> new CrmRuleException("crm.portalStatus.error.stage")).id();
        String outcome = form.outcome() == null ? "" : form.outcome().name();
        if (id == null) {
            repo.addPortalStatus(scope.team(), name, clean(form.groupName()), pipeline, form.stageId(), form.state(), outcome);
        } else {
            repo.editPortalStatus(id, name, clean(form.groupName()), pipeline, form.stageId(), form.state(), outcome);
        }
    }

    @Transactional
    public void remove(HubUserDetails user, long id) {
        if (repo.removePortalStatus(lead(user).team(), id) == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    private List<StageOption> stages(Scope scope) {
        var all = pipelines.pipelines(scope.team(), true);
        return all.stream().flatMap(p -> pipelines.stages(p.id(), false).stream()
                .map((Stage s) -> new StageOption(s.id(), all.size() == 1 ? s.name() : p.name() + " / " + s.name()))).toList();
    }

    private Scope lead(HubUserDetails user) {
        Scope scope = access.require(user);
        if (!scope.leading()) {
            throw new AccessDeniedException("CRM team lead required");
        }
        return scope;
    }
}
