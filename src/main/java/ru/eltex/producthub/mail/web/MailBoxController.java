package ru.eltex.producthub.mail.web;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import jakarta.validation.Valid;

import org.springframework.context.MessageSource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import ru.eltex.producthub.artifact.service.IncomingFile;
import ru.eltex.producthub.crm.repo.AddressBookRepository.Person;
import ru.eltex.producthub.mail.domain.MailBox.Boxes;
import ru.eltex.producthub.mail.domain.MailBox.Change;
import ru.eltex.producthub.mail.domain.MailBox.Conversation;
import ru.eltex.producthub.mail.domain.MailBox.Draft;
import ru.eltex.producthub.mail.domain.MailBox.FileRef;
import ru.eltex.producthub.mail.domain.MailBox.MailRuleException;
import ru.eltex.producthub.mail.domain.MailBox.Place;
import ru.eltex.producthub.mail.domain.MailBox.Query;
import ru.eltex.producthub.mail.domain.MailBox.Ref;
import ru.eltex.producthub.mail.domain.MailBox.Rows;
import ru.eltex.producthub.mail.service.MailBoxService;
import ru.eltex.producthub.security.HubUserDetails;

/** Данные вкладки "Почта" для mail-client.js. */
@RestController
@RequestMapping("/mail/box")
public class MailBoxController {

    private final MailBoxService service;
    private final MessageSource messages;

    public MailBoxController(MailBoxService service, MessageSource messages) {
        this.service = service;
        this.messages = messages;
    }

    @ExceptionHandler(MailRuleException.class)
    @ResponseStatus(HttpStatus.UNPROCESSABLE_ENTITY)
    public Map<String, String> rule(MailRuleException e) {
        return Map.of("error", messages.getMessage(e.getMessage(), null, Locale.of("ru")));
    }

    @GetMapping
    public Boxes boxes(@AuthenticationPrincipal HubUserDetails user) {
        return service.boxes(user);
    }

    @GetMapping("/letters")
    public Rows letters(@AuthenticationPrincipal HubUserDetails user, @Valid @ModelAttribute Query query) {
        return service.rows(user, query);
    }

    @GetMapping("/letters/{id}")
    public Conversation letter(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id) {
        return service.conversation(user, id);
    }

    @PostMapping("/letters")
    public List<Place> change(@AuthenticationPrincipal HubUserDetails user, @Valid @RequestBody Change change) {
        return service.change(user, change);
    }

    @PostMapping("/letters/{id}/deal")
    public Conversation deal(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, @RequestParam(required = false) Long deal) {
        service.assignDeal(user, id, deal);
        return service.conversation(user, id);
    }

    @PostMapping("/letters/{id}/contact")
    public Conversation contact(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, @RequestParam long company,
                                @RequestParam String name, @RequestParam(defaultValue = "") String position) {
        service.addContact(user, id, company, name, position);
        return service.conversation(user, id);
    }

    @PostMapping("/letters/{id}/example-reply")
    public Map<String, Long> exampleReply(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id) {
        return Map.of("id", service.exampleReply(user, id));
    }

    @PostMapping("/drafts")
    public Map<String, Long> save(@AuthenticationPrincipal HubUserDetails user, @Valid @RequestBody Draft draft) {
        return Map.of("id", service.save(user, draft));
    }

    @PostMapping("/send")
    public Map<String, Long> send(@AuthenticationPrincipal HubUserDetails user, @Valid @RequestBody Draft draft) {
        return Map.of("id", service.send(user, draft));
    }

    @PostMapping("/drafts/{id}/delete")
    public void discard(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id) {
        service.discard(user, id);
    }

    @PostMapping("/drafts/{id}/files")
    public FileRef attach(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, @RequestParam("file") MultipartFile file)
            throws IOException {
        return service.attach(user, id, IncomingFile.safeName(file.getOriginalFilename(), "file"), file.getSize(), file::getInputStream);
    }

    @PostMapping("/drafts/{id}/materials")
    public FileRef material(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, @RequestParam long file) {
        return service.attachMaterial(user, id, file);
    }

    @PostMapping("/files/{id}/delete")
    public void detach(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id) {
        service.detach(user, id);
    }

    /** Вложение всегда скачивается: файл мог прийти от постороннего отправителя. */
    @GetMapping("/files/{id}")
    public ResponseEntity<FileSystemResource> file(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id) {
        var file = service.file(user, id);
        var resource = new FileSystemResource(service.path(file));
        if (!resource.exists()) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM).contentLength(file.size())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(file.name(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff").body(resource);
    }

    @PostMapping("/folders")
    public Map<String, Long> addFolder(@AuthenticationPrincipal HubUserDetails user, @RequestParam long account, @RequestParam String name) {
        return Map.of("id", service.addFolder(user, account, name));
    }

    @PostMapping("/folders/{id}")
    public void renameFolder(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, @RequestParam String name) {
        service.renameFolder(user, id, name);
    }

    @PostMapping("/folders/{id}/delete")
    public void deleteFolder(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id) {
        service.deleteFolder(user, id);
    }

    @GetMapping("/people")
    public List<Person> people(@AuthenticationPrincipal HubUserDetails user, @RequestParam(defaultValue = "") String q) {
        return service.suggest(user, q);
    }

    @GetMapping("/companies")
    public List<Ref> companies(@AuthenticationPrincipal HubUserDetails user) {
        return service.companies(user);
    }

    @GetMapping("/materials")
    public List<Ref> materials(@AuthenticationPrincipal HubUserDetails user, @RequestParam(defaultValue = "") String q) {
        return service.materials(user, q);
    }
}
