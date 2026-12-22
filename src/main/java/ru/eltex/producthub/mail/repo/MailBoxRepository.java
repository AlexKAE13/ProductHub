package ru.eltex.producthub.mail.repo;

import java.sql.Timestamp;
import java.sql.Types;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import ru.eltex.producthub.mail.domain.MailBox.Account;
import ru.eltex.producthub.mail.domain.MailBox.AccountForm;
import ru.eltex.producthub.mail.domain.MailBox.Count;
import ru.eltex.producthub.mail.domain.MailBox.CustomFolder;
import ru.eltex.producthub.mail.domain.MailBox.File;
import ru.eltex.producthub.mail.domain.MailBox.Folder;
import ru.eltex.producthub.mail.domain.MailBox.Message;
import ru.eltex.producthub.mail.domain.MailBox.Query;

/** Ящики и письма. Каждый запрос ограничен владельцем ящика. */
@Repository
public class MailBoxRepository {

    private static final RowMapper<Message> MESSAGE = (rs, n) -> new Message(rs.getLong("id"), rs.getLong("account_id"),
            rs.getLong("thread_id"), Folder.valueOf(rs.getString("folder")), rs.getObject("folder_id", Long.class),
            rs.getBoolean("incoming"), rs.getString("peer_name"), rs.getString("peer_email"), rs.getString("to_line"),
            rs.getString("cc_line"), rs.getString("bcc_line"), rs.getString("subject"), rs.getString("body_html"),
            rs.getString("body_text"), rs.getBoolean("unread"), rs.getBoolean("flagged"), rs.getTimestamp("sent_at").toLocalDateTime());
    private static final RowMapper<File> FILE = (rs, n) -> new File(rs.getLong("id"), rs.getLong("message_id"), rs.getString("name"),
            rs.getString("stored_path"), rs.getLong("size_bytes"), rs.getObject("artifact_file_id", Long.class));
    private static final String OWNED = """
            from mail_message m join mail_account o on o.id = m.account_id
            where o.user_id = :user and o.deleted = false and m.deleted = false
            """;
    /** Письма той же цепочки в той же папке. */
    private static final String SAME = """
            s.thread_id = m.thread_id and s.folder = m.folder and coalesce(s.folder_id, 0) = coalesce(m.folder_id, 0) and s.deleted = false
            """;

    /** Письмо списка и сводка по его цепочке. */
    public record Listed(Message message, boolean unread, boolean flagged, boolean files, long size) {
    }

    private final JdbcClient db;

    public MailBoxRepository(JdbcClient db) {
        this.db = db;
    }

    public void lockUser(long user) {
        db.sql("select id from app_user where id = :id for update").param("id", user).query(Long.class).single();
    }

    /** Был ли у пользователя хоть один ящик, включая удаленные: примеры создаются только один раз. */
    public boolean hadAccount(long user) {
        return db.sql("select count(*) from mail_account where user_id = :user").param("user", user).query(Long.class).single() > 0;
    }

    public List<Account> accounts(long user) {
        return db.sql("select id, name, email, signature from mail_account where user_id = :user and deleted = false order by id")
                .param("user", user).query(Account.class).list();
    }

    public long addAccount(long user, AccountForm form) {
        return insert(db.sql("insert into mail_account (user_id, name, email, signature) values (:user, :name, :email, :signature)")
                .param("user", user).param("name", form.name()).param("email", form.email()).param("signature", form.signature()));
    }

    public String addressOf(long account) {
        return db.sql("select email from mail_account where id = :id").param("id", account).query(String.class).single();
    }

    public void updateAccount(long id, AccountForm form) {
        db.sql("update mail_account set name = :name, email = :email, signature = :signature where id = :id")
                .param("name", form.name()).param("email", form.email()).param("signature", form.signature()).param("id", id).update();
    }

    public void deleteAccount(long id) {
        db.sql("update mail_account set deleted = true where id = :id").param("id", id).update();
    }

    public List<CustomFolder> folders(long user) {
        return db.sql("""
                select f.id, f.account_id, f.name from mail_folder f join mail_account a on a.id = f.account_id
                where a.user_id = :user and a.deleted = false and f.deleted = false order by lower(f.name), f.id
                """).param("user", user).query(CustomFolder.class).list();
    }

    public long addFolder(long account, String name) {
        return insert(db.sql("insert into mail_folder (account_id, name) values (:account, :name)").param("account", account).param("name", name));
    }

    public void renameFolder(long id, String name) {
        db.sql("update mail_folder set name = :name where id = :id").param("name", name).param("id", id).update();
    }

    /** Письма удаленной папки возвращаются во входящие. */
    public void deleteFolder(long id) {
        db.sql("update mail_message set folder = 'INBOX', folder_id = null where folder_id = :id").param("id", id).update();
        db.sql("update mail_folder set deleted = true where id = :id").param("id", id).update();
    }

    public List<Count> counts(long user) {
        return db.sql("select m.account_id, m.folder, m.folder_id, count(*) total, sum(case when m.unread then 1 else 0 end) unread "
                + OWNED + " group by m.account_id, m.folder, m.folder_id").param("user", user).query(Count.class).list();
    }

