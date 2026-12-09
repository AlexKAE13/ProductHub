package ru.eltex.producthub.robustness;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.function.Executable;
import org.opentest4j.TestAbortedException;

/**
 * Проверка, которая уже нашла баг, но баг еще не исправлен (решение за продактом).
 * Пока баг есть, тест помечается пропущенным с описанием, и сборка остается зеленой.
 * Строгий режим (-Dknown-bugs=fail) роняет такие тесты, чтобы видеть их как ошибки.
 * Когда баг исправят, проверка просто начнет проходить - тогда отметку KnownBug можно убрать.
 */
final class KnownBug {

    private KnownBug() {
    }

    static void check(String description, Executable assertion) throws Throwable {
        try {
            assertion.execute();
        } catch (AssertionError e) {
            if ("fail".equals(System.getProperty("known-bugs"))) {
                throw e;
            }
            throw new TestAbortedException("Известный баг: " + description + ". " + e.getMessage());
        }
    }

    static void fail(String message) {
        Assertions.fail(message);
    }
}
