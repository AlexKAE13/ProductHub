package ru.eltex.producthub.crm.service;

import static ru.eltex.producthub.crm.domain.DealForms.clean;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import ru.eltex.producthub.crm.domain.DealData.EventKind;
import ru.eltex.producthub.crm.domain.DealData.Item;
import ru.eltex.producthub.crm.domain.DealData.SkuDeal;
import ru.eltex.producthub.crm.domain.DealForms.ItemForm;
import ru.eltex.producthub.crm.repo.DealExtrasRepository;
import ru.eltex.producthub.crm.repo.DealRepository;
import ru.eltex.producthub.security.HubUserDetails;
import ru.eltex.producthub.sku.service.ModelNormalizer;

/** Спецификация сделки: какие артикулы и сколько. По ней карточка SKU показывает свои сделки. */
@Service
@Transactional(readOnly = true)
public class DealSpecificationService {

    static final int MAX_QUANTITY = 1_000_000;
    private static final int MAX_LINES = 500;
    private static final int CARD_DEALS = 10;
    private static final Pattern NUMBER = Pattern.compile("[0-9]{1,7}");

    private final DealExtrasRepository repo;
    private final DealRepository deals;
    private final DealService service;
    private final CrmAccess access;

    public DealSpecificationService(DealExtrasRepository repo, DealRepository deals, DealService service, CrmAccess access) {
        this.repo = repo;
        this.deals = deals;
        this.service = service;
        this.access = access;
    }

    /** Блок сделок на карточке SKU: первые сделки, их число и количество штук в незакрытых. */
    public record SkuDeals(List<SkuDeal> deals, int total, long openQuantity) {
    }

    /** Результат вставки списком: сколько строк принято и какие строки не разобраны. */
    public record Pasted(int added, List<Integer> rejected) {
    }

    private record Line(String article, String normalized, int quantity, String note) {
    }

    public List<Item> items(HubUserDetails user, long deal) {
        service.deal(user, deal);
        return repo.items(List.of(deal));
    }

    /** Строки для сделок, которые вызывающий сервис уже отобрал с учетом прав. */
    List<Item> itemsOf(Collection<Long> visibleDeals) {
        return repo.items(visibleDeals);
    }

    /** Пусто, если CRM пользователю недоступна: тогда блока на карточке нет. */
    public Optional<SkuDeals> forSku(HubUserDetails user, long sku, String normalized) {
        return access.find(user).map(scope -> {
            List<SkuDeal> all = deals.skuDeals(scope, sku, normalized);
            return new SkuDeals(all.stream().limit(CARD_DEALS).toList(), all.size(),
                    all.stream().filter(d -> !"CLOSED".equals(d.state())).mapToLong(SkuDeal::quantity).sum());
        });
    }

    @Transactional
    public void add(HubUserDetails user, long deal, ItemForm form) {
        service.lockVisible(user, deal);
        Line line = line(form.article(), form.quantity(), form.note())
                .orElseThrow(() -> new CrmRuleException("crm.deal.error.article"));
        if (repo.itemByArticle(deal, line.normalized()).isPresent()) {
            throw new CrmRuleException("crm.deal.error.articleTwice");
        }
        repo.addItem(deal, line.article(), line.normalized(), line.quantity(), line.note());
        service.record(user, deal, EventKind.ITEM, line.article(), "", line.quantity() + " шт.");
    }

    /**
     * Вставка списком из Excel или письма: в строке артикул, количество и необязательный комментарий через табуляцию
     * или точку с запятой. Повтор артикула меняет количество уже имеющейся строки.
     */
    @Transactional
    public Pasted paste(HubUserDetails user, long deal, String text) {
        service.lockVisible(user, deal);
        String[] rows = clean(text).split("\\R");
        if (rows.length > MAX_LINES) {
            throw new CrmRuleException("crm.deal.error.pasteLimit");
        }
        Map<String, Line> accepted = new LinkedHashMap<>();
        List<Integer> rejected = new ArrayList<>();
        for (int i = 0; i < rows.length; i++) {
            if (rows[i].isBlank()) {
                continue;
            }
            String[] cells = rows[i].split("[\\t;]", 3);
            String amount = cells.length < 2 ? "" : cells[1].replaceAll("[\\s\\u00a0]", "");
            Optional<Line> line = NUMBER.matcher(amount).matches()
                    ? line(cells[0], Integer.parseInt(amount), cells.length < 3 ? "" : cells[2]) : Optional.empty();
            if (line.isEmpty()) {
                rejected.add(i + 1);
            } else {
                accepted.merge(line.get().normalized(), line.get(), (a, b) -> b);
            }
        }
        for (Line line : accepted.values()) {
            Optional<Long> existing = repo.itemByArticle(deal, line.normalized());
            if (existing.isPresent()) {
                repo.editItem(existing.get(), line.quantity(), line.note());
            } else {
                repo.addItem(deal, line.article(), line.normalized(), line.quantity(), line.note());
            }
        }
        if (!accepted.isEmpty()) {
            service.record(user, deal, EventKind.ITEM, "Вставлено списком, строк: " + accepted.size(), "", "");
        }
        return new Pasted(accepted.size(), rejected);
    }

    @Transactional
    public void edit(HubUserDetails user, long deal, long item, Integer quantity, String note) {
        service.lockVisible(user, deal);
        Item before = item(deal, item);
        Line line = line(before.article(), quantity, note).orElseThrow(() -> new CrmRuleException("crm.deal.error.article"));
        repo.editItem(item, line.quantity(), line.note());
        if (line.quantity() != before.quantity()) {
            service.record(user, deal, EventKind.ITEM, before.article(), before.quantity() + " шт.", line.quantity() + " шт.");
        }
    }

    @Transactional
    public void remove(HubUserDetails user, long deal, long item) {
        service.lockVisible(user, deal);
        Item before = item(deal, item);
        repo.removeItem(item);
        service.record(user, deal, EventKind.ITEM, "Удалена строка: " + before.article(), "", "");
    }

    private Item item(long deal, long id) {
        return repo.item(deal, id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private static Optional<Line> line(String article, Integer quantity, String note) {
        String name = clean(article);
        String normalized = ModelNormalizer.normalize(name);
        String comment = clean(note);
        boolean valid = !normalized.isEmpty() && name.length() <= 120 && normalized.length() <= 120
                && quantity != null && quantity > 0 && quantity <= MAX_QUANTITY && comment.length() <= 500;
        return valid ? Optional.of(new Line(name, normalized, quantity, comment)) : Optional.empty();
    }
}
