package ru.eltex.producthub.security;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;

class HtmxEntryPointTest {

    private final org.springframework.security.web.AuthenticationEntryPoint entry =
            SecurityConfig.htmxAware(new LoginUrlAuthenticationEntryPoint("/login"));

    @Test
    void htmxRequestWithoutSessionGetsRedirectHeaderNotLoginPage() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/search/suggest");
        request.addHeader("HX-Request", "true");
        MockHttpServletResponse response = new MockHttpServletResponse();
        entry.commence(request, response, new InsufficientAuthenticationException("x"));
        assertEquals(401, response.getStatus());
        assertEquals("/login", response.getHeader("HX-Redirect"));
    }

    @Test
    void ordinaryRequestIsStillRedirectedToLogin() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/catalog");
        MockHttpServletResponse response = new MockHttpServletResponse();
        entry.commence(request, response, new InsufficientAuthenticationException("x"));
        assertEquals(302, response.getStatus());
        assertEquals("/login", response.getRedirectedUrl());
    }
}
