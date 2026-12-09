package ru.eltex.producthub.crm.service;

import static ru.eltex.producthub.crm.domain.DealForms.clean;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import ru.eltex.producthub.common.AuditAction;
import ru.eltex.producthub.common.AuditService;
import ru.eltex.producthub.crm.domain.CrmData.Scope;
import ru.eltex.producthub.crm.domain.DealData.EventKind;
import ru.eltex.producthub.crm.domain.DealData.Pipeline;
import ru.eltex.producthub.crm.domain.DealData.Rule;
import ru.eltex.producthub.crm.domain.DealData.Stage;
import ru.eltex.producthub.crm.domain.DealForms.RuleForm;
import ru.eltex.producthub.crm.domain.DealForms.StageForm;
import ru.eltex.producthub.crm.repo.DealRepository;
import ru.eltex.producthub.crm.repo.PipelineRepository;
import ru.eltex.producthub.security.HubUserDetails;

@Service
@Transactional(readOnly = true)
public class DealPipelineService {

    public record Draft(Pipeline pipeline, List<Stage> stages, List<Rule> rules, List<Rule> publishedRules) {
    }

    private final CrmAccess access;
    private final PipelineRepository repo;
    private final DealRepository deals;
    private final AuditService audit;

    public DealPipelineService(CrmAccess access, PipelineRepository repo, DealRepository deals, AuditService audit) {
        this.access = access;
        this.repo = repo;
        this.deals = deals;
        this.audit = audit;
    }

    public List<Pipeline> settings(HubUserDetails user) {
        return repo.pipelines(lead(user).team(), true);
    }

    public Draft draft(HubUserDetails user, long id) {
        Pipeline pipeline = get(lead(user), id, false);
        return new Draft(pipeline, repo.stages(id, true), repo.rules(id, true), repo.rules(id, false));
    }

    @Transactional
    public long create(HubUserDetails user, String name) {
        Scope scope = lead(user);
        try {
            return repo.add(scope.team(), clean(name));
        } catch (DuplicateKeyException ignored) {
            throw new CrmRuleException("crm.pipeline.error.name");
        }
    }

    @Transactional
    public void addStage(HubUserDetails user, long id, StageForm f) {
        current(user, id, f.revision());
        repo.addStage(id, clean(f.name()), clean(f.hint()), f.order());
        repo.nextRevision(id);
    }

    @Transactional
    public void editStage(HubUserDetails user, long id, long stage, StageForm f) {
        current(user, id, f.revision());
        List<Stage> stages = repo.stages(id, true);
        requireStage(stages, stage);
        if (f.replacement() != null) {
            requireStage(stages, f.replacement());
            if (f.replacement() == stage) {
                throw new CrmRuleException("crm.pipeline.error.replacement");
            }
        }
        repo.editStage(id, stage, f);
        repo.nextRevision(id);
    }

    @Transactional
    public void moveStage(HubUserDetails user, long id, long stage, long revision, boolean up) {
        current(user, id, revision);
        List<Stage> stages = new ArrayList<>(repo.stages(id, true));
        int index = stages.indexOf(requireStage(stages, stage));
        int target = index + (up ? -1 : 1);
        if (target < 0 || target >= stages.size()) {
            return;
        }
        Collections.swap(stages, index, target);
        for (int i = 0; i < stages.size(); i++) {
            repo.draftOrder(id, stages.get(i).id(), i + 1);
        }
        repo.nextRevision(id);
    }

    @Transactional
    public void rule(HubUserDetails user, long id, RuleForm f) {
        current(user, id, f.revision());
        List<Stage> stages = repo.stages(id, true);
        Stage from = requireStage(stages, f.from());
        Stage to = requireStage(stages, f.to());
        if (from.id() == to.id() || !from.draftActive() || !to.draftActive()) {
            throw new CrmRuleException("crm.pipeline.error.rule");
        }
        Rule previous = draftRule(id, f.from(), f.to());
        repo.saveRule(id, f);
        audit.recordChange("CRM_PIPELINE", id, AuditAction.UPDATE, "rule", previous, draftRule(id, f.from(), f.to()),
                user.getUsername(), from.draftName() + " / " + to.draftName());
        repo.nextRevision(id);
    }

    @Transactional
    public void removeRule(HubUserDetails user, long id, long revision, long from, long to) {
        current(user, id, revision);
        Rule previous = draftRule(id, from, to);
        if (previous != null) {
            repo.removeRule(id, from, to);
            audit.record("CRM_PIPELINE", id, AuditAction.DELETE, "rule", previous, null, user.getUsername(), null);
            repo.nextRevision(id);
        }
    }

    @Transactional
    public void publish(HubUserDetails user, long id, long revision) {
        Pipeline pipeline = current(user, id, revision);
        List<Stage> stages = repo.stages(id, true);
        if (stages.stream().noneMatch(Stage::draftActive)) {
            throw new CrmRuleException("crm.pipeline.error.empty");
        }
        var names = new HashSet<String>();
        for (Stage stage : stages) {
            if (stage.draftActive()) {
                if (!names.add(stage.draftName().toLowerCase(Locale.ROOT))) {
                    throw new CrmRuleException("crm.pipeline.error.stageName");
                }
            } else if (stage.openDeals() > 0) {
                Stage to = stages.stream().filter(s -> s.draftActive() && Objects.equals(s.id(), stage.replacementId()))
                        .findFirst().orElseThrow(() -> new CrmRuleException("crm.pipeline.error.replacement"));
                for (long deal : repo.atStage(id, stage.id())) {
                    deals.stage(deal, to.id());
                    deals.event(deal, EventKind.STAGE, user.getUsername(), null, "", stage.name(), to.draftName());
                }
            }
        }
        repo.publish(id);
        audit.record("CRM_PIPELINE", id, AuditAction.UPDATE, "publish", revision, revision + 1, user.getUsername(), pipeline.name());
    }

    private Rule draftRule(long id, long from, long to) {
        return repo.rules(id, true).stream().filter(r -> r.fromStage() == from && r.toStage() == to)
                .findFirst().orElse(null);
    }

    private Pipeline current(HubUserDetails user, long id, long revision) {
        Pipeline p = get(lead(user), id, true);
        if (p.draftVersion() != revision) {
            throw new CrmRuleException("crm.error.stale");
        }
        return p;
    }

    private Pipeline get(Scope scope, long id, boolean lock) {
        return repo.find(scope.team(), id, lock).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private static Stage requireStage(List<Stage> stages, long id) {
        return stages.stream().filter(s -> s.id() == id).findFirst()
                .orElseThrow(() -> new CrmRuleException("crm.pipeline.error.rule"));
    }

    private Scope lead(HubUserDetails user) {
        Scope scope = access.require(user);
        if (!scope.leading()) {
            throw new AccessDeniedException("CRM team lead required");
        }
        return scope;
    }
}
