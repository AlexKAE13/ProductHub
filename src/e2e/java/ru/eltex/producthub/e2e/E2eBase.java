package ru.eltex.producthub.e2e;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;

/**
 * Основа браузерных тестов. Приложение поднимается внутри теста на свободном порту (не 8080) с чистой базой H2
 * в памяти, демо-данными CRM и импортом seed. Рабочая копия и ее данные (./data) не затрагиваются.
 *
 * Каждая страница проверяется "сторожем": любой ответ 5xx, ошибка JavaScript или ошибка в консоли браузера
 * роняют тест с перечнем того, что случилось.
 *
 * Браузер: Chromium из Playwright (скачивается при первом запуске) или свой, если задан путь в переменной
 * PLAYWRIGHT_CHROMIUM_EXECUTABLE. Окно видно, если запустить с -De2e.headed=true.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:e2e;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
        "producthub.crm.demo=true",
        "producthub.files.dir=target/e2e-files"
})
@ActiveProfiles({"dev", "test"})
abstract class E2eBase {

    /** Сколько ждать ответа страницы, прежде чем считать, что она зависла. */
    static final double HANG_MS = 8000;

    private static Playwright playwright;
    private static Browser browser;

    @LocalServerPort
    int port;

    BrowserContext context;
    Page page;
    final List<String> problems = new ArrayList<>();
    /** Ошибки, которые ожидаются в конкретном тесте (например, 404 при открытии чужого id). */
    final List<String> allowedProblems = new ArrayList<>();

    @BeforeAll
    static void startBrowser() {
        if (browser != null) {
            return;
        }
        String executable = System.getenv("PLAYWRIGHT_CHROMIUM_EXECUTABLE");
        Map<String, String> env = executable != null ? Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1") : Map.of();
        playwright = Playwright.create(new Playwright.CreateOptions().setEnv(env));
        BrowserType.LaunchOptions options = new BrowserType.LaunchOptions()
                .setHeadless(!Boolean.getBoolean("e2e.headed"));
        if (executable != null && Files.isExecutable(Path.of(executable))) {
            options.setExecutablePath(Path.of(executable));
        }
        browser = playwright.chromium().launch(options);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            browser.close();
            playwright.close();
        }));
    }

    @AfterAll
    static void keepBrowser() {
        // браузер общий для всех классов; закрывается при выходе из JVM
    }

    @BeforeEach
    void openPage() {
        context = browser.newContext(new Browser.NewContextOptions().setViewportSize(1440, 900).setLocale("ru-RU"));
        context.setDefaultTimeout(HANG_MS);
        context.setDefaultNavigationTimeout(HANG_MS * 2);
        page = context.newPage();
        watch(page);
    }

    @AfterEach
    void closePage(org.junit.jupiter.api.TestInfo info) {
        try {
            // Снимок последнего состояния страницы - чтобы разбирать падения без повторного запуска
            String name = (getClass().getSimpleName() + "-" + info.getDisplayName()).replaceAll("[^\\p{L}\\p{N}._-]+", "_");
            page.screenshot(new Page.ScreenshotOptions().setPath(Path.of(System.getProperty("e2e.shots", "target/e2e-shots"), name + ".png")).setFullPage(true));
        } catch (RuntimeException ignored) {
            // снимок не обязателен
        }
        try {
            List<String> real = problems.stream().filter(p -> allowedProblems.stream().noneMatch(p::contains)).toList();
            assertTrue(real.isEmpty(), "Проблемы на страницах:\n" + String.join("\n", real));
        } finally {
            context.close();
        }
    }

    /** Сторож страницы: 5xx, ошибки JS и консоли. */
    void watch(Page p) {
        // Подтверждения "Удалить?" принимаем, как сделал бы пользователь
        p.onDialog(d -> d.accept());
        p.onResponse(r -> {
            if (r.status() >= 500) {
                problems.add("HTTP " + r.status() + " " + r.request().method() + " " + r.url());
            }
        });
        p.onPageError(e -> problems.add("Ошибка JS на " + p.url() + ": " + e));
        p.onConsoleMessage(m -> {
            if ("error".equals(m.type()) && !m.text().contains("Failed to load resource")) {
                problems.add("Консоль на " + p.url() + ": " + m.text());
            }
        });
    }

    /** Перетаскивание мышью по шагам: SortableJS не реагирует на мгновенный drag-and-drop. */
    void drag(com.microsoft.playwright.Locator from, com.microsoft.playwright.Locator to) {
        from.scrollIntoViewIfNeeded();
        var a = from.boundingBox();
        var b = to.boundingBox();
        page.mouse().move(a.x + a.width / 2, a.y + a.height / 2);
        page.mouse().down();
        page.mouse().move(a.x + a.width / 2 + 5, a.y + a.height / 2 + 5, new com.microsoft.playwright.Mouse.MoveOptions().setSteps(3));
        page.mouse().move(b.x + b.width / 2, b.y + Math.min(b.height / 2, 40), new com.microsoft.playwright.Mouse.MoveOptions().setSteps(15));
        page.mouse().up();
    }

    String url(String path) {
        return "http://localhost:" + port + path;
    }

    /** Вход через переключатель "войти как" (профиль dev). */
    void loginAs(String login) {
        page.navigate(url("/dev/login"));
        page.locator("form:has(input[name=login][value='" + login + "']) button").first().click();
        page.waitForLoadState();
    }

    void open(String path) {
        page.navigate(url(path));
    }

    /** Страница отвечает на скрипты, то есть главный поток браузера не завис. */
    void assertResponsive(String where) {
        long start = System.currentTimeMillis();
        for (int attempt = 0; ; attempt++) {
            try {
                page.waitForLoadState();
                page.evaluate("() => new Promise(r => requestAnimationFrame(() => r(document.readyState)))");
                break;
            } catch (com.microsoft.playwright.PlaywrightException e) {
                // Страница как раз переходила по адресу (редирект) - это не зависание, проверяем еще раз
                boolean navigating = e.getMessage() != null && (e.getMessage().contains("context was destroyed")
                        || e.getMessage().contains("navigation"));
                if (!navigating || attempt >= 3) {
                    throw e;
                }
            }
        }
        long took = System.currentTimeMillis() - start;
        assertTrue(took < HANG_MS, where + ": страница отвечала " + took + " мс");
    }

    /** Блок результатов каталога. После поиска htmx кладет #results внутрь #results (см. отчет), берем внешний. */
    com.microsoft.playwright.Locator results() {
        return page.locator("#results").first();
    }
}
