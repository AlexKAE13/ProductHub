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
 * данные не сохраняются, пароль Test1234 (учетки из письма-приглашения - Test123). В prod не создается.
 */
@Component
@Profile("dev")
@ConditionalOnProperty(name = "producthub.ldap.embedded", havingValue = "true")
public class EmbeddedTestLdap implements InitializingBean, DisposableBean {

    public static final String BASE = "dc=example,dc=local";
    public static final String PASSWORD = "Test1234";
    public static final String INVITED_PASSWORD = "Test123";

    /** логин, имя, группа (null - без группы HUB, вход закрыт) */
    record Account(String uid, String name, String group, String password) {
        Account(String uid, String name, String group) {
            this(uid, name, group, PASSWORD);
        }
    }

    /** Учетки из письма-приглашения к тестированию (логин имя.фамилия, пароль Test123). Роли в письме не указаны. */
    private static Account invited(String uid, String group) {
        String[] p = uid.split("\\.");
        String name = p.length == 2 ? cap(p[0]) + " " + cap(p[1]) : cap(uid);
        return new Account(uid, name, group, INVITED_PASSWORD);
    }

    private static String cap(String s) {
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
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
            new Account("outsider", "Посторонний (без групп HUB)", null),
            // владельцы SKU по семействам (application.yml) - продакты, руководитель - HEAD, остальные - продажи
            invited("aleksandr.kuznetcov", "hub-product"), invited("smith", "hub-product"), invited("aleksandr.osokin", "hub-product"), invited("olga.nagornova", "hub-product"),
            invited("roman.polukhin", "hub-product"), invited("nikita.litosh", "hub-product"),
            invited("aleksey.maslov", "hub-product"), invited("leonid.golovanov", "hub-product"),
            invited("mikhail.moiseev", "hub-head"),
            invited("anastasiya.bachurina", "hub-sales"), invited("tatiana.bolnova", "hub-sales"),
            invited("kirill.zorin", "hub-sales"), invited("kirill.chernikov", "hub-sales"),
            invited("aleksey.vedshev", "hub-sales"), invited("andrey.drozdetckiy", "hub-sales"),
            invited("denis.ostapenko", "hub-sales"), invited("yuliya.iorh", "hub-sales"),
            invited("pavel.klepikov", "hub-sales"), invited("evgeniy.finozhenko", "hub-sales"),
            invited("mark.krasner", "hub-sales"), invited("natalya.melnikova", "hub-sales"),
            invited("anastasiya.kuchinskaya", "hub-sales"), invited("artem.kritinin", "hub-sales"),
            invited("aleksandr.dolenko", "hub-sales"), invited("aleksandr.payvin", "hub-sales"),
            invited("lev.sherbin", "hub-sales"), invited("olga.lunitsyna", "hub-sales"));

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
                    "sn: " + surname, "mail: " + a.uid() + "@example.local", "userPassword: " + a.password());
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
