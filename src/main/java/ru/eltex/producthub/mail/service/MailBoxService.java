package ru.eltex.producthub.mail.service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import ru.eltex.producthub.artifact.domain.Artifact;
import ru.eltex.producthub.artifact.domain.ArtifactFile;
import ru.eltex.producthub.artifact.service.ArtifactFilter;
import ru.eltex.producthub.artifact.service.ArtifactListService;
import ru.eltex.producthub.artifact.service.ArtifactNotFoundException;
import ru.eltex.producthub.artifact.service.ArtifactService;
import ru.eltex.producthub.artifact.storage.FileStorage;
import ru.eltex.producthub.crm.domain.CrmForms.ContactForm;
import ru.eltex.producthub.crm.domain.DealData.Deal;
import ru.eltex.producthub.crm.repo.AddressBookRepository;
import ru.eltex.producthub.crm.repo.AddressBookRepository.Person;
import ru.eltex.producthub.crm.service.CrmAccess;
import ru.eltex.producthub.crm.service.CrmCompanyService;
import ru.eltex.producthub.crm.service.DealService;
import ru.eltex.producthub.mail.domain.MailAddresses;
import ru.eltex.producthub.mail.domain.MailBox.Account;
import ru.eltex.producthub.mail.domain.MailBox.AccountForm;
import ru.eltex.producthub.mail.domain.MailBox.Action;
import ru.eltex.producthub.mail.domain.MailBox.Boxes;
import ru.eltex.producthub.mail.domain.MailBox.Change;
import ru.eltex.producthub.mail.domain.MailBox.Conversation;
import ru.eltex.producthub.mail.domain.MailBox.CustomFolder;
import ru.eltex.producthub.mail.domain.MailBox.Draft;
import ru.eltex.producthub.mail.domain.MailBox.File;
import ru.eltex.producthub.mail.domain.MailBox.FileRef;
import ru.eltex.producthub.mail.domain.MailBox.Folder;
import ru.eltex.producthub.mail.domain.MailBox.Letter;
import ru.eltex.producthub.mail.domain.MailBox.MailRuleException;
import ru.eltex.producthub.mail.domain.MailBox.Message;
import ru.eltex.producthub.mail.domain.MailBox.Place;
import ru.eltex.producthub.mail.domain.MailBox.Query;
import ru.eltex.producthub.mail.domain.MailBox.Ref;
import ru.eltex.producthub.mail.domain.MailBox.Row;
import ru.eltex.producthub.mail.domain.MailBox.Rows;
import ru.eltex.producthub.mail.domain.MailBox.Talk;
import ru.eltex.producthub.mail.domain.MailHtml;
import ru.eltex.producthub.mail.repo.MailBoxRepository;
import ru.eltex.producthub.mail.repo.MailBoxRepository.Listed;
import ru.eltex.producthub.security.HubUserDetails;
import ru.eltex.producthub.sku.domain.Contour;

/**
 * Почта внутри HUB. Ящик видит только его владелец. Почтовый сервер не подключен: отправка переносит письмо
 * в "Отправленные", но никуда его не передает.
 */
@Service
public class MailBoxService {

    static final int PAGE = 50;
    static final long MAX_FILE = 25L * 1024 * 1024;
    private static final int MAX_FILES = 30;
    private static final int MAX_RECIPIENTS = 100;
    private static final int TALKS = 10;

    private final MailBoxRepository repo;
    private final MailExamples examples;
    private final CrmAccess access;
    private final AddressBookRepository book;
    private final MailComposeService compose;
    private final DealService deals;
    private final CrmCompanyService companies;
    private final ArtifactService artifacts;
    private final ArtifactListService materials;
    private final FileStorage storage;

    public MailBoxService(MailBoxRepository repo, MailExamples examples, CrmAccess access, AddressBookRepository book,
                          MailComposeService compose, DealService deals, CrmCompanyService companies, ArtifactService artifacts,
                          ArtifactListService materials, FileStorage storage) {
        this.repo = repo;
        this.examples = examples;
        this.access = access;
        this.book = book;
        this.compose = compose;
        this.deals = deals;
        this.companies = companies;
        this.artifacts = artifacts;
        this.materials = materials;
        this.storage = storage;
    }

    // ------------------------------------------------------------------ ящики и папки

