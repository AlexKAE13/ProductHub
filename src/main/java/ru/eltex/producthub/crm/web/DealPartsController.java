package ru.eltex.producthub.crm.web;

import java.io.IOException;
import java.util.List;

import jakarta.validation.Valid;

import org.springframework.context.MessageSource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import ru.eltex.producthub.artifact.storage.FileResponses;
import ru.eltex.producthub.crm.domain.DealForms.ItemForm;
import ru.eltex.producthub.crm.domain.DealForms.TermsForm;
import ru.eltex.producthub.crm.repo.DealExtrasRepository.MarketingTarget;
import ru.eltex.producthub.crm.service.DealCommentService;
import ru.eltex.producthub.crm.service.DealService;
import ru.eltex.producthub.crm.service.DealSpecificationService;
import ru.eltex.producthub.crm.service.MarketingEventService;
import ru.eltex.producthub.security.HubUserDetails;

/** Действия в блоках карточки сделки: условия, команда, спецификация, комментарии, мероприятия. */
@Controller
@RequestMapping("/crm/deals/{id}")
public class DealPartsController {

    private final DealService deals;
    private final DealSpecificationService specification;
    private final DealCommentService comments;
    private final MarketingEventService marketing;
    private final MessageSource messages;

    public DealPartsController(DealService deals, DealSpecificationService specification, DealCommentService comments,
                               MarketingEventService marketing, MessageSource messages) {
        this.deals = deals;
        this.specification = specification;
        this.comments = comments;
        this.marketing = marketing;
        this.messages = messages;
    }

    @PostMapping("/terms")
    public String terms(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, @Valid @ModelAttribute TermsForm form,
                        BindingResult validation, @RequestParam(required = false) String back, RedirectAttributes redirect) {
        return act(user, id, back, redirect, validation, () -> deals.setTerms(user, id, form));
    }

    @PostMapping("/team/{member}/role")
    public String role(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, @PathVariable long member,
                       @RequestParam(required = false) Long role, @RequestParam(required = false) String back,
                       RedirectAttributes redirect) {
        return act(user, id, back, redirect, null, () -> deals.changeTeamRole(user, id, member, role));
    }

    @PostMapping("/team/{member}/remove")
    public String removeMember(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, @PathVariable long member,
                               @RequestParam(required = false) String back, RedirectAttributes redirect) {
        return act(user, id, back, redirect, null, () -> deals.removeTeam(user, id, member));
    }

    @PostMapping("/parties/{party}/remove")
    public String removeParty(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, @PathVariable long party,
                              @RequestParam(required = false) String back, RedirectAttributes redirect) {
        return act(user, id, back, redirect, null, () -> deals.removeParty(user, id, party));
    }

    @PostMapping("/items")
    public String addItem(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, @Valid @ModelAttribute ItemForm form,
                          BindingResult validation, @RequestParam(required = false) String back, RedirectAttributes redirect) {
        return act(user, id, back, redirect, validation, () -> specification.add(user, id, form));
    }

    @PostMapping("/items/paste")
    public String pasteItems(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, @RequestParam String text,
                             @RequestParam(required = false) String back, RedirectAttributes redirect) {
        return act(user, id, back, redirect, null, () -> {
            var pasted = specification.paste(user, id, text);
            if (!pasted.rejected().isEmpty()) {
                String lines = String.join(", ", pasted.rejected().stream().limit(20).map(String::valueOf).toList());
                redirect.addFlashAttribute("pasteReport", messages.getMessage("crm.item.pasteReport",
                        new Object[] {pasted.added(), lines}, DealController.RU));
            }
        });
    }

    @PostMapping("/items/{item}")
    public String editItem(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, @PathVariable long item,
                           @RequestParam Integer quantity, @RequestParam(required = false) String note,
                           @RequestParam(required = false) String back, RedirectAttributes redirect) {
        return act(user, id, back, redirect, null, () -> specification.edit(user, id, item, quantity, note));
    }

    @PostMapping("/items/{item}/remove")
    public String removeItem(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, @PathVariable long item,
                             @RequestParam(required = false) String back, RedirectAttributes redirect) {
        return act(user, id, back, redirect, null, () -> specification.remove(user, id, item));
    }

    @PostMapping("/comments")
    public String addComment(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                             @RequestParam(required = false) String text, @RequestParam(required = false) List<MultipartFile> files,
                             @RequestParam(required = false) String back, RedirectAttributes redirect) {
        return act(user, id, back, redirect, null, () -> comments.add(user, id, text, files));
    }

    @PostMapping("/comments/{comment}")
    public String editComment(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, @PathVariable long comment,
                              @RequestParam(required = false) String text, @RequestParam(required = false) String back,
                              RedirectAttributes redirect) {
        return act(user, id, back, redirect, null, () -> comments.edit(user, id, comment, text));
    }

    @PostMapping("/comments/{comment}/remove")
    public String removeComment(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, @PathVariable long comment,
                                @RequestParam(required = false) String back, RedirectAttributes redirect) {
        return act(user, id, back, redirect, null, () -> comments.remove(user, id, comment));
    }

    @GetMapping("/files/{file}")
    public ResponseEntity<FileSystemResource> file(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id,
                                                   @PathVariable long file, @RequestParam(defaultValue = "false") boolean inline)
            throws IOException {
        var found = comments.file(user, id, file);
        return FileResponses.attachment(comments.path(found), found.fileName(), found.fileSize(), inline);
    }

    @PostMapping("/marketing")
    public String linkMarketing(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, @RequestParam long event,
                                @RequestParam(required = false) String back, RedirectAttributes redirect) {
        return act(user, id, back, redirect, null, () -> marketing.link(user, MarketingTarget.DEAL, id, event));
    }

    @PostMapping("/marketing/{event}/remove")
    public String unlinkMarketing(@AuthenticationPrincipal HubUserDetails user, @PathVariable long id, @PathVariable long event,
                                  @RequestParam(required = false) String back, RedirectAttributes redirect) {
        return act(user, id, back, redirect, null, () -> marketing.unlink(user, MarketingTarget.DEAL, id, event));
    }

    private String act(HubUserDetails user, long id, String back, RedirectAttributes redirect, BindingResult validation,
                       Runnable operation) {
        if (validation != null && validation.hasErrors()) {
            deals.deal(user, id);
            redirect.addFlashAttribute("error", "crm.error.fields");
            return DealController.redirect(id, back);
        }
        return DealController.action(id, back, redirect, operation);
    }
}
