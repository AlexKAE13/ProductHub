package ru.eltex.producthub.web;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import ru.eltex.producthub.artifact.domain.ArtifactStatus;
import ru.eltex.producthub.artifact.domain.Language;
import ru.eltex.producthub.artifact.service.ArtifactDraft;
import ru.eltex.producthub.artifact.service.ArtifactService;
import ru.eltex.producthub.artifact.service.ArtifactTypeService;
import ru.eltex.producthub.importer.SeedImportService;
import ru.eltex.producthub.security.HubUserDetails;
import ru.eltex.producthub.security.HubUserDetailsService;
import ru.eltex.producthub.sku.domain.Contour;
import ru.eltex.producthub.sku.domain.Sku;
import ru.eltex.producthub.sku.repo.SkuRepository;
import ru.eltex.producthub.sku.service.ModelNormalizer;

/** Правки по комментариям к интерфейсу: каталог без статуса ЖЦ (№20), группы материалов (№11, №12), версия (№9). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"dev", "test"})
class CatalogCardFeedbackTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    SeedImportService importer;
    @Autowired
    HubUserDetailsService users;
    @Autowired
    ArtifactService artifacts;
    @Autowired
    ArtifactTypeService types;
    @Autowired
    SkuRepository skus;
    @Autowired
    Environment env;

    HubUserDetails product;

    @BeforeEach
    void setUp() {
        importer.execute("test");
        product = users.loadUserByUsername("product");
    }

    private String page(String url) throws Exception {
        return mvc.perform(get(url).with(user(product))).andReturn().getResponse().getContentAsString();
    }

    @Test
    void catalogHasNoLifecycleColumnOrFilter() throws Exception {
        String html = page("/catalog");
        assertFalse(html.contains("Статус ЖЦ"), "колонки и фильтра статуса ЖЦ нет");
        assertFalse(html.contains("col-status"));
        assertTrue(html.contains("catalog-row"), "строки каталога на месте и кликабельны");
        assertTrue(html.contains("data-href=\"/sku/"));
    }

    @Test
    void productCardGroupIsCalledComparisonCardAndOtherIsCollapsed() throws Exception {
        Sku s = skus.findByModelNormalized(ModelNormalizer.normalize("WEP-1L")).orElseThrow();
        for (String type : List.of("Карточка продукта", "Прочее", "Даташит")) {
            artifacts.create(new ArtifactDraft(type + " " + UUID.randomUUID(), null, types.byName(type).orElseThrow(),
                    Language.RU, ArtifactStatus.ACTUAL, s.getOwner(), Contour.INTERNAL, "https://example.com/doc", null,
                    List.of(s), List.of(), null), List.of(), null, product);
        }
        String html = page("/sku/WEP-1L");
        assertTrue(html.contains("<h3>Карточка сравнения</h3>"), "подпись группы на карточке SKU");
        assertFalse(html.contains("<h3>Карточка продукта</h3>"));
        assertTrue(types.byName("Карточка продукта").isPresent(), "тип в справочнике не переименован");
        Matcher other = Pattern.compile("<details class=\"materials-group\"( open=\"open\")?>\\s*<summary><h3>Прочее</h3>").matcher(html);
        assertTrue(other.find(), "группа Прочее есть");
        assertTrue(other.group(1) == null, "Прочее по умолчанию свернуто");
        Matcher sheet = Pattern.compile("<details class=\"materials-group\"( open=\"open\")?>\\s*<summary><h3>Даташит</h3>").matcher(html);
        assertTrue(sheet.find() && sheet.group(1) != null, "остальные группы раскрыты");
    }

    @Test
    void versionComesFromConfigAndIsShownInFooterAndHome() throws Exception {
        String version = env.getProperty("producthub.version");
        assertTrue("Beta 0.1.1".equals(version), "версия записана в application.yml: " + version);
        String home = page("/");
        assertTrue(home.split("Версия Beta 0.1.1", -1).length - 1 >= 2, "версия на главной и в подвале");
        assertTrue(page("/catalog").contains("Версия Beta 0.1.1"), "версия в подвале любой страницы");
    }
}
