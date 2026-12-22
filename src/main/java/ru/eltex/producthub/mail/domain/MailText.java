package ru.eltex.producthub.mail.domain;

import java.util.regex.Pattern;

/** Подстановка данных CRM в шаблон письма. */
public record MailText(String to, String subject, String body) {

    public static final String NAME = "{Имя}";
    public static final String COMPANY = "{Компания}";
    public static final String DEAL = "{Сделка}";
    public static final String SIGNATURE = "{Подпись}";
    private static final Pattern PATRONYMIC = Pattern.compile("[А-ЯЁа-яё]{2,}(вич|ьич|мич|тич|вна|ична)");

    /** Если сделка не выбрана, метка {Сделка} остается в тексте: ее видно, и ее нужно заполнить. */
    public static MailText of(String subject, String body, String to, String contact, String company, String deal, String sender) {
        return new MailText(to, fill(subject, contact, company, deal, sender).replaceAll("\\s+", " ").strip(),
                fill(body, contact, company, deal, sender));
    }

    private static String fill(String text, String contact, String company, String deal, String sender) {
        // Один проход: значение, в котором само есть "{Сделка}", повторно не разбирается.
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length(); ) {
            String value = null;
            String mark = null;
            if (text.charAt(i) == '{') {
                if (text.startsWith(NAME, i)) {
                    mark = NAME;
                    value = greeting(contact);
                } else if (text.startsWith(COMPANY, i)) {
                    mark = COMPANY;
                    value = company;
                } else if (text.startsWith(DEAL, i)) {
                    mark = DEAL;
                    value = deal;
                } else if (text.startsWith(SIGNATURE, i)) {
                    mark = SIGNATURE;
                    value = sender;
                }
            }
            if (mark == null) {
                out.append(text.charAt(i++));
            } else {
                out.append(value == null ? mark : value);
                i += mark.length();
            }
        }
        return out.toString();
    }

    /**
     * Обращение по ФИО. Если есть отчество, берутся имя и отчество ("Савельев Игорь Петрович" и "Игорь Петрович Савельев"
     * дают "Игорь Петрович"). Иначе порядок имени и фамилии неизвестен, и имя остается как в карточке.
     */
    public static String greeting(String contact) {
        String full = contact == null ? "" : contact.strip().replaceAll("\\s+", " ");
        String[] words = full.split(" ");
        if (words.length == 3) {
            if (PATRONYMIC.matcher(words[2]).matches()) {
                return words[1] + " " + words[2];
            }
            if (PATRONYMIC.matcher(words[1]).matches()) {
                return words[0] + " " + words[1];
            }
        }
        return full;
    }
}
