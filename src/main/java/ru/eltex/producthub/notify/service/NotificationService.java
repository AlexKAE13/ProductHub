package ru.eltex.producthub.notify.service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import ru.eltex.producthub.notify.domain.Notification;
import ru.eltex.producthub.notify.domain.NotificationType;
import ru.eltex.producthub.notify.domain.ObjectRef;
import ru.eltex.producthub.notify.repo.NotificationRepository;
import ru.eltex.producthub.security.HubUserDetails;

/**
 * Публикация и чтение уведомлений.
 * <p>
 * Модули сообщают о событиях через {@link #publish}. В пределах одной транзакции уведомления копятся и сливаются:
 * одно сохранение сделки с тремя правками дает получателю одно уведомление, а не три. Перед фиксацией транзакции
 * убираются автор изменения, выключенные в настройках типы, неактивные пользователи и те, кто объект не видит.
 * После фиксации сохраненные уведомления передаются внешним каналам (если такие бины есть).
 */
@Service
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);
    private static final int TITLE_MAX = 300;
    private static final int SUMMARY_MAX = 1000;
    public static final int PAGE_SIZE = 50;
    public static final int PANEL_SIZE = 10;

    private final NotificationRepository repo;
    private final List<NotificationObjects> objects;
    private final List<NotificationChannel> channels;

    public NotificationService(NotificationRepository repo, List<NotificationObjects> objects, List<NotificationChannel> channels) {
        this.repo = repo;
        this.objects = objects;
        this.channels = channels;
    }

    // ------------------------------------------------------------------ публикация

    private record Key(long recipient, NotificationType type, String objectType, Long objectId) {
    }

    private static final class Pending {
        final NotificationDraft first;
        final LinkedHashSet<String> summaries = new LinkedHashSet<>();
        Long actor;

        Pending(NotificationDraft first) {
            this.first = first;
            this.actor = first.actorId();
        }
    }

    private final class Buffer implements TransactionSynchronization {
        final Map<Key, Pending> pending = new LinkedHashMap<>();
        final List<NotificationChannel.Delivered> saved = new ArrayList<>();

        @Override
        public void beforeCommit(boolean readOnly) {
            saved.addAll(store(pending));
            pending.clear();
        }

        @Override
        public void afterCommit() {
            deliver(saved);
        }

        @Override
        public void afterCompletion(int status) {
            TransactionSynchronizationManager.unbindResourceIfPossible(NotificationService.this);
        }
    }

    /** Сообщить о событии. Внутри транзакции уведомление сохранится при ее фиксации, без транзакции - сразу. */
    public void publish(NotificationDraft draft) {
        Set<Long> recipients = new LinkedHashSet<>(draft.recipients());
        if (draft.toSubscribers() && draft.object() != null) {
            recipients.addAll(repo.subscribers(draft.object()));
        }
        if (draft.actorId() != null) {
            recipients.remove(draft.actorId());
        }
        if (recipients.isEmpty()) {
            return;
        }
        Map<Key, Pending> target;
        Buffer buffer = null;
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            buffer = (Buffer) TransactionSynchronizationManager.getResource(this);
            if (buffer == null) {
                buffer = new Buffer();
                TransactionSynchronizationManager.bindResource(this, buffer);
                TransactionSynchronizationManager.registerSynchronization(buffer);
            }
            target = buffer.pending;
        } else {
            target = new LinkedHashMap<>();
        }
        ObjectRef o = draft.object();
        for (Long r : recipients) {
            Key key = new Key(r, draft.type(), o == null ? null : o.type(), o == null ? null : o.id());
            Pending p = target.computeIfAbsent(key, k -> new Pending(draft));
            if (draft.summary() != null && !draft.summary().isBlank()) {
                p.summaries.add(draft.summary().strip());
            }
            if (!Objects.equals(p.actor, draft.actorId())) {
                p.actor = null; // несколько авторов в одной транзакции: не называем никого
            }
        }
        if (buffer == null) {
            deliver(store(target));
        }
    }

    private List<NotificationChannel.Delivered> store(Map<Key, Pending> pending) {
        List<NotificationChannel.Delivered> saved = new ArrayList<>();
        if (pending.isEmpty()) {
            return saved;
        }
        LocalDateTime now = LocalDateTime.now();
        // Группируем по (тип, объект), чтобы настройки и доступ проверить одним запросом на группу
        Map<Key, List<Map.Entry<Key, Pending>>> groups = new LinkedHashMap<>();
        for (var e : pending.entrySet()) {
            Key k = e.getKey();
            groups.computeIfAbsent(new Key(0, k.type(), k.objectType(), k.objectId()), x -> new ArrayList<>()).add(e);
        }
        for (var group : groups.entrySet()) {
            Key g = group.getKey();
            List<Long> candidates = group.getValue().stream().map(e -> e.getKey().recipient()).toList();
            Set<Long> accepting = repo.acceptingRecipients(candidates, g.type());
            Optional<NotificationObjects> owner = owner(g.objectType());
            for (var e : group.getValue()) {
                long recipient = e.getKey().recipient();
                if (!accepting.contains(recipient)) {
                    continue;
                }
                if (owner.isPresent() && g.objectId() != null && !owner.get().canSee(recipient, g.objectType(), g.objectId())) {
                    continue;
                }
                Pending p = e.getValue();
                NotificationDraft d = p.first;
                String title = cut(d.title(), TITLE_MAX);
                String summary = cut(String.join("; ", p.summaries), SUMMARY_MAX);
                long id = repo.insert(recipient, g.type(), d.object(), title, summary, d.url(), p.actor, now);
                saved.add(new NotificationChannel.Delivered(id, recipient, g.type().name(), title, summary, d.url()));
            }
        }
        return saved;
    }

    private void deliver(List<NotificationChannel.Delivered> saved) {
        if (saved.isEmpty()) {
            return;
        }
        for (NotificationChannel channel : channels) {
            try {
                channel.deliver(List.copyOf(saved));
            } catch (RuntimeException e) {
                log.warn("Канал уведомлений {} не доставил {} шт.: {}", channel.getClass().getSimpleName(), saved.size(), e.getMessage());
            }
        }
    }

    private static String cut(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max - 3) + "...";
    }

    Optional<NotificationObjects> owner(String objectType) {
        if (objectType == null) {
            return Optional.empty();
        }
        return objects.stream().filter(o -> o.supports(objectType)).findFirst();
    }

    // ------------------------------------------------------------------ чтение

    private List<String> hidden() {
        return objects.stream().filter(o -> !o.availableToCurrentUser()).map(NotificationObjects::typePrefix).toList();
    }

    @Transactional(readOnly = true)
    public long unreadCount(HubUserDetails user) {
        return repo.unreadCount(user.getId(), hidden());
    }

    public record Page(List<Notification> items, long total, int page, int pages) {
    }

    @Transactional(readOnly = true)
    public Page page(HubUserDetails user, boolean unreadOnly, int page) {
        List<String> hidden = hidden();
        long total = repo.count(user.getId(), unreadOnly, hidden);
        int pages = (int) Math.max(1, (total + PAGE_SIZE - 1) / PAGE_SIZE);
        int p = Math.min(Math.max(page, 0), pages - 1);
        return new Page(repo.list(user.getId(), unreadOnly, hidden, p * PAGE_SIZE, PAGE_SIZE), total, p, pages);
    }

    @Transactional(readOnly = true)
    public List<Notification> latest(HubUserDetails user) {
        return repo.list(user.getId(), false, hidden(), 0, PANEL_SIZE);
    }

    /**
     * Открыть уведомление: отмечает прочитанным и возвращает ссылку. Чужие уведомления не находятся,
     * а если объект перестал быть доступен, ссылка не выдается.
     */
    @Transactional
    public Optional<String> open(HubUserDetails user, long id) {
        Optional<Notification> n = repo.find(user.getId(), id);
        if (n.isEmpty()) {
            return Optional.empty();
        }
        repo.markRead(user.getId(), id, LocalDateTime.now());
        Notification x = n.get();
        if (x.objectType() != null && x.objectId() != null) {
            Optional<NotificationObjects> owner = owner(x.objectType());
            if (owner.isPresent() && (!owner.get().availableToCurrentUser()
                    || !owner.get().canSee(user.getId(), x.objectType(), x.objectId()))) {
                return Optional.empty();
            }
        }
        return Optional.ofNullable(x.url()).filter(NotificationService::localUrl);
    }

    /** Ссылки только внутри приложения: защищает от перехода на внешний адрес. */
    static boolean localUrl(String url) {
        return url.startsWith("/") && !url.startsWith("//") && !url.contains("\\");
    }

    @Transactional
    public void markRead(HubUserDetails user, long id) {
        repo.markRead(user.getId(), id, LocalDateTime.now());
    }

    @Transactional
    public int markAllRead(HubUserDetails user) {
        return repo.markAllRead(user.getId(), LocalDateTime.now());
    }

    // ------------------------------------------------------------------ настройки

    public record Preference(NotificationType type, boolean enabled) {
    }

    @Transactional(readOnly = true)
    public List<Preference> preferences(HubUserDetails user) {
        Map<NotificationType, Boolean> explicit = repo.preferences(user.getId());
        List<String> hidden = hidden();
        List<Preference> result = new ArrayList<>();
        for (NotificationType t : NotificationType.values()) {
            if (t.group() == NotificationType.Group.CRM && hidden.stream().anyMatch("CRM_"::equals)) {
                continue;
            }
            result.add(new Preference(t, explicit.getOrDefault(t, t.enabledByDefault())));
        }
        return result;
    }

    /** Сохраняет настройки: включены ровно перечисленные типы из показанных пользователю. */
    @Transactional
    public void savePreferences(HubUserDetails user, Set<NotificationType> enabled) {
        for (Preference p : preferences(user)) {
            repo.savePreference(user.getId(), p.type(), enabled.contains(p.type()));
        }
    }

    // ------------------------------------------------------------------ обслуживание

    @Transactional
    public int deleteReadBefore(LocalDateTime before) {
        return repo.deleteReadBefore(before);
    }
}
