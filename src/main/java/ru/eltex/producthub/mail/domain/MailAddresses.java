package ru.eltex.producthub.mail.domain;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Разбор строки получателей: адреса через запятую или точку с запятой, можно в виде "Имя &lt;адрес&gt;". */
public final class MailAddresses {

    private static final Pattern NAMED = Pattern.compile(".*<([^<>]*)>");
    private static final Pattern EMAIL = Pattern.compile("[^\\s@<>,;\"]+@[^\\s@<>,;\"]+\\.[^\\s@<>,;\".]+");

    private MailAddresses() {
    }

    public static List<String> parse(String line) {
        return Arrays.stream(line.split("[,;]")).map(String::strip).filter(s -> !s.isEmpty()).map(s -> {
            Matcher named = NAMED.matcher(s);
            return named.matches() ? named.group(1).strip() : s;
        }).toList();
    }

    public static boolean valid(String email) {
        return email.length() <= 200 && EMAIL.matcher(email).matches();
    }
}
