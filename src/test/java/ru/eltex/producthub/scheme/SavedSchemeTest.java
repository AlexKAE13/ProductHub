package ru.eltex.producthub.scheme;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import ru.eltex.producthub.scheme.service.SavedSchemeService.Detail;
import ru.eltex.producthub.scheme.service.SavedSchemeService.Summary;
import ru.eltex.producthub.scheme.service.SchemeGraph;
import ru.eltex.producthub.scheme.service.SchemeGraph.Block;
import ru.eltex.producthub.scheme.service.SchemeGraph.Diagram;
import ru.eltex.producthub.scheme.service.SchemeGraph.Link;
import ru.eltex.producthub.scheme.web.SavedSchemeController.CreateRequest;
import ru.eltex.producthub.scheme.web.SavedSchemeController.RenameRequest;
import ru.eltex.producthub.scheme.web.SavedSchemeController.SaveRequest;
import ru.eltex.producthub.security.HubUserDetailsService;

import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"dev", "test"})
class SavedSchemeTest {

    private static final String URL = "/scheme-builder/saved";

    @Autowired MockMvc mvc;
    @Autowired HubUserDetailsService users;
    @Autowired JsonMapper json;

    @Test
    void savesBothModesTogetherAndRejectsAnOlderEdit() throws Exception {
        var product = user(users.loadUserByUsername("product"));
        var graph = graph("Главный офис");
        var request = new CreateRequest("Заказчик", key(), graph);
        Summary first = create("product", request);
        assertEquals(first, create("product", request));
        assertEquals(new Detail(first, graph), json.readValue(mvc.perform(get(URL + "/{id}", first.id()).with(product))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsString(), Detail.class));

        var updated = graph("Филиал");
        var body = new SaveRequest(first.version(), updated);
        Summary saved = json.readValue(mvc.perform(put(URL + "/{id}", first.id()).with(product).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), Summary.class);
        assertTrue(saved.version() > first.version());
        mvc.perform(put(URL + "/{id}", first.id()).with(product).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(new SaveRequest(first.version(), graph))))
                .andExpect(status().isConflict());
        Summary renamed = json.readValue(mvc.perform(patch(URL + "/{id}", first.id()).with(product).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(new RenameRequest("Новый заказчик", saved.version()))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), Summary.class);
        assertEquals("Новый заказчик", renamed.name());
        assertEquals(new Detail(renamed, updated), json.readValue(mvc.perform(get(URL + "/{id}", first.id()).with(product))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), Detail.class));
        mvc.perform(delete(URL + "/{id}", first.id()).param("version", Long.toString(renamed.version())).with(product).with(csrf()))
                .andExpect(status().isNoContent());
        mvc.perform(get(URL + "/{id}", first.id()).with(product)).andExpect(status().isNotFound());
        assertFalse(list("product").contains(first.id()));
    }

    @Test
    void keepsSchemesPrivateEvenFromAnotherInternalUserAndAnAdministrator() throws Exception {
        var sales = user(users.loadUserByUsername("sales"));
        var admin = user(users.loadUserByUsername("admin"));
        var partner = user(users.loadUserByUsername("partner"));
        var graph = graph("Офис");
        String sharedKey = key();
        Summary privateScheme = create("product", new CreateRequest("Моя схема", sharedKey, graph));
        Summary salesScheme = create("sales", new CreateRequest("Своя схема", sharedKey, graph));
        assertTrue(list("product").contains(privateScheme.id()));
        assertFalse(list("product").contains(salesScheme.id()));
        assertTrue(list("sales").contains(salesScheme.id()));
        assertFalse(list("sales").contains(privateScheme.id()));
        mvc.perform(get(URL + "/{id}", privateScheme.id()).with(sales)).andExpect(status().isNotFound());
        mvc.perform(get(URL + "/{id}", privateScheme.id()).with(admin)).andExpect(status().isNotFound());
        mvc.perform(put(URL + "/{id}", privateScheme.id()).with(sales).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(new SaveRequest(privateScheme.version(), graph))))
                .andExpect(status().isNotFound());
        mvc.perform(patch(URL + "/{id}", privateScheme.id()).with(sales).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(new RenameRequest("Чужая схема", privateScheme.version()))))
                .andExpect(status().isNotFound());
        mvc.perform(delete(URL + "/{id}", privateScheme.id()).param("version", Long.toString(privateScheme.version())).with(sales).with(csrf()))
                .andExpect(status().isNotFound());
        mvc.perform(get(URL).with(partner)).andExpect(status().isForbidden());
    }

    @Test
    void rejectsBrokenReferencesAndRequiresCsrfForWrites() throws Exception {
        var product = user(users.loadUserByUsername("product"));
        var original = graph("Офис");
        var invalid = new SchemeGraph(original.organization(),
                new Diagram(original.people().blocks(), List.of(new Link("7", "4", "1", "Чужой блок"))));
        mvc.perform(post(URL).with(product).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new CreateRequest("Некорректная схема", key(), invalid))))
                .andExpect(status().isBadRequest());
        mvc.perform(post(URL).with(product).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(new CreateRequest("Схема", key(), original))))
                .andExpect(status().isForbidden());
    }

    private Summary create(String login, CreateRequest request) throws Exception {
        return json.readValue(mvc.perform(post(URL).with(user(users.loadUserByUsername(login))).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(request)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), Summary.class);
    }

    private List<Long> list(String login) throws Exception {
        var result = json.readTree(mvc.perform(get(URL).with(user(users.loadUserByUsername(login))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        List<Long> ids = new ArrayList<>();
        for (var item : result) ids.add(item.get("id").asLong());
        return ids;
    }

    private static SchemeGraph graph(String title) {
        var organization = new Diagram(
                List.of(new Block("1", "head", title, "Москва", "", "", "", 10.0, 20.0),
                        new Block("2", "branch", "Филиал", "", "", "", "", 300.0, 112.3)),
                List.of(new Link("3", "1", "2", "Управляет")));
        var people = new Diagram(
                List.of(new Block("4", "person", "Анна", "Руководитель", "", "2", "", -50.0, 30.0),
                        new Block("5", "person", "Иван", "Инженер", "", "", "ИТ", 300.0, 150.0)),
                List.of(new Link("6", "5", "4", "Согласует")));
        return new SchemeGraph(organization, people);
    }

    private static String key() {
        return UUID.randomUUID().toString().replace("-", "");
    }
}
