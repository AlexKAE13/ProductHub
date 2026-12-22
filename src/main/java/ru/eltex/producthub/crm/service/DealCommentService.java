package ru.eltex.producthub.crm.service;

import static ru.eltex.producthub.crm.domain.DealForms.clean;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import ru.eltex.producthub.artifact.storage.FileStorage;
import ru.eltex.producthub.crm.domain.DealData.Comment;
import ru.eltex.producthub.crm.domain.DealData.CommentFile;
import ru.eltex.producthub.crm.domain.DealData.EventKind;
import ru.eltex.producthub.crm.repo.DealExtrasRepository;
import ru.eltex.producthub.security.HubUserDetails;

/** Комментарии к сделке с файлами. Пишет любой, кто видит сделку; правит автор; удаляет автор или руководитель. */
@Service
@Transactional(readOnly = true)
public class DealCommentService {

    private static final Logger log = LoggerFactory.getLogger(DealCommentService.class);
    private static final int MAX_BODY = 4000;
    private static final int MAX_FILES = 20;
    private static final int EXCERPT = 300;

    private final DealExtrasRepository repo;
    private final DealService deals;
    private final CrmAccess access;
    private final FileStorage storage;

    public DealCommentService(DealExtrasRepository repo, DealService deals, CrmAccess access, FileStorage storage) {
        this.repo = repo;
        this.deals = deals;
        this.access = access;
        this.storage = storage;
    }

    public List<Comment> comments(HubUserDetails user, long deal) {
        deals.deal(user, deal);
        return repo.comments(deal);
    }

    @Transactional
    public void add(HubUserDetails user, long deal, String text, List<MultipartFile> uploads) {
        deals.lockVisible(user, deal);
        List<MultipartFile> files = uploads == null ? List.of() : uploads.stream().filter(f -> !f.isEmpty()).toList();
        String body = clean(text);
        if ((body.isEmpty() && files.isEmpty()) || body.length() > MAX_BODY || files.size() > MAX_FILES) {
            throw new CrmRuleException("crm.deal.error.comment");
        }
        long event = deals.record(user, deal, EventKind.COMMENT, excerpt(body, files), "", "");
        long comment = repo.addComment(deal, event, user.getId(), body);
        List<String> stored = new ArrayList<>();
        // Файлы на диске не участвуют в транзакции: если сохранение не состоялось, убираем их сами
        afterCompletion(false, stored);
        for (MultipartFile file : files) {
            try (var in = file.getInputStream()) {
                var saved = storage.store(in);
                stored.add(saved.key());
                repo.addFile(comment, fileName(file.getOriginalFilename()), saved.key(), saved.size());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    @Transactional
    public void edit(HubUserDetails user, long deal, long id, String text) {
        deals.lockVisible(user, deal);
        Comment comment = comment(deal, id);
        if (comment.authorId() != user.getId()) {
            throw new AccessDeniedException("Only the author can edit the comment");
        }
        String body = clean(text);
        if ((body.isEmpty() && comment.files().isEmpty()) || body.length() > MAX_BODY) {
            throw new CrmRuleException("crm.deal.error.comment");
        }
        if (!body.equals(comment.body())) {
            repo.editComment(id, body, comment.eventId(), shorten(body));
            deals.reindex(deal);
        }
    }

    @Transactional
    public void remove(HubUserDetails user, long deal, long id) {
        deals.lockVisible(user, deal);
        Comment comment = comment(deal, id);
        if (comment.authorId() != user.getId() && !access.require(user).leading()) {
            throw new AccessDeniedException("Only the author or a team lead can delete the comment");
        }
        repo.removeComment(id, comment.eventId());
        afterCompletion(true, comment.files().stream().map(CommentFile::storageKey).toList());
        deals.reindex(deal);
    }

    public CommentFile file(HubUserDetails user, long deal, long id) {
        deals.deal(user, deal);
        return repo.file(deal, id).orElseThrow(DealCommentService::notFound);
    }

    public Path path(CommentFile file) {
        return storage.resolve(file.storageKey());
    }

    private Comment comment(long deal, long id) {
        return repo.comments(deal).stream().filter(c -> c.id() == id && !c.deleted()).findFirst()
                .orElseThrow(DealCommentService::notFound);
    }

    /** Удаляет файлы, когда транзакция завершилась нужным исходом. Список может пополняться до ее завершения. */
    private void afterCompletion(boolean whenCommitted, List<String> keys) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if ((status == STATUS_COMMITTED) == whenCommitted) {
                    keys.forEach(DealCommentService.this::deleteQuietly);
                }
            }
        });
    }

    private void deleteQuietly(String key) {
        try {
            storage.delete(key);
        } catch (IOException | RuntimeException e) {
            log.warn("Не удалось удалить файл комментария {}", key, e);
        }
    }

    private static String excerpt(String body, List<MultipartFile> files) {
        return body.isEmpty() ? "Файлов: " + files.size() : shorten(body);
    }

    private static String shorten(String body) {
        return body.length() <= EXCERPT ? body : body.substring(0, EXCERPT - 3).strip() + "...";
    }

    private static String fileName(String original) {
        String name = original == null ? "" : original.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}]", "_");
        if (name.isBlank()) {
            return "file";
        }
        return name.length() > 255 ? name.substring(name.length() - 255) : name;
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
}