    /** Ящики пользователя. При первом обращении создаются примеры. */
    @Transactional
    public List<Account> accounts(HubUserDetails user) {
        access.require(user);
        if (!repo.hadAccount(user.getId())) {
            repo.lockUser(user.getId());
            if (!repo.hadAccount(user.getId())) {
                examples.create(user);
            }
        }
        return repo.accounts(user.getId());
    }

    @Transactional(readOnly = true)
    public Boxes boxes(HubUserDetails user) {
        access.require(user);
        return new Boxes(repo.accounts(user.getId()), repo.folders(user.getId()), repo.counts(user.getId()));
    }

    @Transactional
    public void saveAccount(HubUserDetails user, Long id, AccountForm form) {
        access.require(user);
        if (id == null) {
            repo.addAccount(user.getId(), form);
        } else {
            repo.updateAccount(account(user, id).id(), form);
        }
    }

    @Transactional
    public void deleteAccount(HubUserDetails user, long id) {
        repo.deleteAccount(account(user, id).id());
    }

    @Transactional
    public long addFolder(HubUserDetails user, long account, String name) {
        return repo.addFolder(account(user, account).id(), folderName(name));
    }

    @Transactional
    public void renameFolder(HubUserDetails user, long id, String name) {
        repo.renameFolder(folder(user, id).id(), folderName(name));
    }

    @Transactional
    public void deleteFolder(HubUserDetails user, long id) {
        repo.deleteFolder(folder(user, id).id());
    }

    private static String folderName(String name) {
        String clean = name.replaceAll("[\\p{Cntrl}\\s]+", " ").strip();
        if (clean.isEmpty() || clean.length() > 80) {
            throw new MailRuleException("mail.error.folderName");
        }
        return clean;
    }

    private Account account(HubUserDetails user, long id) {
        access.require(user);
        return repo.accounts(user.getId()).stream().filter(a -> a.id() == id).findFirst().orElseThrow(MailBoxService::notFound);
    }

    private CustomFolder folder(HubUserDetails user, long id) {
        access.require(user);
        return repo.folders(user.getId()).stream().filter(f -> f.id() == id).findFirst().orElseThrow(MailBoxService::notFound);
    }

    // ------------------------------------------------------------------ список и чтение

    @Transactional(readOnly = true)
    public Rows rows(HubUserDetails user, Query query) {
        account(user, query.account());
        List<String> clients = query.filter().equals("client") ? people(user, repo.peers(query.account())).keySet().stream().toList() : List.of();
        List<Listed> found = repo.list(user.getId(), query, clients, PAGE + 1);
        List<Listed> page = found.size() > PAGE ? found.subList(0, PAGE) : found;
        Map<String, List<Person>> known = people(user, page.stream().map(l -> l.message().peerEmail()).toList());
        return new Rows(page.stream().map(l -> {
            Message m = l.message();
            String text = m.text().replaceAll("\\s+", " ");
            return new Row(m.id(), m.peerName(), m.peerEmail(), m.subject(), text.length() > 160 ? text.substring(0, 160) : text, m.at(),
                    l.unread(), l.flagged(), l.files(), l.size(),
                    known.containsKey(m.peerEmail()) ? known.get(m.peerEmail()).getFirst().companyName() : null);
        }).toList(), found.size() > PAGE);
    }

    /** Цепочка письма: черновики и удаленные письма видны, только если открыты из своей папки. */
    @Transactional(readOnly = true)
    public Conversation conversation(HubUserDetails user, long id) {
        Message opened = message(user, id);
        List<Message> thread = repo.thread(user.getId(), opened.threadId()).stream()
                .filter(m -> m.folder() == opened.folder() || (m.folder() != Folder.DRAFTS && m.folder() != Folder.TRASH)).toList();
        Map<Long, List<FileRef>> files = new HashMap<>();
        repo.files(thread.stream().map(Message::id).toList()).forEach(f ->
                files.computeIfAbsent(f.messageId(), k -> new ArrayList<>()).add(new FileRef(f.id(), f.name(), f.size())));
        List<Letter> letters = thread.stream().map(m -> new Letter(m.id(), m.folder(), m.incoming(), m.peerName(), m.peerEmail(), m.to(),
                m.cc(), m.bcc(), m.subject(), m.html(), m.unread(), m.flagged(), m.at(), files.getOrDefault(m.id(), List.of()))).toList();

        Map<Long, String> found = new LinkedHashMap<>();
        people(user, thread.stream().map(Message::peerEmail).toList()).values().forEach(list -> list.forEach(p -> found.put(p.companyId(), p.companyName())));
        List<Ref> options = new ArrayList<>();
        found.keySet().forEach(company -> compose.activeDeals(user, company).forEach(d -> options.add(new Ref(d.id(), d.name()))));
        Optional<Deal> chosen = repo.threadDeal(opened.threadId()).flatMap(deal -> visibleDeal(user, deal));
        chosen.ifPresent(d -> {
            if (options.stream().noneMatch(o -> o.id() == d.id())) {
                options.add(new Ref(d.id(), d.name()));
            }
        });
        Ref deal = chosen.map(d -> new Ref(d.id(), d.name())).orElse(options.size() == 1 ? options.getFirst() : null);
        return new Conversation(opened.threadId(), opened.accountId(), opened.folderId(), letters, found.entrySet().stream().map(e -> new Ref(e.getKey(), e.getValue())).toList(),
                options, deal, chosen.isPresent(), found.isEmpty() && thread.stream().anyMatch(Message::incoming));
    }

