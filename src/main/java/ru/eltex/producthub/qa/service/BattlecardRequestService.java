package ru.eltex.producthub.qa.service;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ru.eltex.producthub.common.FormValidationException;
import ru.eltex.producthub.qa.domain.BattlecardRequest;
import ru.eltex.producthub.qa.domain.BattlecardRequestStatus;
import ru.eltex.producthub.qa.domain.TargetType;
import ru.eltex.producthub.qa.event.BattlecardRequestResolved;
import ru.eltex.producthub.qa.event.BattlecardRequested;
import ru.eltex.producthub.qa.repo.BattlecardRequestRepository;
import ru.eltex.producthub.security.HubUserDetails;
import ru.eltex.producthub.security.Role;
import ru.eltex.producthub.security.UserRepository;
import ru.eltex.producthub.sku.service.SkuPermissions;
import ru.eltex.producthub.tag.domain.Tag;
import ru.eltex.producthub.tag.domain.TagCategory;
import ru.eltex.producthub.tag.service.TagService;

/**
 * Заявки на battle card с карточки SKU. Запросить может любой внутренний пользователь, выполнить или отклонить -
 * PRODUCT и ADMIN. Задачу владельцу SKU создает модуль задач по событию {@link BattlecardRequested}.
 */
@Service
public class BattlecardRequestService {

    static final int MAX_NAME = 200;
    static final int MAX_COMMENT = 2000;

    private final BattlecardRequestRepository repository;
    private final QuestionTargets targets;
    private final SkuPermissions skuPermissions;
    private final UserRepository users;
    private final TagService tags;
    private final ApplicationEventPublisher events;

    public BattlecardRequestService(BattlecardRequestRepository repository, QuestionTargets targets,
                                    SkuPermissions skuPermissions, UserRepository users, TagService tags,
                                    ApplicationEventPublisher events) {
        this.repository = repository;
        this.targets = targets;
        this.skuPermissions = skuPermissions;
        this.users = users;
        this.tags = tags;
        this.events = events;
    }

    /** Что показать в блоке сравнений карточки SKU. */
    public record View(Long skuId, List<BattlecardRequest> open, boolean canRequest, boolean canResolve,
                       List<String> vendors) {
    }

    public boolean canRequest(HubUserDetails user) {
        return skuPermissions.isInternal(user);
    }

    public boolean canResolve(HubUserDetails user) {
        return user.getRoles().contains(Role.PRODUCT) || user.getRoles().contains(Role.ADMIN);
    }

    @Transactional(readOnly = true)
    public View forSku(Long skuId, HubUserDetails user) {
        if (!canRequest(user)) {
            return new View(skuId, List.of(), false, false, List.of());
        }
        List<BattlecardRequest> open = repository.findForSku(skuId,
                EnumSet.of(BattlecardRequestStatus.NEW, BattlecardRequestStatus.IN_PROGRESS));
        return new View(skuId, open, true, canResolve(user), vendors());
    }

    /** Подсказки вендоров: теги-конкуренты из справочника (кэшируются в TagService). */
    private List<String> vendors() {
        // all() идет через кэш; active() вызывает all() внутри TagService и кэш обходит
        return tags.all().stream().filter(t -> t.isActive() && t.getCategory() == TagCategory.COMPETITOR).map(Tag::getValue)
                .sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    @Transactional
    public BattlecardRequest create(Long skuId, String vendor, String model, String comment, HubUserDetails user) {
        if (!canRequest(user)) {
            throw new AccessDeniedException("Заявки на battle card доступны внутренним пользователям");
        }
        String v = clean(vendor);
        String m = clean(model);
        String c = clean(comment);
        Map<String, String> errors = new LinkedHashMap<>();
        if (v == null && m == null) {
            errors.put("vendor", "validation.bcRequest.target");
        }
        if ((v != null && v.length() > MAX_NAME) || (m != null && m.length() > MAX_NAME)) {
            errors.put("vendor", "validation.bcRequest.tooLong");
        }
        if (c != null && c.length() > MAX_COMMENT) {
            errors.put("comment", "validation.bcRequest.commentTooLong");
        }
        if (!errors.isEmpty()) {
            throw new FormValidationException(errors);
        }
        targets.resolve(TargetType.SKU, skuId).orElseThrow(() -> new QuestionNotFoundException(skuId));
        var author = users.findById(user.getId()).orElseThrow();
        BattlecardRequest r = repository.save(new BattlecardRequest(skuId, v, m, c, author));
        events.publishEvent(new BattlecardRequested(r.getId()));
        return r;
    }

    /** Продакт отмечает заявку выполненной (done=true) или отклоняет ее. Задача закрывается сама. */
    @Transactional
    public BattlecardRequest resolve(Long id, boolean done, String resolution, HubUserDetails user) {
        if (!canResolve(user)) {
            throw new AccessDeniedException("Выполнять заявки на battle card могут PRODUCT и ADMIN");
        }
        BattlecardRequest r = get(id);
        if (!r.getStatus().isOpen()) {
            throw new FormValidationException(Map.of("status", "validation.bcRequest.closed"));
        }
        String text = clean(resolution);
        if (text != null && text.length() > MAX_COMMENT) {
            throw new FormValidationException(Map.of("resolution", "validation.bcRequest.commentTooLong"));
        }
        r.resolve(done ? BattlecardRequestStatus.DONE : BattlecardRequestStatus.REJECTED, text,
                users.findById(user.getId()).orElseThrow());
        events.publishEvent(new BattlecardRequestResolved(r.getId()));
        return r;
    }

    /** Задачу по заявке закрыли на доске: заявка считается выполненной. */
    @Transactional
    public void completeFromTask(Long id, HubUserDetails user) {
        repository.findDetailed(id).filter(r -> r.getStatus().isOpen()).ifPresent(r -> {
            r.resolve(BattlecardRequestStatus.DONE, null, users.findById(user.getId()).orElseThrow());
            // Автор заявки получает то же уведомление, что и при выполнении на карточке (повторно не придет: заявка уже закрыта)
            events.publishEvent(new BattlecardRequestResolved(r.getId()));
        });
    }

    /** Задачу по заявке взяли в работу на доске. */
    @Transactional
    public void markInProgress(Long id) {
        repository.findDetailed(id).ifPresent(BattlecardRequest::markInProgress);
    }

    @Transactional(readOnly = true)
    public BattlecardRequest get(Long id) {
        return repository.findDetailed(id).orElseThrow(() -> new QuestionNotFoundException(id));
    }

    private static String clean(String s) {
        if (s == null) {
            return null;
        }
        String t = s.strip().replaceAll("\\p{Cntrl}", " ");
        return t.isEmpty() ? null : t;
    }
}
