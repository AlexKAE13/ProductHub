package ru.eltex.producthub.web;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class SchemeBuilderController {

    @GetMapping("/scheme-builder")
    public String builder(Model model) {
        model.addAttribute("activeMenu", "scheme-builder");
        return "scheme-builder/index";
    }
}
