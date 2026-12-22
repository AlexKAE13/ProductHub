package ru.eltex.producthub.mail.domain;

/** Шаблон письма. Без владельца - общий шаблон команды. */
public record MailTemplate(long id, Long ownerId, String name, String subject, String body) {

    public boolean shared() {
        return ownerId == null;
    }
}