    public List<String> peers(long account) {
        return db.sql("select distinct peer_email from mail_message where account_id = :account and deleted = false and peer_email <> ''")
                .param("account", account).query(String.class).list();
    }

    /** Одна строка на цепочку: последнее письмо в папке. clients - адреса клиентов, если нужен только этот отбор. */
    public List<Listed> list(long user, Query query, Collection<String> clients, int limit) {
        String q = query.q().toLowerCase(Locale.ROOT).replace("!", "!!").replace("%", "!%").replace("_", "!_");
        StringBuilder sql = new StringBuilder("select m.*, ")
                .append("(select count(*) from mail_message s where ").append(SAME).append(" and s.unread = true) unread_count, ")
                .append("(select count(*) from mail_message s where ").append(SAME).append(" and s.flagged = true) flagged_count, ")
                .append("(select count(*) from mail_file f join mail_message s on s.id = f.message_id where f.deleted = false and ").append(SAME)
                .append(") file_count, ")
                .append("(select count(*) from mail_message s where s.thread_id = m.thread_id and s.deleted = false ")
                .append("and (s.folder = m.folder or s.folder not in ('TRASH', 'DRAFTS'))) thread_size ").append(OWNED)
                .append(" and m.account_id = :account and m.folder = :folder and coalesce(m.folder_id, 0) = :folderId")
                .append(" and not exists (select 1 from mail_message s where ").append(SAME)
                .append(" and (s.sent_at > m.sent_at or (s.sent_at = m.sent_at and s.id > m.id)))");
        if (!q.isEmpty()) {
            sql.append(" and exists (select 1 from mail_message s where ").append(SAME)
                    .append(" and (lower(s.subject) like :q escape '!' or lower(s.peer_name) like :q escape '!' or lower(s.peer_email) like :q escape '!'")
                    .append(" or lower(s.to_line) like :q escape '!' or lower(s.body_text) like :q escape '!'))");
        }
        if ("unread".equals(query.filter())) {
            sql.append(" and exists (select 1 from mail_message s where ").append(SAME).append(" and s.unread = true)");
        } else if ("flagged".equals(query.filter())) {
            sql.append(" and exists (select 1 from mail_message s where ").append(SAME).append(" and s.flagged = true)");
        } else if ("client".equals(query.filter())) {
            if (clients.isEmpty()) {
                return List.of();
            }
            sql.append(" and m.peer_email in (:clients)");
        }
        var statement = db.sql(sql.append(" order by m.sent_at desc, m.id desc limit :limit offset :offset").toString())
                .param("user", user).param("account", query.account()).param("folder", query.folder().name())
                .param("folderId", query.folderId() == null ? 0 : query.folderId()).param("limit", limit).param("offset", query.offset());
        if (!q.isEmpty()) {
            statement = statement.param("q", "%" + q + "%");
        }
        if ("client".equals(query.filter())) {
            statement = statement.param("clients", clients);
        }
        return statement.query((rs, n) -> new Listed(MESSAGE.mapRow(rs, n), rs.getLong("unread_count") > 0,
                rs.getLong("flagged_count") > 0, rs.getLong("file_count") > 0, rs.getLong("thread_size"))).list();
    }

    public Optional<Message> message(long user, long id) {
        return db.sql("select m.* " + OWNED + " and m.id = :id").param("user", user).param("id", id).query(MESSAGE).optional();
    }

    public List<Message> messages(long user, Collection<Long> ids) {
        return db.sql("select m.* " + OWNED + " and m.id in (:ids)").param("user", user).param("ids", ids).query(MESSAGE).list();
    }

    public List<Message> thread(long user, long thread) {
        return db.sql("select m.* " + OWNED + " and m.thread_id = :thread order by m.sent_at desc, m.id desc").param("user", user)
                .param("thread", thread).query(MESSAGE).list();
    }

    /** Те же письма и остальные письма их цепочек в тех же папках. */
    public List<Message> withThreads(long user, Collection<Long> ids) {
        return db.sql("select m.* " + OWNED + " and exists (select 1 from mail_message s where s.id in (:ids) and " + SAME + ")")
                .param("user", user).param("ids", ids).query(MESSAGE).list();
    }

    public void mark(Collection<Long> ids, String column, boolean value) {
        if (!column.equals("unread") && !column.equals("flagged")) {
            throw new IllegalArgumentException(column);
        }
        db.sql("update mail_message set " + column + " = :value where id in (:ids)").param("value", value).param("ids", ids).update();
    }

    public void move(Collection<Long> ids, Folder folder, Long folderId) {
        db.sql("update mail_message set folder = :folder, folder_id = :folderId where id in (:ids)").param("folder", folder.name())
                .param("folderId", folderId, Types.BIGINT).param("ids", ids).update();
    }

    public long addThread(long account) {
        return insert(db.sql("insert into mail_thread (account_id) values (:account)").param("account", account));
    }