    private Optional<Deal> visibleDeal(HubUserDetails user, long id) {
        try {
            return Optional.of(deals.deal(user, id));
        } catch (ResponseStatusException hidden) {
            return Optional.empty();
        }
    }

    private Message message(HubUserDetails user, long id) {
        access.require(user);
        return repo.message(user.getId(), id).orElseThrow(MailBoxService::notFound);
    }

    /** Контакты CRM по адресам. Ключ - адрес строчными буквами. */
    private Map<String, List<Person>> people(HubUserDetails user, Collection<String> emails) {
        Map<String, List<Person>> result = new HashMap<>();
        book.byEmails(access.require(user), emails.stream().filter(e -> !e.isEmpty()).distinct().toList())
                .forEach(p -> result.computeIfAbsent(p.email(), k -> new ArrayList<>()).add(p));
        return result;
    }

    public List<Person> suggest(HubUserDetails user, String text) {
        return book.search(access.require(user), text.replace("\u0000", "").strip(), 20);
    }

    // ------------------------------------------------------------------ действия со списком

    /** Меняет письма и возвращает их прежние места, чтобы перенос можно было отменить. */
    @Transactional
    public List<Place> change(HubUserDetails user, Change change) {
        access.require(user);
        List<Message> letters = change.exact() ? repo.messages(user.getId(), change.ids()) : repo.withThreads(user.getId(), change.ids());
        if (letters.isEmpty()) {
            throw notFound();
        }
        List<Long> ids = letters.stream().map(Message::id).toList();
        switch (change.action()) {
            case READ, UNREAD -> repo.mark(ids, "unread", change.action() == Action.UNREAD);
            case FLAG, UNFLAG -> repo.mark(ids, "flagged", change.action() == Action.FLAG);
            case MOVE -> move(user, letters, change);
        }
        return letters.stream().map(m -> new Place(m.id(), m.folder(), m.folderId())).toList();
    }

    private void move(HubUserDetails user, List<Message> letters, Change change) {
        if (change.folder() == null || (change.folder() == Folder.CUSTOM) != (change.folderId() != null)) {
            throw new MailRuleException("mail.error.move");
        }
        if (change.folderId() != null) {
            long account = folder(user, change.folderId()).accountId();
            if (letters.stream().anyMatch(m -> m.accountId() != account)) {
                throw new MailRuleException("mail.error.move");
            }
        }
        // Черновик не становится полученным письмом, а готовое письмо - черновиком. Из удаленных черновик возвращается в черновики.
        boolean toDrafts = change.folder() == Folder.DRAFTS;
        if (letters.stream().anyMatch(m -> toDrafts ? !(change.exact() && m.folder() == Folder.TRASH)
                : m.folder() == Folder.DRAFTS && change.folder() != Folder.TRASH)) {
            throw new MailRuleException("mail.error.move");
        }
        repo.move(letters.stream().map(Message::id).toList(), change.folder(), change.folderId());
    }

    // ------------------------------------------------------------------ новое письмо

