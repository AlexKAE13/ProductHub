package ru.eltex.producthub.crm.service;

import java.io.IOException;
import java.io.OutputStream;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import org.apache.poi.ss.usermodel.BuiltinFormats;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.context.MessageSource;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;

import ru.eltex.producthub.crm.domain.DealData.Deal;
import ru.eltex.producthub.crm.domain.DealData.Item;
import ru.eltex.producthub.crm.domain.DealForms.Filter;
import ru.eltex.producthub.security.HubUserDetails;

/** Выгрузка реестра сделок в Excel: те же фильтры и права, что на экране. Второй лист - спецификации этих сделок. */
@Service
public class DealExportService {

    /** Больше строк в один файл не попадает: лист с предупреждением говорит, что выборку надо сузить. */
    static final int LIMIT = 20_000;
    private static final int CHUNK = 1000;
    private static final Locale RU = Locale.forLanguageTag("ru");
    private static final List<String> DEAL_HEADERS = List.of("crm.deal.number", "crm.deal.legacyNumber", "crm.deal.name",
            "crm.deal.company", "crm.deal.site", "crm.deal.stage", "crm.deal.state", "crm.deal.outcome", "crm.owner", "crm.direction",
            "crm.deal.type", "crm.deal.category", "crm.deal.priority", "crm.deal.partnerCompany", "crm.deal.partnerContact",
            "crm.deal.priceType", "crm.deal.amount", "crm.deal.currency", "crm.deal.expectedPayment", "crm.deal.registration",
            "crm.deal.registrationUntil", "crm.deal.next", "crm.deal.dueOn", "crm.deal.createdOn", "crm.deal.updatedOn",
            "crm.deal.description");
    private static final List<String> ITEM_HEADERS = List.of("crm.deal.number", "crm.deal.name", "crm.deal.company", "crm.item.article",
            "crm.item.sku", "crm.item.quantity", "crm.item.note");

    private final DealService deals;
    private final DealSpecificationService specifications;
    private final MessageSource messages;

    public DealExportService(DealService deals, DealSpecificationService specifications, MessageSource messages) {
        this.deals = deals;
        this.specifications = specifications;
        this.messages = messages;
    }

    /** Готовая выборка: читается до начала ответа, чтобы ошибка прав или базы не оборвала файл на середине. */
    public record Export(List<Deal> deals, long total, List<Item> items) {
    }

    public Export load(HubUserDetails user, Filter filter) {
        Page<Deal> page = deals.export(user, filter, LIMIT);
        List<Long> ids = page.getContent().stream().map(Deal::id).toList();
        List<Item> items = new ArrayList<>();
        for (int from = 0; from < ids.size(); from += CHUNK) {
            items.addAll(specifications.itemsOf(ids.subList(from, Math.min(ids.size(), from + CHUNK))));
        }
        return new Export(page.getContent(), page.getTotalElements(), items);
    }

    public void write(Export export, OutputStream out) throws IOException {
        try (var book = new SXSSFWorkbook(100)) {
            CellStyle head = book.createCellStyle();
            Font bold = book.createFont();
            bold.setBold(true);
            head.setFont(bold);
            CellStyle date = book.createCellStyle();
            date.setDataFormat(book.createDataFormat().getFormat("dd.mm.yyyy"));
            CellStyle money = book.createCellStyle();
            money.setDataFormat((short) BuiltinFormats.getBuiltinFormat("#,##0.00"));

            Sheet sheet = sheet(book, "crm.deals", DEAL_HEADERS, head);
            for (Deal d : export.deals()) {
                Row row = sheet.createRow(sheet.getLastRowNum() + 1);
                Object[] cells = {d.number(), d.legacyNumber(), d.name(), d.companyName(), d.siteName(), d.stageName(),
                        text("crm.deal.state." + d.state()), d.outcome().isEmpty() ? "" : text("crm.deal.outcome." + d.outcome()),
                        d.ownerName(), d.direction(), text("crm.deal.type." + d.dealType()),
                        text("crm.deal.category." + d.managerCategory()), text("crm.deal.priority." + d.priority()),
                        d.partnerCompanyName(), d.partnerContactName(), d.priceTypeName(), d.amount(), d.currency(),
                        d.expectedPaymentOn(), d.registrationRef(), d.registrationUntil(), d.nextTitle(), d.nextDue(),
                        d.createdAt().toLocalDate(), d.updatedAt().toLocalDate(), d.description()};
                fill(row, cells, date, money);
            }
            Map<Long, Deal> byId = export.deals().stream().collect(Collectors.toMap(Deal::id, d -> d));
            Sheet lines = sheet(book, "crm.deal.specificationItems", ITEM_HEADERS, head);
            for (Item i : export.items()) {
                Deal d = byId.get(i.dealId());
                fill(lines.createRow(lines.getLastRowNum() + 1), new Object[] {d.number(), d.name(), d.companyName(), i.article(),
                        i.model(), i.quantity(), i.note()}, date, money);
            }
            if (export.total() > export.deals().size()) {
                Sheet notice = book.createSheet(text("crm.export.notice"));
                notice.createRow(0).createCell(0).setCellValue(
                        messages.getMessage("crm.export.limited", new Object[] {export.deals().size(), export.total()}, RU));
            }
            book.write(out);
        }
    }

    private Sheet sheet(SXSSFWorkbook book, String title, List<String> headers, CellStyle style) {
        Sheet sheet = book.createSheet(text(title));
        Row row = sheet.createRow(0);
        for (int i = 0; i < headers.size(); i++) {
            var cell = row.createCell(i);
            cell.setCellValue(text(headers.get(i)));
            cell.setCellStyle(style);
            sheet.setColumnWidth(i, 20 * 256);
        }
        sheet.createFreezePane(0, 1);
        return sheet;
    }

    private static void fill(Row row, Object[] values, CellStyle date, CellStyle money) {
        for (int i = 0; i < values.length; i++) {
            switch (values[i]) {
                case null -> { }
                case LocalDate day -> {
                    var cell = row.createCell(i);
                    cell.setCellValue(day);
                    cell.setCellStyle(date);
                }
                case java.math.BigDecimal amount -> {
                    var cell = row.createCell(i);
                    cell.setCellValue(amount.doubleValue());
                    cell.setCellStyle(money);
                }
                case Integer number -> row.createCell(i).setCellValue(number);
                default -> row.createCell(i).setCellValue(values[i].toString());
            }
        }
    }

    private String text(String key) {
        return messages.getMessage(key, null, RU);
    }
}