    public Optional<Long> threadDeal(long thread) {
        // Пустая сделка - это null в столбце, поэтому берем список
        return db.sql("select deal_id from mail_thread where id = :id and deal_id is not null").param("id", thread).query(Long.class).optional();
    }

    public void threadDeal(long thread, Long deal) {
        db.sql("update mail_thread set deal_id = :deal where id = :id").param("deal", deal, Types.BIGINT).param("id", thread).update();
    }

    /** Новое письмо. Номер в m не используется. */
    public long add(Message m) {
        return insert(values(db.sql("""
                insert into mail_message (account_id, thread_id, folder, folder_id, incoming, peer_name, peer_email, to_line, cc_line,
                    bcc_line, subject, body_html, body_text, unread, flagged, sent_at)
                values (:account, :thread, :folder, :folderId, :incoming, :peerName, :peerEmail, :to, :cc, :bcc, :subject, :html, :text,
                    :unread, :flagged, :at)
                """), m).param("thread", m.threadId()).param("incoming", m.incoming()).param("unread", m.unread()).param("flagged", m.flagged()));
    }

    public void update(Message m) {
        values(db.sql("""
                update mail_message set account_id = :account, thread_id = :thread, folder = :folder, folder_id = :folderId, peer_name = :peerName,
                    peer_email = :peerEmail, to_line = :to, cc_line = :cc, bcc_line = :bcc, subject = :subject, body_html = :html,
                    body_text = :text, sent_at = :at where id = :id
                """), m).param("thread", m.threadId()).param("id", m.id()).update();
    }

    private static JdbcClient.StatementSpec values(JdbcClient.StatementSpec sql, Message m) {
        return sql.param("account", m.accountId()).param("folder", m.folder().name()).param("folderId", m.folderId(), Types.BIGINT)
                .param("peerName", m.peerName()).param("peerEmail", m.peerEmail()).param("to", m.to()).param("cc", m.cc())
                .param("bcc", m.bcc()).param("subject", m.subject()).param("html", m.html()).param("text", m.text())
                .param("at", Timestamp.valueOf(m.at()));
    }

    public void delete(long id) {
        db.sql("update mail_message set deleted = true where id = :id").param("id", id).update();
    }

    public List<File> files(Collection<Long> messages) {
        return messages.isEmpty() ? List.of() : db.sql("select * from mail_file where deleted = false and message_id in (:ids) order by id")
                .param("ids", messages).query(FILE).list();
    }

    public Optional<File> file(long user, long id) {
        return db.sql("select f.* from mail_file f join mail_message m on m.id = f.message_id join mail_account o on o.id = m.account_id "
                        + "where f.id = :id and f.deleted = false and m.deleted = false and o.deleted = false and o.user_id = :user")
                .param("id", id).param("user", user).query(FILE).optional();
    }

    public long addFile(long message, String name, String path, long size, Long artifactFile) {
        return insert(db.sql("""
                insert into mail_file (message_id, name, stored_path, size_bytes, artifact_file_id) values (:message, :name, :path, :size, :artifact)
                """).param("message", message).param("name", name).param("path", path).param("size", size)
                .param("artifact", artifactFile, Types.BIGINT));
    }

    public void deleteFile(long id) {
        db.sql("update mail_file set deleted = true where id = :id").param("id", id).update();
    }

    /**
     * Последние письма цепочек с этими собеседниками или с этой сделкой, без черновиков и удаленных.
     * unassigned = true оставляет по адресам только цепочки, для которых сделка не выбрана.
     */
    public List<Message> talks(long user, Collection<String> emails, Long deal, boolean unassigned, int limit) {
        String live = "s.deleted = false and s.folder not in ('DRAFTS', 'TRASH')";
        String byEmail = emails.isEmpty() ? "1 = 0" : "exists (select 1 from mail_message s where s.thread_id = m.thread_id and " + live
                + " and s.peer_email in (:emails))" + (unassigned ? " and t.deal_id is null" : "");
        var statement = db.sql("select m.* from mail_message m join mail_account o on o.id = m.account_id join mail_thread t on t.id = m.thread_id "
                        + "where o.user_id = :user and o.deleted = false and m.deleted = false and m.folder not in ('DRAFTS', 'TRASH') and (("
                        + byEmail + ") or t.deal_id = :deal) and not exists (select 1 from mail_message s where s.thread_id = m.thread_id and " + live
                        + " and (s.sent_at > m.sent_at or (s.sent_at = m.sent_at and s.id > m.id))) order by m.sent_at desc, m.id desc limit :limit")
                .param("user", user).param("deal", deal, Types.BIGINT).param("limit", limit);
        if (!emails.isEmpty()) {
            statement = statement.param("emails", emails);
        }
        return statement.query(MESSAGE).list();
    }

    private static long insert(JdbcClient.StatementSpec statement) {
        var key = new GeneratedKeyHolder();
        statement.update(key, "id");
        return key.getKeyAs(Long.class) == null ? 0 : key.getKeyAs(Long.class);
    }
}
