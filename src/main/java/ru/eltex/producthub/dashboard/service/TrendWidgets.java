package ru.eltex.producthub.dashboard.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;

import ru.eltex.producthub.crm.domain.CrmData.Scope;
import ru.eltex.producthub.dashboard.repo.DashboardCrmQueries.Money;
import ru.eltex.producthub.dashboard.repo.DashboardTrendQueries;
import ru.eltex.producthub.dashboard.repo.DashboardTrendQueries.Move;
import ru.eltex.producthub.dashboard.service.Period.Range;
import ru.eltex.producthub.dashboard.service.Period.Span;
import ru.eltex.producthub.dashboard.service.WidgetData.Cell;
import ru.eltex.producthub.dashboard.service.WidgetData.Kpi;
import ru.eltex.producthub.dashboard.service.WidgetData.Row;
import ru.eltex.producthub.dashboard.service.WidgetData.Table;

/**
 * Динамика за период: новые сделки, продвижение по этапам, выигранные и проигранные, сравнение с прошлым периодом.
 * Суммы пересчитываются в рубли по курсу из настройки producthub.crm.usd-rate (валюты, кроме RUB и USD, в сумме не участвуют).
 * Дата выигрыша берется из журнала сделки (событие закрытия): отдельной даты оплаты в данных пока нет.
 */
@Component
public class TrendWidgets {

    public static final List<String> IDS = List.of("trend-summary", "trend-new", "trend-moves", "trend-won");

    private static final Locale RU = Locale.forLanguageTag("ru");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM");

    private final DashboardTrendQueries queries;
    private final MessageSource messages;
    private final BigDecimal usdRate;

    public TrendWidgets(DashboardTrendQueries queries, MessageSource messages,
                        @Value("${producthub.crm.usd-rate:90}") BigDecimal usdRate) {
        this.queries = queries;
        this.messages = messages;
        this.usdRate = usdRate;
    }

    /** Сколько всего сделок и сумма в рублях за один период. */
    record Totals(long created, BigDecimal createdRub, long moves, long moved, long won, BigDecimal wonRub, long lost) {
    }

    Totals totals(Scope scope, Span s) {
        return new Totals(queries.newCount(scope, s.from(), s.to()), rub(queries.newAmounts(scope, s.from(), s.to())),
                queries.moveCount(scope, s.from(), s.to()), queries.movedDeals(scope, s.from(), s.to()),
                queries.closedCount(scope, "WON", s.from(), s.to()), rub(queries.closedAmounts(scope, "WON", s.from(), s.to())),
                queries.closedCount(scope, "LOST", s.from(), s.to()));
    }

    /** Для тестов: выиграно, смен этапа и новых сделок за текущий период. */
    public long[] totalsFor(Scope scope, Period period, java.time.LocalDate today) {
        Totals t = totals(scope, period.range(today).current());
        return new long[] {t.won(), t.moves(), t.created()};
    }

    public BigDecimal rub(List<Money> sums) {
        BigDecimal total = BigDecimal.ZERO;
        for (Money m : sums) {
            if (m.amount() == null) {
                continue;
            }
            if ("RUB".equals(m.currency())) {
                total = total.add(m.amount());
            } else if ("USD".equals(m.currency())) {
                total = total.add(m.amount().multiply(usdRate));
            }
        }
        return total.setScale(0, RoundingMode.HALF_UP);
    }

    public WidgetData render(String id, Scope scope, Period period, java.time.LocalDate today) {
        Range r = period.range(today);
        Totals now = totals(scope, r.current());
        Totals before = totals(scope, r.previous());
        String span = span(r);
        return switch (id) {
            case "trend-new" -> WidgetData.kpi(id, new Kpi(String.valueOf(now.created()),
                    msg("dashboard.trend.new.sub", money(now.createdRub()), change(now.created(), before.created())),
                    "/crm/deals?sort=CREATED", level(now.created(), before.created(), true)), List.of(), null);
            case "trend-won" -> WidgetData.kpi(id, new Kpi(String.valueOf(now.won()),
                    msg("dashboard.trend.won.sub", money(now.wonRub()), change(now.won(), before.won())),
                    "/crm/deals?state=CLOSED", level(now.won(), before.won(), true)), List.of(), null);
            case "trend-moves" -> {
                List<Row> rows = new ArrayList<>();
                for (Move m : queries.moves(scope, r.current().from(), r.current().to(), WidgetData.ROWS)) {
                    rows.add(new Row(m.dealName(), m.companyName(), m.fromStage() + " → " + m.toStage(), "/crm/deals/" + m.dealId(), "", 0));
                }
                yield WidgetData.kpi(id, new Kpi(String.valueOf(now.moved()),
                        msg("dashboard.trend.moves.sub", now.moves(), change(now.moved(), before.moved())), null,
                        level(now.moved(), before.moved(), true)), rows, null);
            }
            default -> summary(id, now, before, span);
        };
    }

