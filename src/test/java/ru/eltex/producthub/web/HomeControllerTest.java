package ru.eltex.producthub.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.springframework.ui.ExtendedModelMap;

class HomeControllerTest {
    @Test
    void publishesConfiguredWebAddress() {
        var model = new ExtendedModelMap();
        assertEquals("index", new HomeController("https://example.test/pages/idea?id=42").home(model));
        assertEquals("https://example.test/pages/idea?id=42", model.get("projectIdeaUrl"));
    }

    @Test
    void hidesInvalidOrUnsafeAddresses() {
        for (var url : new String[]{"", "javascript:alert(1)", "https://user@example.test/", "not a url"}) {
            var model = new ExtendedModelMap();
            new HomeController(url).home(model);
            assertNull(model.get("projectIdeaUrl"));
        }
    }
}
