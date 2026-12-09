package ru.eltex.producthub.e2e;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.microsoft.playwright.Locator;

/**
 * "Обезьяний" тест: под каждой ролью случайно нажимает ссылки, кнопки, вкладки и вводит мусор в поля.
 * Шагов на роль - e2e.monkey.steps (по умолчанию 60), зерно случайности - e2e.monkey.seed (по умолчанию 20261209):
 * с тем же зерном прогон повторяется один в один, поэтому найденную ошибку можно воспроизвести.
 * Сторож из E2eBase ловит 5xx, ошибки JavaScript и консоли; зависанием считается страница, которая не ответила за 8 с.
 */
class MonkeyE2eTest extends E2eBase {

    private static final String[] JUNK = {"", "WOP", "<script>alert(1)</script>", "' OR 1=1 --", "Ёжик 😀", "я".repeat(300), "-1",
        "%", "_", "../../etc/passwd"};

    /** Сюда не ходим: выход, смена пользователя, файлы для скачивания, тяжелые задания администратора. */
    private static final String[] AVOID = {"/logout", "/dev/", "download", "/files/", "/export", "/directories/import",
        "/directories/reindex", "/directories/daily-checks", "/games", "mailto:", "/attachments/"};

    @ParameterizedTest
    @ValueSource(strings = {"admin", "head", "product", "sales", "service", "rnd", "partner", "smith"})
    void randomWalkFindsNoServerErrorsNoJsErrorsNoHangs(String login) {
        long seed = Long.getLong("e2e.monkey.seed", 20261209L) + login.hashCode();
        int steps = Integer.getInteger("e2e.monkey.steps", 60);
        Random random = new Random(seed);
        loginAs(login);
        List<String> trail = new ArrayList<>();
        for (int i = 0; i < steps; i++) {
            String before = page.url();
            String action;
            try {
                action = step(random);
            } catch (com.microsoft.playwright.TimeoutError e) {
                action = "таймаут действия (элемент перекрыт или исчез)";
            } catch (com.microsoft.playwright.PlaywrightException e) {
                action = "действие не удалось: " + e.getMessage().lines().findFirst().orElse("");
            }
            trail.add(i + ": " + before + " -> " + action);
            if (!page.url().startsWith(url(""))) {
                open("/");
            }
            if (page.url().contains("/dev/login")) {
                loginAs(login);
            }
            try {
                assertResponsive("шаг " + i);
            } catch (com.microsoft.playwright.PlaywrightException e) {
                problems.add("Страница не отвечает после шага " + i + ": " + action);
            }
            if (!problems.isEmpty()) {
                break;
            }
        }
        if (!problems.isEmpty()) {
            problems.add("Путь (зерно " + seed + "):\n  " + String.join("\n  ", trail.subList(Math.max(0, trail.size() - 12), trail.size())));
        }
        assertTrue(trail.size() > 0);
    }

    private String step(Random random) {
        int kind = random.nextInt(10);
        if (kind < 5) {
            return clickRandom(random, "main a[href], nav a[href], aside a[href]", "ссылка");
        }
        if (kind < 8) {
            return clickRandom(random, "main button:not([disabled]), main [role=tab], main .seg-opt, main summary", "кнопка");
        }
        Locator fields = page.locator("main input[type=text]:visible, main input[type=search]:visible, main textarea:visible");
        int n = fields.count();
        if (n == 0) {
            return clickRandom(random, "main a[href]", "ссылка");
        }
        Locator field = fields.nth(random.nextInt(n));
        String junk = JUNK[random.nextInt(JUNK.length)];
        field.fill(junk);
        if (random.nextBoolean()) {
            field.press("Enter");
            page.waitForLoadState();
        }
        return "ввод '" + (junk.length() > 20 ? junk.substring(0, 20) + "..." : junk) + "'";
    }

    private String clickRandom(Random random, String selector, String what) {
        Locator all = page.locator(selector);
        List<Locator> candidates = new ArrayList<>();
        for (int i = 0, n = Math.min(all.count(), 300); i < n; i++) {
            Locator el = all.nth(i);
            if (!el.isVisible()) {
                continue;
            }
            String href = el.getAttribute("href");
            String target = el.getAttribute("target");
            if (href != null && (isAvoided(href) || "_blank".equals(target) || href.startsWith("http") && !href.startsWith(url("")))) {
                continue;
            }
            candidates.add(el);
        }
        if (candidates.isEmpty()) {
            open("/");
            return "нет кандидатов, на главную";
        }
        Locator el = candidates.get(random.nextInt(candidates.size()));
        String label = el.innerText().strip();
        String href = el.getAttribute("href");
        el.click(new Locator.ClickOptions().setTimeout(3000));
        page.waitForLoadState();
        return what + " '" + (label.length() > 30 ? label.substring(0, 30) : label) + "'" + (href != null ? " " + href : "");
    }

    private static boolean isAvoided(String href) {
        for (String a : AVOID) {
            if (href.contains(a)) {
                return true;
            }
        }
        return false;
    }
}
