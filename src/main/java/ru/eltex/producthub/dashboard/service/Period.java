package ru.eltex.producthub.dashboard.service;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;

/**
 * Период дашборда: неделя, месяц или квартал. Берется календарный период "с начала по сегодня" и сравнивается
 * с прошлым таким же периодом на то же число прошедших дней, поэтому середину месяца не сравнивают с целым прошлым месяцем.
 */
public enum Period {
    WEEK, MONTH, QUARTER;

    /** Отрезок дат, обе границы включительно. */
    public record Span(LocalDate from, LocalDate to) {
    }

    /** Текущий и прошлый период. */
    public record Range(Period period, Span current, Span previous) {
    }

    public static Period parse(String value) {
        if (value != null) {
            for (Period p : values()) {
                if (p.name().equalsIgnoreCase(value.strip())) {
                    return p;
                }
            }
        }
        return MONTH;
    }

    public Range range(LocalDate today) {
        LocalDate start = start(today);
        LocalDate prevStart = switch (this) {
            case WEEK -> start.minusWeeks(1);
            case MONTH -> start.minusMonths(1);
            case QUARTER -> start.minusMonths(3);
        };
        long elapsed = java.time.temporal.ChronoUnit.DAYS.between(start, today);
        LocalDate prevEnd = prevStart.plusDays(elapsed);
        if (!prevEnd.isBefore(start)) {
            prevEnd = start.minusDays(1);
        }
        return new Range(this, new Span(start, today), new Span(prevStart, prevEnd));
    }

    private LocalDate start(LocalDate today) {
        return switch (this) {
            case WEEK -> today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            case MONTH -> today.withDayOfMonth(1);
            case QUARTER -> today.withDayOfMonth(1).withMonth((today.getMonthValue() - 1) / 3 * 3 + 1);
        };
    }
}