    private WidgetData summary(String id, Totals now, Totals before, String span) {
        List<List<Cell>> rows = new ArrayList<>();
        rows.add(row("dashboard.trend.row.created", String.valueOf(now.created()), String.valueOf(before.created()),
                now.created(), before.created(), true));
        rows.add(row("dashboard.trend.row.createdSum", money(now.createdRub()), money(before.createdRub()),
                now.createdRub().longValue(), before.createdRub().longValue(), true));
        rows.add(row("dashboard.trend.row.moved", String.valueOf(now.moved()), String.valueOf(before.moved()),
                now.moved(), before.moved(), true));
        rows.add(row("dashboard.trend.row.won", String.valueOf(now.won()), String.valueOf(before.won()), now.won(), before.won(), true));
        rows.add(row("dashboard.trend.row.wonSum", money(now.wonRub()), money(before.wonRub()),
                now.wonRub().longValue(), before.wonRub().longValue(), true));
        rows.add(row("dashboard.trend.row.lost", String.valueOf(now.lost()), String.valueOf(before.lost()),
                now.lost(), before.lost(), false));
        List<String> head = List.of(span, msg("dashboard.trend.now"), msg("dashboard.trend.before"), msg("dashboard.trend.delta"));
        return WidgetData.table(id, new Table(head, rows, 1), "/crm/deals", msg("dashboard.trend.empty"));
    }

    private List<Cell> row(String label, String now, String before, long nowN, long beforeN, boolean moreIsBetter) {
        return List.of(new Cell(msg(label), null, null, ""), new Cell(now, null, null, ""), new Cell(before, null, null, ""),
                new Cell(change(nowN, beforeN), null, null, level(nowN, beforeN, moreIsBetter)));
    }

    /** Подпись периода: "16.12 - 21.12 к 9.12 - 14.12". */
    String span(Range r) {
        return days(r.current()) + " " + msg("dashboard.trend.versus") + " " + days(r.previous());
    }

    private static String days(Span s) {
        return s.from().isEqual(s.to()) ? s.from().format(DAY) : s.from().format(DAY) + " - " + s.to().format(DAY);
    }

    /** Изменение к прошлому периоду: "+25%", "-3%", "новое" (в прошлом было 0), "без изменений". */
    String change(long now, long before) {
        if (now == before) {
            return msg("dashboard.trend.same");
        }
        if (before == 0) {
            return msg("dashboard.trend.new");
        }
        long pct = Math.round((now - before) * 100.0 / before);
        return (pct > 0 ? "+" : "") + pct + "%";
    }

    static String level(long now, long before, boolean moreIsBetter) {
        if (now == before) {
            return "";
        }
        return (now > before) == moreIsBetter ? "ok" : "warn";
    }

    private String money(BigDecimal rub) {
        DecimalFormat f = new DecimalFormat("#,##0.#", DecimalFormatSymbols.getInstance(RU));
        String value;
        if (rub.compareTo(BigDecimal.valueOf(1_000_000)) >= 0) {
            value = f.format(rub.divide(BigDecimal.valueOf(1_000_000), 1, RoundingMode.HALF_UP)) + " " + msg("dashboard.mln");
        } else if (rub.compareTo(BigDecimal.valueOf(1_000)) >= 0) {
            value = f.format(rub.divide(BigDecimal.valueOf(1_000), 0, RoundingMode.HALF_UP)) + " " + msg("dashboard.thousand");
        } else {
            value = f.format(rub);
        }
        return value + " ₽";
    }

    private String msg(String key, Object... args) {
        return messages.getMessage(key, args, key, RU);
    }
}