    @Transactional
    public long save(HubUserDetails user, Draft draft) {
        Account account = account(user, draft.account());
        String html = MailHtml.safe(draft.html());
        String text = MailHtml.text(html);
        String email = MailAddresses.parse(draft.to()).stream().filter(MailAddresses::valid).findFirst().orElse("").toLowerCase(Locale.ROOT);
        Message existing = draft.id() == null ? null : draft(user, draft.id());
        Message origin = draft.replyTo() == null ? null : message(user, draft.replyTo());
        String name = email.isEmpty() ? "" : people(user, List.of(email)).getOrDefault(email, List.of()).stream().findFirst().map(Person::name)
                .orElse(origin != null && origin.peerEmail().equals(email) && !origin.peerName().isEmpty() ? origin.peerName()
                        : existing != null && existing.peerEmail().equals(email) && !existing.peerName().isEmpty() ? existing.peerName() : email);
        // Ответ остается в цепочке, только если он пишется из того же ящика.
        long thread = existing != null && existing.accountId() == account.id() ? existing.threadId()
                : origin != null && origin.accountId() == account.id() ? origin.threadId() : repo.addThread(account.id());
        Message letter = new Message(existing == null ? 0 : existing.id(), account.id(), thread, Folder.DRAFTS, null, false, name, email,
                draft.to(), draft.cc(), draft.bcc(), draft.subject(), html, text, false, false, LocalDateTime.now());
        if (existing != null) {
            repo.update(letter);
            return existing.id();
        }
        long id = repo.add(letter);
        if (draft.forwardOf() != null) {
            Message source = message(user, draft.forwardOf());
            repo.files(List.of(source.id())).forEach(f -> repo.addFile(id, f.name(), f.storedPath(), f.size(), f.artifactFileId()));
        }
        return id;
    }

    /** Тестовый режим: письмо переходит в "Отправленные", но на почтовый сервер не уходит. */
    @Transactional
    public long send(HubUserDetails user, Draft draft) {
        List<String> all = Stream.of(draft.to(), draft.cc(), draft.bcc()).flatMap(line -> MailAddresses.parse(line).stream()).toList();
        if (MailAddresses.parse(draft.to()).isEmpty()) {
            throw new MailRuleException("mail.needAddress");
        }
        if (all.size() > MAX_RECIPIENTS || !all.stream().allMatch(MailAddresses::valid)) {
            throw new MailRuleException("mail.error.address");
        }
        long id = save(user, draft);
        for (File file : repo.files(List.of(id))) {
            if (file.artifactFileId() != null) {
                material(user, file.artifactFileId());
            }
        }
        repo.move(List.of(id), Folder.SENT, null);
        return id;
    }

    @Transactional
    public void discard(HubUserDetails user, long id) {
        repo.delete(draft(user, id).id());
    }

    private Message draft(HubUserDetails user, long id) {
        Message message = message(user, id);
        if (message.folder() != Folder.DRAFTS) {
            throw new MailRuleException("mail.error.notDraft");
        }
        return message;
    }

    /** Ответ-пример на отправленное письмо (только тестовый режим). */
    @Transactional
    public long exampleReply(HubUserDetails user, long id) {
        Message sent = message(user, id);
        if (sent.incoming() || sent.folder() == Folder.DRAFTS || sent.folder() == Folder.TRASH) {
            throw new MailRuleException("mail.error.notSent");
        }
        return examples.reply(sent);
    }

    // ------------------------------------------------------------------ вложения

    @Transactional
    public FileRef attach(HubUserDetails user, long draft, String name, long size, IoSource source) throws IOException {
        long message = roomForFile(user, draft);
        if (size > MAX_FILE) {
            throw new MailRuleException("mail.error.fileSize");
        }
        if (size == 0) {
            throw new MailRuleException("mail.error.fileEmpty");
        }
        try (InputStream in = source.open()) {
            var stored = storage.store(in);
            return new FileRef(repo.addFile(message, name, stored.key(), stored.size(), null), name, stored.size());
        }
    }

    @FunctionalInterface
    public interface IoSource {
        InputStream open() throws IOException;
    }

    @Transactional
    public FileRef attachMaterial(HubUserDetails user, long draft, long artifactFile) {
        long message = roomForFile(user, draft);
        ArtifactFile file = material(user, artifactFile);
        long id = repo.addFile(message, file.getFileName(), file.getStoredPath(), file.getSizeBytes(), file.getId());
        return new FileRef(id, file.getFileName(), file.getSizeBytes());
    }

    private long roomForFile(HubUserDetails user, long draft) {
        long message = draft(user, draft).id();
        if (repo.files(List.of(message)).size() >= MAX_FILES) {
            throw new MailRuleException("mail.error.fileCount");
        }
        return message;
    }

