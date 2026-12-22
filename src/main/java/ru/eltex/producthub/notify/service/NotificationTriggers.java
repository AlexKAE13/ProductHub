package ru.eltex.producthub.notify.service;

import java.util.Locale;
import java.util.Set;

import org.springframework.context.MessageSource;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import ru.eltex.producthub.common.AuditAction;
import ru.eltex.producthub.common.AuditRecorded;
import ru.eltex.producthub.crm.domain.DealData.EventKind;
import ru.eltex.producthub.crm.event.DealChanged;
import ru.eltex.producthub.crm.event.DealTaskAssigned;
import ru.eltex.producthub.notify.domain.NotificationType;
import ru.eltex.producthub.notify.domain.ObjectRef;
import ru.eltex.producthub.notify.repo.NotificationRepository;
import ru.eltex.producthub.qa.domain.BattlecardRequest;
import ru.eltex.producthub.qa.event.BattlecardRequestResolved;
import ru.eltex.producthub.qa.repo.BattlecardRequestRepository;
import ru.eltex.producthub.sku.repo.SkuRepository;
import ru.eltex.producthub.task.event.BoardMessagePosted;
import ru.eltex.producthub.task.event.TaskAssigned;
import ru.eltex.producthub.task.event.TaskCommented;
import ru.eltex.producthub.task.event.TaskCompleted;

/**
 * Какие события каким уведомлениям соответствуют. Модули о уведомлениях не знают: они публикуют свои события,
 * а этот класс их слушает (тот же подход, что у триггеров задач). Слушатели работают в транзакции источника:
 * уведомление сохраняется только вместе с самим изменением.
 */
@Component
public class NotificationTriggers {

    private static final Locale RU = Locale.forLanguageTag("ru");
    private static final int QUOTE_MAX = 200;
    private static final String SYSTEM = "SYSTEM";

    private final NotificationService notifications;
    private final SubscriptionService subscriptions;
    private final NotificationRepository repo;
    private final MessageSource messages;
    private final BattlecardRequestRepository bcRequests;
    private final SkuRepository skus;

    public NotificationTriggers(NotificationService notifications, SubscriptionService subscriptions, NotificationRepository repo,
                                MessageSource messages, BattlecardRequestRepository bcRequests, SkuRepository skus) {
        this.notifications = notifications;
        this.subscriptions = subscriptions;
        this.repo = repo;
        this.messages = messages;
        this.bcRequests = bcRequests;
        this.skus = skus;
    }

    private String msg(String key, String fallback, Object... args) {
        return messages.getMessage(key, args, fallback, RU);
    }

    private static String quote(String text) {
        if (text == null) {
            return "";
        }
        String s = text.strip().replaceAll("\\s+", " ");
        return s.length() <= QUOTE_MAX ? s : s.substring(0, QUOTE_MAX - 3) + "...";
    }

    private static String change(String before, String after) {
        String b = quote(before);
        String a = quote(after);
        if (b.isEmpty() && a.isEmpty()) {
            return "";
        }
        if (b.isEmpty()) {
            return a;
        }
        return b + " -> " + (a.isEmpty() ? "-" : a);
    }

    // ------------------------------------------------------------------ задачи

    @EventListener
    public void onTaskAssigned(TaskAssigned e) {
        notifications.publish(NotificationDraft.direct(NotificationType.TASK_ASSIGNED, ObjectRef.of(ObjectRef.TASK, e.taskId()),
                e.title(), "", "/tasks/" + e.taskId(), e.actorId(), Set.of(e.assigneeId())));
    }

    @EventListener
    public void onTaskCompleted(TaskCompleted e) {
        if (e.createdBy() == null || SYSTEM.equals(e.createdBy())) {
            return;
        }
        repo.userId(e.createdBy()).ifPresent(creator -> notifications.publish(NotificationDraft.direct(
                NotificationType.TASK_DONE, ObjectRef.of(ObjectRef.TASK, e.taskId()), e.title(), "",
                "/tasks/" + e.taskId(), e.actorId(), Set.of(creator))));
    }

    @EventListener
    public void onTaskCommented(TaskCommented e) {
        notifications.publish(NotificationDraft.direct(NotificationType.TASK_COMMENT, ObjectRef.of(ObjectRef.TASK, e.taskId()),
                e.title(), quote(e.text()), "/tasks/" + e.taskId(), e.authorId(), e.participants()));
    }

    @EventListener
    public void onBoardMessage(BoardMessagePosted e) {
        notifications.publish(NotificationDraft.direct(NotificationType.BOARD_CHAT, ObjectRef.of(ObjectRef.BOARD, e.boardId()),
                e.boardName(), quote(e.text()), "/boards/" + e.boardId() + "/chat", e.authorId(), e.members()));
    }

    // ------------------------------------------------------------------ заявки на battle card

