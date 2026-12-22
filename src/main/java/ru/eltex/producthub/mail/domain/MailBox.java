package ru.eltex.producthub.mail.domain;

import java.time.LocalDateTime;
import java.util.List;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Данные почтового ящика внутри HUB. */
public final class MailBox {

    private MailBox() {
    }

    public enum Folder {
        INBOX, DRAFTS, SENT, ARCHIVE, TRASH, CUSTOM
    }

    public enum Action {
        READ, UNREAD, FLAG, UNFLAG, MOVE
    }

    public record Account(long id, String name, String email, String signature) {
    }

    public record AccountForm(@NotBlank @Size(max = 120) String name, @NotBlank @Email @Size(max = 200) String email,
                              @Size(max = 2000) String signature) {
        public AccountForm {
            name = clean(name);
            email = clean(email);
            signature = signature == null ? "" : signature.replace("\u0000", "").replace("\r\n", "\n").strip();
        }
    }

    public record CustomFolder(long id, long accountId, String name) {
    }

    public record Count(long accountId, Folder folder, Long folderId, long total, long unread) {
    }

    public record Boxes(List<Account> accounts, List<CustomFolder> folders, List<Count> counts) {
    }

    public record Message(long id, long accountId, long threadId, Folder folder, Long folderId, boolean incoming, String peerName,
                          String peerEmail, String to, String cc, String bcc, String subject, String html, String text,
                          boolean unread, boolean flagged, LocalDateTime at) {
    }

    public record File(long id, long messageId, String name, String storedPath, long size, Long artifactFileId) {
    }

    /** Строка списка: последнее письмо цепочки в папке. */
    public record Row(long id, String name, String email, String subject, String preview, LocalDateTime at, boolean unread,
                      boolean flagged, boolean files, long size, String company) {
    }

    public record Rows(List<Row> rows, boolean more) {
    }

    /** Условия списка. folderId задан только для своих папок. */
    public record Query(@NotNull Long account, @NotNull Folder folder, Long folderId, @Size(max = 200) String q,
                        @Size(max = 20) String filter, Integer offset) {
        public Query {
            q = clean(q);
            filter = clean(filter);
            offset = offset == null ? 0 : Math.max(0, offset);
        }
    }

    /** Письмо из редактора. Черновик может быть неполным, адреса проверяются при отправке. */
    public record Draft(Long id, @NotNull Long account, @Size(max = 4000) String to, @Size(max = 4000) String cc,
                        @Size(max = 4000) String bcc, @Size(max = 300) String subject, @Size(max = 200000) String html,
                        Long replyTo, Long forwardOf) {
        public Draft {
            to = clean(to);
            cc = clean(cc);
            bcc = clean(bcc);
            subject = clean(subject);
            html = html == null ? "" : html.replace("\u0000", "");
        }
    }

    /** Действие над письмами. Обычно действует на всю цепочку в этой папке, exact - только на указанные письма (отмена). */
    public record Change(@NotNull @Size(min = 1, max = 500) List<@NotNull Long> ids, @NotNull Action action, Folder folder, Long folderId,
                         Boolean exact) {
        public Change {
            exact = Boolean.TRUE.equals(exact);
        }
    }

    /** Где письмо лежало до переноса: нужно для отмены. */
    public record Place(long id, Folder folder, Long folderId) {
    }

    public record Ref(long id, String name) {
    }

    public record FileRef(long id, String name, long size) {
    }

    public record Letter(long id, Folder folder, boolean incoming, String name, String email, String to, String cc, String bcc,
                         String subject, String html, boolean unread, boolean flagged, LocalDateTime at, List<FileRef> files) {
    }

    /** Открытая цепочка: письма от новых к старым и связь с CRM. */
    public record Conversation(long id, long account, Long folderId, List<Letter> letters, List<Ref> companies, List<Ref> deals, Ref deal,
                               boolean chosen, boolean unknown) {
    }

    /** Строка блока "Переписка" в карточке компании или сделки. */
    public record Talk(long messageId, String subject, String name, LocalDateTime at, boolean incoming) {
    }

    /** Нарушено правило работы с письмом. Код - ключ текста для пользователя. */
    public static class MailRuleException extends RuntimeException {
        public MailRuleException(String code) {
            super(code);
        }
    }

    static String clean(String value) {
        return value == null ? "" : value.replaceAll("[\\p{Cntrl}\\s]+", " ").strip();
    }
}
