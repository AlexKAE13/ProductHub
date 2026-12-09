package ru.eltex.producthub.web;

import java.net.URI;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class HomeController {

    private final String ideaUrl;

    public HomeController(@Value("${producthub.idea-url:}") String ideaUrl) {
        this.ideaUrl = validUrl(ideaUrl);
    }

    @GetMapping("/")
    public String home(Model model) {
        model.addAttribute("projectIdeaUrl", ideaUrl);
        return "index";
    }

    private static String validUrl(String value) {
        try {
            URI uri = URI.create(value.trim());
            if (("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null && uri.getUserInfo() == null) {
                return uri.toASCIIString();
            }
        } catch (IllegalArgumentException e) {
            // Неверный адрес не показывается на странице.
        }
        return null;
    }
}
