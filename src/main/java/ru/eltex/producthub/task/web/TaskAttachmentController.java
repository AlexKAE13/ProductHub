package ru.eltex.producthub.task.web;

import java.io.IOException;
import java.util.List;

import org.springframework.core.io.FileSystemResource;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import ru.eltex.producthub.artifact.storage.FileResponses;
import ru.eltex.producthub.security.HubUserDetails;
import ru.eltex.producthub.task.service.TaskAttachmentService;

@Controller
public class TaskAttachmentController {
    private final TaskAttachmentService attachments;

    public TaskAttachmentController(TaskAttachmentService attachments) { this.attachments = attachments; }

    @PostMapping("/tasks/{id}/attachments")
    public String upload(@PathVariable long id, @RequestParam("file") List<MultipartFile> files,
                         @AuthenticationPrincipal HubUserDetails user, RedirectAttributes redirect) throws IOException {
        if (files.isEmpty() || files.stream().anyMatch(MultipartFile::isEmpty)) {
            redirect.addFlashAttribute("attachmentError", true);
        } else {
            for (MultipartFile file : files) {
                attachments.upload(id, file, user);
            }
        }
        return "redirect:/tasks/" + id;
    }

    @GetMapping("/tasks/{id}/attachments/{fileId}")
    public ResponseEntity<FileSystemResource> download(@PathVariable long id, @PathVariable long fileId,
                                                       @RequestParam(defaultValue = "false") boolean inline,
                                                       @AuthenticationPrincipal HubUserDetails user) throws IOException {
        var file = attachments.get(id, fileId, user);
        return FileResponses.attachment(attachments.path(file), file.name(), file.size(), inline);
    }
}
