package ru.eltex.producthub.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

class DevLoginControllerTest {

    @Test
    void hiddenAccountCannotBeChosenByDirectRequest() {
        DevLoginController controller = new DevLoginController(null, null, new DevLoginProperties(List.of("admin")));
        String view = controller.loginAs("admin", new MockHttpServletRequest(), new MockHttpServletResponse());
        assertEquals("redirect:/dev/login", view);
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }
}