    /** Клиенту можно отправить только действующий материал внешнего контура. */
    private ArtifactFile material(HubUserDetails user, long id) {
        ArtifactFile file;
        try {
            file = artifacts.fileForDownload(id, user);
        } catch (ArtifactNotFoundException | org.springframework.security.access.AccessDeniedException hidden) {
            throw new MailRuleException("mail.error.material");
        }
        Artifact artifact = file.getVersion().getArtifact();
        if (artifact.getContour() != Contour.EXTERNAL) {
            throw new MailRuleException("mail.error.material");
        }
        return file;
    }

    /** Материалы HUB, которые можно отправить клиенту. */
    public List<Ref> materials(HubUserDetails user, String text) {
        access.require(user);
        var view = materials.search(new ArtifactFilter(null, null, null, null, null, null, null, null, Contour.EXTERNAL.name(), false,
                text.replace("\u0000", ""), null, null, 0), user);
        return view.page().items().stream().filter(a -> view.mainFiles().containsKey(a.getId()))
                .map(a -> new Ref(view.mainFiles().get(a.getId()).getId(), a.getTitle())).limit(20).toList();
    }

    @Transactional
    public void detach(HubUserDetails user, long file) {
        File found = file(user, file);
        draft(user, found.messageId());
        repo.deleteFile(file);
    }

    public File file(HubUserDetails user, long id) {
        access.require(user);
        return repo.file(user.getId(), id).orElseThrow(MailBoxService::notFound);
    }

    public Path path(File file) {
        return storage.resolve(file.storedPath());
    }

    // ------------------------------------------------------------------ связь с CRM

    /** Привязать цепочку к сделке. Без сделки выбор снимается. */
    @Transactional
    public void assignDeal(HubUserDetails user, long messageId, Long deal) {
        Message message = message(user, messageId);
        if (deal != null) {
            deals.deal(user, deal);
        }
        repo.threadDeal(message.threadId(), deal);
    }

    /** Добавить отправителя письма в контакты компании. */
    @Transactional
    public void addContact(HubUserDetails user, long messageId, long company, String name, String position) {
        Message message = message(user, messageId);
        if (message.peerEmail().isEmpty()) {
            throw new MailRuleException("mail.error.address");
        }
        String clean = name.replaceAll("[\\p{Cntrl}\\s]+", " ").strip();
        String job = position.replaceAll("[\\p{Cntrl}\\s]+", " ").strip();
        if (clean.isEmpty() || clean.length() > 200 || job.length() > 200) {
            throw new MailRuleException("mail.error.contact");
        }
        if (people(user, List.of(message.peerEmail())).getOrDefault(message.peerEmail(), List.of()).stream().anyMatch(p -> p.companyId() == company)) {
            throw new MailRuleException("mail.error.contactExists");
        }
        companies.saveContact(user, company, null, new ContactForm(clean, job, message.peerEmail(), "", List.of(), null));
    }

    public List<Ref> companies(HubUserDetails user) {
        return deals.companies(user).stream().map(c -> new Ref(c.id(), c.name())).toList();
    }

    @Transactional(readOnly = true)
    public List<Talk> companyTalks(HubUserDetails user, long company) {
        companies.company(user, company);
        return talks(repo.talks(user.getId(), emails(user, company), null, false, TALKS));
    }

    /** Письма сделки: выбранные вручную и письма контактов компании, если активная сделка у нее одна. */
    @Transactional(readOnly = true)
    public List<Talk> dealTalks(HubUserDetails user, long id) {
        Deal deal = deals.deal(user, id);
        List<String> emails = List.of();
        if (deals.canOpenCompany(user, deal.companyId())) {
            var active = compose.activeDeals(user, deal.companyId());
            if (active.size() == 1 && active.getFirst().id() == id) {
                emails = emails(user, deal.companyId());
            }
        }
        return talks(repo.talks(user.getId(), emails, id, true, TALKS));
    }

    private List<String> emails(HubUserDetails user, long company) {
        return compose.recipients(user, company).stream().map(c -> c.email().strip().toLowerCase(Locale.ROOT)).distinct().toList();
    }

    private static List<Talk> talks(List<Message> last) {
        return last.stream().map(m -> new Talk(m.id(), m.subject(), m.peerName().isEmpty() ? m.peerEmail() : m.peerName(), m.at(), m.incoming())).toList();
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }
}
