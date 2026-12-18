package ru.eltex.producthub.security;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.unauthenticated;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/** Встроенный тестовый LDAP профиля dev: все заготовленные учетные записи входят с ролью из своей группы. */
@SpringBootTest(properties = {
        "producthub.ldap.enabled=true",
        "producthub.ldap.embedded=true",
        "producthub.ldap.embedded-port=10399",
        "producthub.ldap.url=ldap://localhost:10399",
        "producthub.ldap.base=dc=example,dc=local",
        "producthub.ldap.user-search-base=ou=people",
        "producthub.ldap.group-search-base=ou=groups",
        "producthub.ldap.group-roles.hub-product=PRODUCT",
        "producthub.ldap.group-roles.hub-service=SERVICE_CENTER",
        "producthub.ldap.group-roles.hub-sales=SALES",
        "producthub.ldap.group-roles.hub-rnd=RND",
        "producthub.ldap.group-roles.hub-head=HEAD",
        "producthub.ldap.group-roles.hub-admin=ADMIN"})
@AutoConfigureMockMvc
@ActiveProfiles({"dev", "test"})
class EmbeddedTestLdapTest {

    @Autowired
    MockMvc mvc;

    @Test
    void everyAccountWithGroupLogsInWithItsRole() throws Exception {
        for (EmbeddedTestLdap.Account a : EmbeddedTestLdap.ACCOUNTS) {
            if (a.group() == null) {
                continue;
            }
            String role = switch (a.group()) {
                case "hub-product" -> "PRODUCT";
                case "hub-service" -> "SERVICE_CENTER";
                case "hub-sales" -> "SALES";
                case "hub-rnd" -> "RND";
                case "hub-head" -> "HEAD";
                default -> "ADMIN";
            };
            mvc.perform(formLogin("/login").user(a.uid()).password(EmbeddedTestLdap.PASSWORD))
                    .andExpect(authenticated().withUsername(a.uid()).withRoles(role));
        }
    }

    @Test
    void outsiderAndWrongPasswordAreRejected() throws Exception {
        mvc.perform(formLogin("/login").user("outsider").password(EmbeddedTestLdap.PASSWORD)).andExpect(unauthenticated());
        mvc.perform(formLogin("/login").user("admin").password("wrong")).andExpect(unauthenticated());
    }
}
