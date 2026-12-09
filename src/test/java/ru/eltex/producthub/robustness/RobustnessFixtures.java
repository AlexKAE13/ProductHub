package ru.eltex.producthub.robustness;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;

import ru.eltex.producthub.artifact.ArtifactTestSupport;
import ru.eltex.producthub.artifact.domain.ArtifactStatus;
import ru.eltex.producthub.artifact.domain.Language;
import ru.eltex.producthub.artifact.service.ArtifactDraft;
import ru.eltex.producthub.artifact.service.ArtifactService;
import ru.eltex.producthub.artifact.service.ArtifactTypeService;
import ru.eltex.producthub.casestudy.service.CaseForm;
import ru.eltex.producthub.casestudy.service.CaseService;
import ru.eltex.producthub.feedback.service.CommentInput;
import ru.eltex.producthub.feedback.service.FeedbackService;
import ru.eltex.producthub.firmware.domain.FirmwareStatus;
import ru.eltex.producthub.firmware.service.FirmwareForm;
import ru.eltex.producthub.firmware.service.FirmwareService;
import ru.eltex.producthub.qa.domain.QuestionKind;
import ru.eltex.producthub.qa.domain.TargetType;
import ru.eltex.producthub.qa.service.QuestionService;
import ru.eltex.producthub.scheme.service.SavedSchemeService;
import ru.eltex.producthub.scheme.service.SchemeGraph;
import ru.eltex.producthub.security.HubUserDetails;
import ru.eltex.producthub.security.HubUserDetailsService;
import ru.eltex.producthub.sku.domain.Sku;
import ru.eltex.producthub.sku.repo.SkuRepository;
import ru.eltex.producthub.task.domain.Task;
import ru.eltex.producthub.task.service.BoardChatService;
import ru.eltex.producthub.task.service.BoardService;
import ru.eltex.producthub.task.service.TaskAttachmentService;
import ru.eltex.producthub.task.service.TaskForm;
import ru.eltex.producthub.task.service.TaskService;

/**
 * По одной записи каждого вида (материал, прошивка, кейс, задача с файлом, вопрос, доска с чатом, правка, схема),
 * чтобы обход страниц открывал настоящие карточки, а не только 404.
 */
@TestComponent
class RobustnessFixtures {

    private final JdbcTemplate db;
    private final HubUserDetailsService users;
    private final SkuRepository skus;
    private final ArtifactService artifacts;
    private final ArtifactTypeService types;
    private final FirmwareService firmware;
    private final CaseService cases;
    private final TaskService tasks;
    private final TaskAttachmentService attachments;
    private final QuestionService questions;
    private final BoardService boards;
    private final BoardChatService chat;
    private final FeedbackService feedback;
    private final SavedSchemeService schemes;

    private boolean ready;

    RobustnessFixtures(JdbcTemplate db, HubUserDetailsService users, SkuRepository skus, ArtifactService artifacts,
                       ArtifactTypeService types, FirmwareService firmware, CaseService cases, TaskService tasks,
                       TaskAttachmentService attachments, QuestionService questions, BoardService boards,
                       BoardChatService chat, FeedbackService feedback, SavedSchemeService schemes) {
        this.db = db;
        this.users = users;
        this.skus = skus;
        this.artifacts = artifacts;
        this.types = types;
        this.firmware = firmware;
        this.cases = cases;
        this.tasks = tasks;
        this.attachments = attachments;
        this.questions = questions;
        this.boards = boards;
        this.chat = chat;
        this.feedback = feedback;
        this.schemes = schemes;
    }

    synchronized void ensure() {
        if (ready) {
            return;
        }
        try {
            create();
        } catch (Exception e) {
            throw new IllegalStateException("не удалось подготовить данные для обхода", e);
        }
        ready = true;
    }

    private HubUserDetails user(String login) {
        return users.loadUserByUsername(login);
    }

    private void create() throws Exception {
        HubUserDetails product = user("product");
        HubUserDetails sales = user("sales");
        Sku sku = skus.findByModelNormalized("WEP550K").or(() -> skus.findAll().stream().findFirst()).orElseThrow();

        if (count("artifact") == 0) {
            artifacts.create(new ArtifactDraft("Даташит обхода", null, types.byName("Даташит").orElseThrow(), Language.RU,
                    ArtifactStatus.ACTUAL, sku.getOwner(), null, null, null, List.of(sku), List.of(), null),
                    List.of(ArtifactTestSupport.file("обход.pdf", ArtifactTestSupport.pdf())), null, product);
        }
        if (count("firmware") == 0) {
            FirmwareForm f = new FirmwareForm();
            f.setVersion("9.9." + (System.nanoTime() % 1000));
            f.setSkus(sku.getModel());
            f.setStatus(FirmwareStatus.BETA.name());
            f.setReleaseDate(LocalDate.now().toString());
            f.setReleaseNotes("Обход");
            firmware.create(f, new MockMultipartFile("file", "fw.bin", "application/octet-stream",
                    UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8)), product);
        }
        if (count("case_study") == 0) {
            CaseForm c = new CaseForm();
            c.setTitle("Кейс обхода");
            c.setCountry("Россия");
            c.setCity("Новосибирск");
            c.setCustomerName("Заказчик");
            c.setCustomerVisible(true);
            c.setSummary("Описание");
            c.setYear("2026");
            c.setOwnerId(product.getId());
            c.setSkus(sku.getModel());
            long id = cases.create(c, product).getId();
            cases.addAttachments(id, List.of(new MockMultipartFile("files", "кейс.pdf", "application/pdf", ArtifactTestSupport.pdf())),
                    product);
        }
        if (count("question") == 0) {
            questions.ask(QuestionKind.QUESTION, TargetType.SKU, sku.getId(), "Вопрос обхода?", false, sales);
        }
        if (count("task_attachment") == 0) {
            TaskForm t = new TaskForm();
            t.setTitle("Задача обхода");
            t.setAssigneeId(product.getId());
            Task task = tasks.createManual(t, product);
            attachments.upload(task.getId(), new MockMultipartFile("file", "заметка.txt", "text/plain",
                    "текст".getBytes(StandardCharsets.UTF_8)), product);
        }
        if (count("task_message") == 0) {
            Long board = boards.create("Доска обхода", null, sales);
            chat.post(board, null, "Сообщение обхода", sales);
        }
        if (count("feedback_comment") == 0) {
            feedback.create(new CommentInput("/catalog", "", "Каталог", "/catalog", "catalog/index", null, null, null, null, null,
                    null, "1280x800", "IDEA", "Правка обхода", null), sales);
        }
        if (count("saved_scheme") == 0) {
            SchemeGraph.Diagram empty = new SchemeGraph.Diagram(List.of(new SchemeGraph.Block("1", "head", "Офис", "", "", "", "", 0d,
                    0d)), List.of());
            schemes.create(product, UUID.randomUUID().toString().replace("-", ""), "Схема обхода",
                    new SchemeGraph(empty, new SchemeGraph.Diagram(List.of(), List.of())));
        }
    }

    private int count(String table) {
        Integer n = db.queryForObject("select count(*) from " + table, Integer.class);
        return n == null ? 0 : n;
    }
}
