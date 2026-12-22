package ru.eltex.producthub.mail.domain;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.safety.Safelist;

/** HTML письма: остаются только безопасные теги. Скрипты, стили, картинки и чужая разметка удаляются. */
public final class MailHtml {

    private static final Safelist SAFE = Safelist.none()
            .addTags("p", "div", "br", "b", "strong", "i", "em", "u", "s", "ul", "ol", "li", "blockquote", "a")
            .addAttributes("a", "href").addProtocols("a", "href", "http", "https", "mailto")
            .addEnforcedAttribute("a", "rel", "noopener noreferrer").addEnforcedAttribute("a", "target", "_blank");
    private static final Document.OutputSettings COMPACT = new Document.OutputSettings().prettyPrint(false);

    private MailHtml() {
    }

    public static String safe(String html) {
        return Jsoup.clean(html, "", SAFE, COMPACT);
    }

    public static String text(String html) {
        return Jsoup.parse(html).text();
    }

    public static String fromText(String text) {
        return org.springframework.web.util.HtmlUtils.htmlEscape(text, "UTF-8").replace("\n", "<br>");
    }
}
