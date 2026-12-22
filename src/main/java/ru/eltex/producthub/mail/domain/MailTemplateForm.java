package ru.eltex.producthub.mail.domain;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record MailTemplateForm(@NotBlank @Size(max = 120) String name, @Size(max = 300) String subject,
                               @Size(max = 8000) String body, Boolean shared) {

    public MailTemplateForm {
        name = name == null ? "" : name.strip();
        // Перенос строки в теме недопустим: тема уходит в заголовок письма.
        subject = subject == null ? "" : subject.replaceAll("\\s+", " ").strip();
        body = body == null ? "" : body.replace("\r\n", "\n").strip();
        shared = Boolean.TRUE.equals(shared);
    }
}
