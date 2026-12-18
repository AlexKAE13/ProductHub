package ru.eltex.producthub.security;

import java.util.List;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import com.unboundid.ldap.listener.InMemoryDirectoryServer;
import com.unboundid.ldap.listener.InMemoryDirectoryServerConfig;
import com.unboundid.ldap.listener.InMemoryListenerConfig;

/**
 * Тестовый каталог LDAP в памяти с готовыми учетными записями. Только профиль dev, только для проверки входа:
 * данные не сохраняются, пароль у всех Test1234. В prod не создается.
 */
@Component
@Profile("dev")
@ConditionalOnProperty(name = "producthub.ldap.embedded", havingValue = "true")
public class EmbeddedTestLdap implements InitializingBean, DisposableBean {

    public static final String BASE = "dc=example,dc=local";
    public static final String PASSWORD = "Test1234";

    /** логин, имя, группа (null - без группы HUB, вход закрыт) */
    record Account(String uid, String name, String group) {
    }

    static final List<Account> ACCOUNTS = List.of(
            new Account("product", "Тест Продакт", "hub-product"),
            new Account("kuznetsov", "Александр Кузнецов", "hub-product"),
            new Account("service", "Тест Сервис-центр", "hub-service"),
            new Account("sales", "Тест Продажи", "hub-sales"),
            new Account("sales1", "Тест Продажи 1", "hub-sales"),
            new Account("rnd", "Тест РнД", "hub-rnd"),
            new Account("head", "Тест Руководитель", "hub-head"),
            new Account("moiseev", "Михаил Моисеев", "hub-head"),
            new Account("admin", "Тест Администратор", "hub-admin"),
            new Account("admin1", "Тест Администратор 1", "hub-admin"),
            new Account("outsider", "Посторонний (без групп HUB)", null));

    private final int port;
    private InMemoryDirectoryServer server;

    public EmbeddedTestLdap(@Value("${producthub.ldap.embedded-port:10389}") int port) {
        this.port = port;
    }

    @Override
    public void afterPropertiesSet() throws Exception {
        InMemoryDirectoryServerConfig config = new InMemoryDirectoryServerConfig(BASE);
        config.setListenerConfigs(InMemoryListenerConfig.createLDAPConfig("test", java.net.InetAddress.getLoopbackAddress(), port, null));
        config.setSchema(null);
        server = new InMemoryDirectoryServer(config);
        server.add("dn: " + BASE, "objectClass: top", "objectClass: domain", "dc: example");
        server.add("dn: ou=people," + BASE, "objectClass: top", "objectClass: organizationalUnit", "ou: people");
        server.add("dn: ou=groups," + BASE, "objectClass: top", "objectClass: organizationalUnit", "ou: groups");
        for (Account a : ACCOUNTS) {
            String surname = a.name().substring(a.name().lastIndexOf(' ') + 1);
            server.add("dn: uid=" + a.uid() + ",ou=people," + BASE, "objectClass: top", "objectClass: person",
                    "objectClass: organizationalPerson", "objectClass: inetOrgPerson", "uid: " + a.uid(), "cn: " + a.name(),
                    "sn: " + surname, "mail: " + a.uid() + "@example.local", "userPassword: " + PASSWORD);
        }
        for (String group : ACCOUNTS.stream().map(Account::group).filter(g -> g != null).distinct().toList()) {
            List<String> lines = new java.util.ArrayList<>(List.of("dn: cn=" + group + ",ou=groups," + BASE, "objectClass: top",
                    "objectClass: groupOfNames", "cn: " + group));
            ACCOUNTS.stream().filter(a -> group.equals(a.group()))
                    .forEach(a -> lines.add("member: uid=" + a.uid() + ",ou=people," + BASE));
            server.add(lines.toArray(String[]::new));
        }
        server.startListening();
    }

    @Override
    public void destroy() {
        if (server != null) {
            server.shutDown(true);
        }
    }
}