    @EventListener
    public void onBattlecardResolved(BattlecardRequestResolved e) {
        bcRequests.findDetailed(e.requestId()).ifPresent(r -> {
            String model = skus.findById(r.getSkuId()).map(s -> s.getModel()).orElse(null);
            String target = target(r);
            String title = model == null ? target : model + ": " + target;
            String summary = msg("notify.bc." + r.getStatus().name(), r.getStatus().name())
                    + (r.getResolution() == null ? "" : ". " + quote(r.getResolution()));
            Long actor = r.getResolvedBy() == null ? null : r.getResolvedBy().getId();
            notifications.publish(NotificationDraft.direct(NotificationType.BATTLECARD_RESOLVED,
                    ObjectRef.of(ObjectRef.SKU, r.getSkuId()), title, summary, model == null ? null : "/sku/" + model,
                    actor, Set.of(r.getAuthor().getId())));
        });
    }

    private static String target(BattlecardRequest r) {
        if (r.getVendor() != null && r.getModel() != null) {
            return r.getVendor() + " " + r.getModel();
        }
        return r.getVendor() != null ? r.getVendor() : r.getModel();
    }

    // ------------------------------------------------------------------ CRM: сделки

    @EventListener
    public void onDealChanged(DealChanged e) {
        ObjectRef deal = ObjectRef.of(ObjectRef.CRM_DEAL, e.dealId());
        subscriptions.autoSubscribeResponsible(deal);
        if (e.kind() == EventKind.CREATED) {
            subscriptions.autoSubscribe(e.actorId(), deal);
        }
        NotificationType type = switch (e.kind()) {
            case STAGE, PAUSED, RESUMED, CLOSED -> NotificationType.CRM_DEAL_STAGE;
            case NOTE, CALL, MEETING, PILOT, TENDER, COMMENT -> NotificationType.CRM_DEAL_COMMENT;
            case TASK, NEXT -> null; // задачи сделки: исполнитель получает свое уведомление (CRM_TASK_ASSIGNED)
            default -> NotificationType.CRM_DEAL_CHANGED;
        };
        if (type == null) {
            return;
        }
        String kind = msg("crm.deal.event." + e.kind().name(), e.kind().name());
        String details = switch (e.kind()) {
            case CREATED -> "";
            case UPDATED -> {
                // Правка карточки: название меняется в before/after, флажок приходит с пометкой в details
                boolean flag = "Флажок".equals(e.details());
                String before = flag ? msg("crm.deal.flag." + e.before(), e.before()) : e.before();
                String after = flag ? msg("crm.deal.flag." + e.after(), e.after()) : e.after();
                String c = java.util.Objects.equals(e.before(), e.after()) ? "" : change(before, after);
                String d = quote(e.details());
                yield d.isEmpty() ? c : (c.isEmpty() ? d : d + ": " + c);
            }
            case CLOSED -> change(e.before(), msg("notify.deal.outcome." + e.after(), e.after()))
                    + (quote(e.details()).isEmpty() ? "" : ". " + quote(e.details()));
            default -> {
                String c = change(e.before(), e.after());
                String d = quote(e.details());
                yield c.isEmpty() ? d : (d.isEmpty() ? c : d + ": " + c);
            }
        };
        String summary = details.isEmpty() ? kind : kind + ": " + details;
        notifications.publish(NotificationDraft.subscribers(type, deal, dealTitle(deal), summary,
                "/crm/deals/" + e.dealId(), e.actorId()));
    }

    @EventListener
    public void onDealTask(DealTaskAssigned e) {
        ObjectRef deal = ObjectRef.of(ObjectRef.CRM_DEAL, e.dealId());
        notifications.publish(NotificationDraft.direct(NotificationType.CRM_TASK_ASSIGNED, deal, dealTitle(deal),
                quote(e.title()), "/crm/deals/" + e.dealId(), e.actorId(), Set.of(e.assigneeId())));
    }

    private String dealTitle(ObjectRef deal) {
        return notifications.owner(deal.type()).flatMap(o -> o.label(deal.type(), deal.id()))
                .orElse("CRM-" + deal.id());
    }

    // ------------------------------------------------------------------ CRM: компании (через журнал изменений)

    @EventListener
    public void onAudit(AuditRecorded e) {
        if (!ObjectRef.CRM_COMPANY.equals(e.entityType()) || e.entityId() == null) {
            return;
        }
        ObjectRef company = ObjectRef.of(ObjectRef.CRM_COMPANY, e.entityId());
        Long actor = e.userLogin() == null ? null : repo.userId(e.userLogin()).orElse(null);
        subscriptions.autoSubscribeResponsible(company);
        if (e.action() == AuditAction.CREATE && "company".equals(e.field()) && actor != null) {
            subscriptions.autoSubscribe(actor, company);
        }
        String field = msg("crm.history.field." + e.field(), e.field() == null ? "" : e.field());
        String c = e.action() == AuditAction.CREATE && !"company".equals(e.field())
                ? msg("notify.company.added", "добавлено") + ": " + quote(e.newValue())
                : change(e.oldValue(), e.newValue());
        String summary = c.isEmpty() ? field : field + ": " + c;
        String title = notifications.owner(company.type()).flatMap(o -> o.label(company.type(), company.id()))
                .orElse(e.newValue() == null ? "" : e.newValue());
        notifications.publish(NotificationDraft.subscribers(NotificationType.CRM_COMPANY_CHANGED, company, title, summary,
                "/crm/companies/" + e.entityId(), actor));
    }
}
