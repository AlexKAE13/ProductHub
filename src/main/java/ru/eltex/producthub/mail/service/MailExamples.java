package ru.eltex.producthub.mail.service;

import java.time.LocalDateTime;
import java.util.Locale;

import org.springframework.stereotype.Component;

import ru.eltex.producthub.mail.domain.MailBox.AccountForm;
import ru.eltex.producthub.mail.domain.MailBox.Folder;
import ru.eltex.producthub.mail.domain.MailBox.Message;
import ru.eltex.producthub.mail.domain.MailHtml;
import ru.eltex.producthub.mail.repo.MailBoxRepository;
import ru.eltex.producthub.security.HubUserDetails;

/** Примеры писем тестового режима. Люди и адреса вымышлены. При подключении почтового сервера класс удаляется. */
@Component
class MailExamples {

    private final MailBoxRepository repo;

    MailExamples(MailBoxRepository repo) {
        this.repo = repo;
    }

    void create(HubUserDetails user) {
        LocalDateTime now = LocalDateTime.now().withSecond(0).withNano(0);
        long outer = repo.addAccount(user.getId(), new AccountForm("Внешняя почта", "user@example.test", user.getFullName()));
        long local = repo.addAccount(user.getId(), new AccountForm("Локальная почта", "user@local.test", user.getFullName()));
        repo.addFolder(outer, "Тендеры");

        long offer = repo.addThread(outer);
        add(outer, offer, false, "Игорь Савельев", "saveliev@vector.example", "Коммерческое предложение", now.minusDays(4), false, false,
                "Игорь, добрый день!\n\nНаправляю коммерческое предложение.\n\n" + user.getFullName());
        add(outer, offer, true, "Игорь Савельев", "saveliev@vector.example", "Re: Коммерческое предложение", now.minusMinutes(50), true, false,
                "Добрый день!\n\nПосмотрели предложение, в целом подходит. Есть два вопроса:\n1. Можно ли заменить часть коммутаторов на модели с PoE?\n"
                        + "2. Какой срок поставки, если разместим заказ в январе?\n\nИгорь Савельев");
        add(outer, repo.addThread(outer), true, "Ольга Миронова", "mironova@vector.example", "Реквизиты для договора", now.minusHours(2), true, false,
                "Здравствуйте!\n\nПришлите, пожалуйста, ваши реквизиты и проект договора. Хотим успеть согласовать до конца недели.\n\nС уважением,\nОльга Миронова");
        add(outer, repo.addThread(outer), true, "Мария Егорова", "egorova@sever.example", "Тестовый образец точки доступа", now.minusDays(1), true, false,
                "Добрый день!\n\nМожно ли получить образец точки доступа на тестирование на две недели? Планируем пилот в одном из офисов.\n\nМария Егорова");
        add(outer, repo.addThread(outer), true, "Павел Климов", "klimov@vector.example", "Вопрос по настройке VLAN", now.minusDays(1).minusHours(5), false, true,
                "Подскажите, есть ли пример настройки VLAN для схемы из предложения?\n\nПавел");
        add(local, repo.addThread(local), true, "Сергей Лапин", "lapin@local.test", "Планерка перенесена на 15:00", now.minusHours(3), false, false,
                "Коллеги, планерку сегодня переносим на 15:00. Повестка прежняя.");
        add(local, repo.addThread(local), true, "Трекер задач", "tracker@local.test", "Задача обновлена: проверка требований", now.minusDays(1), true, false,
                "Статус изменился: в работе.\nСрок: 15 января.");
    }

    /** Ответ собеседника на отправленное письмо: без сервера так проверяются входящие и карточки CRM. */
    long reply(Message sent) {
        return add(sent.accountId(), sent.threadId(), true, sent.peerName(), sent.peerEmail(),
                sent.subject().toLowerCase(Locale.ROOT).startsWith("re:") ? sent.subject() : cut("Re: " + sent.subject()),
                LocalDateTime.now(), true, false, "Добрый день!\n\nСпасибо, письмо получили. Когда сможете созвониться?\n\n" + sent.peerName());
    }

    private static String cut(String subject) {
        return subject.length() > 300 ? subject.substring(0, 300) : subject;
    }

    private long add(long account, long thread, boolean incoming, String name, String email, String subject, LocalDateTime at,
                     boolean unread, boolean flagged, String text) {
        String own = repo.addressOf(account);
        return repo.add(new Message(0, account, thread, incoming ? Folder.INBOX : Folder.SENT, null, incoming, name, email,
                incoming ? own : email, "", "", subject, MailHtml.fromText(text), text, unread, flagged, at));
    }
}
