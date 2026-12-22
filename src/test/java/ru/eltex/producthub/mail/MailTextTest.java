package ru.eltex.producthub.mail;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import ru.eltex.producthub.mail.domain.MailText;

class MailTextTest {

    @ParameterizedTest
    @CsvSource({"Савельев Игорь Петрович,Игорь Петрович", "Игорь Петрович Савельев,Игорь Петрович",
            "Миронова Ольга Ильинична,Ольга Ильинична", "Климов Павел Ильич,Павел Ильич", "Игорь Савельев,Игорь Савельев",
            "Анна Мария Лопес,Анна Мария Лопес", "Ольга,Ольга"})
    void greetsByNameAndPatronymicOnlyWhenOrderIsKnown(String contact, String expected) {
        assertEquals(expected, MailText.greeting(contact));
    }

    @Test
    void fillsMarksOnceAndKeepsDealMarkVisibleWithoutDeal() {
        MailText text = MailText.of("{Сделка}:\n новости", "{Имя} {Компания} {Другое} {Подпись}", "a@example.test", "Ольга", "{Сделка}", null, "Анна");
        assertEquals("{Сделка}: новости", text.subject());
        assertEquals("Ольга {Сделка} {Другое} Анна", text.body());
        assertEquals("Сеть", MailText.of("{Сделка}", "", "", "", "", "Сеть", "").subject());
    }
}
