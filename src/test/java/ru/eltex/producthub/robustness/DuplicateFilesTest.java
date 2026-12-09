package ru.eltex.producthub.robustness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.multipart.MultipartFile;

import ru.eltex.producthub.artifact.ArtifactTestSupport;
import ru.eltex.producthub.importer.FolderImportService;
import ru.eltex.producthub.importer.ImportPlan;
import ru.eltex.producthub.importer.ImportRun;
import ru.eltex.producthub.importer.PlanRow;
import ru.eltex.producthub.importer.RowEdit;
import ru.eltex.producthub.security.HubUserDetails;
import ru.eltex.producthub.security.HubUserDetailsService;

/** Файлы с одинаковыми названиями (жалоба smith от 09.12.2026: "файл хавает, ошибку не показывает"). */
@SpringBootTest(properties = {RobustnessSupport.ISOLATED_DB, "producthub.crm.demo=true"})
@AutoConfigureMockMvc
@ActiveProfiles({"dev", "test"})
@Import(RobustnessFixtures.class)
class DuplicateFilesTest {

    @Autowired
    FolderImportService importer;

    @Autowired
    HubUserDetailsService users;

    private HubUserDetails product() {
        return users.loadUserByUsername("product");
    }

    private static MockMultipartFile pdf(String name) {
        return new MockMultipartFile("files", name, "application/pdf", ArtifactTestSupport.pdf());
    }

    @Test
    void twoDifferentFilesWithSameNameInOneUploadAreBothAccountedFor() throws Throwable {
        // Два разных файла с одним именем (например, из разных папок) в одной загрузке
        ImportPlan plan = importer.stageUploads(List.<MultipartFile>of(pdf("WOP-30LS_RU.pdf"), pdf("WOP-30LS_RU.pdf")), product());
        int files = plan.getRows().stream().mapToInt(r -> r.getFiles().size()).sum() + plan.getSkipped().size();
        KnownBug.check("при загрузке нескольких файлов с одинаковым именем второй молча перезаписывает первый"
                        + " (FolderImportService.stageUploads, REPLACE_EXISTING)",
                () -> assertEquals(2, files, "второй файл с тем же именем не должен пропадать молча: строки " + describe(plan)));
    }

    @Test
    void veryLongCyrillicFileNameIsAccepted() {
        // 150 русских букв - это 300 байт, больше предела имени файла на диске
        ImportPlan plan = importer.stageUploads(List.<MultipartFile>of(pdf("Даташит " + "ж".repeat(150) + "_RU.pdf")), product());
        assertEquals(1, plan.getRows().size());
    }

    @Test
    void sameNameUploadedAgainWithNewContentIsNotSilentlyLost() {
        ImportPlan first = importer.stageUploads(List.<MultipartFile>of(pdf("WOP-30LS datasheet.pdf")), product());
        importer.applyHints(first, "WOP-30LS", "Даташит");
        ImportRun firstRun = importer.confirm(first.getToken(), keepAll(first), false, product());
        assertEquals(1, firstRun.getCreated() + firstRun.getUpdated(), firstRun.getLog());

        ImportPlan second = importer.stageUploads(List.<MultipartFile>of(pdf("WOP-30LS datasheet.pdf")), product());
        importer.applyHints(second, "WOP-30LS", "Даташит");
        PlanRow row = second.getRows().get(0);
        ImportRun run = importer.confirm(second.getToken(), keepAll(second), false, product());
        boolean stored = run.getCreated() + run.getUpdated() == 1;
        boolean explained = run.getSkipped() + run.getErrors() > 0 && run.getLog() != null && !run.getLog().isBlank();
        assertTrue(stored || explained, "новый файл с тем же именем: действие " + row.getAction() + ", примечание '" + row.getNote()
                + "', итог: создано " + run.getCreated() + ", обновлено " + run.getUpdated() + ", пропущено " + run.getSkipped()
                + ", журнал: " + run.getLog());
    }

    @Test
    void exactDuplicateIsReportedNotSilentlyDropped() {
        MockMultipartFile file = pdf("WOP-30LS_EN.pdf");
        ImportPlan first = importer.stageUploads(List.<MultipartFile>of(file), product());
        importer.confirm(first.getToken(), keepAll(first), false, product());
        ImportPlan again = importer.stageUploads(List.<MultipartFile>of(file), product());
        PlanRow row = again.getRows().get(0);
        assertEquals(PlanRow.Action.SKIP, row.getAction(), "тот же файл второй раз - пропуск");
        assertFalse(row.getNote() == null || row.getNote().isBlank(), "у пропуска есть понятная причина");
    }

    private static String describe(ImportPlan plan) {
        List<String> out = new ArrayList<>();
        plan.getRows().forEach(r -> out.add(r.getTitle() + " x" + r.getFiles().size() + " " + r.getAction()));
        plan.getSkipped().forEach(s -> out.add("пропущен " + s.path() + ": " + s.reason()));
        return out.toString();
    }

    static List<RowEdit> keepAll(ImportPlan plan) {
        List<RowEdit> edits = new ArrayList<>();
        for (PlanRow r : plan.getRows()) {
            RowEdit e = new RowEdit();
            e.setInclude(r.isInclude());
            e.setTitle(r.getTitle());
            e.setType(r.getType());
            e.setLanguage(r.getLanguage());
            e.setStatus(r.getStatus());
            e.setSkus(r.getSkus());
            e.setLine(r.getLine());
            e.setTags(r.getTags());
            e.setContour(r.getContour());
            e.setOwnerId(r.getOwnerId());
            e.setDescription(r.getDescription());
            edits.add(e);
        }
        return edits;
    }
}
