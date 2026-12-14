package ru.eltex.producthub.dashboard.service;

import java.util.List;

/**
 * Готовое содержимое одного виджета. Заполнены только поля его вида.
 * level - цвет статуса: bad (срочно), warn (внимание), ok (норма), info (совет) или пусто.
 */
public record WidgetData(String id, Kind kind, String moreUrl, Kpi kpi, List<Row> rows, List<Cell> cells, Table table,
                         List<Tip> tips, List<Link> links, String empty, String total) {

    /** Строк в самом большом виде (L); остальные размеры показывают меньше. */
    public static final int ROWS = 8;
    /** Сколько строк запрашивать у списков: лишние нужны только для счетчика в виде S ("20+"). */
    public static final int FETCH = 21;

    /** Вид отображения. */
    public enum Kind { KPI, LIST, BARS, NUMS, TABLE, TIPS, LINKS, DENIED }

    /** Главная цифра виджета. */
    public record Kpi(String value, String sub, String url, String level) {
    }

    /** Строка списка или столбец: pct - длина полоски от 0 до 100. */
    public record Row(String title, String sub, String right, String url, String level, int pct) {
    }

    public record Cell(String value, String label, String url, String level) {
    }

    /** keyColumn - главная колонка, которая остается в виде S рядом с первой. */
    public record Table(List<String> head, List<List<Cell>> rows, int keyColumn) {
    }

    /** Подсказка системы: ключ для "скрыть", уровень, текст и действие. */
    public record Tip(String key, String level, String text, String action, String url) {
    }

    public record Link(String label, String url) {
    }

    public static WidgetData kpi(String id, Kpi kpi, List<Row> rows, String moreUrl) {
        return new WidgetData(id, Kind.KPI, moreUrl, kpi, rows, List.of(), null, List.of(), List.of(), null, null);
    }

    /** Список: rows может быть длиннее ROWS (до FETCH) - тогда в счетчике "20+", а показываются первые ROWS. */
    public static WidgetData list(String id, List<Row> rows, String moreUrl, String empty) {
        String total = rows.size() >= FETCH ? (FETCH - 1) + "+" : String.valueOf(rows.size());
        return new WidgetData(id, Kind.LIST, moreUrl, null, rows.stream().limit(ROWS).toList(), List.of(), null, List.of(), List.of(),
                empty, total);
    }

    public static WidgetData bars(String id, List<Row> rows, String moreUrl, String empty) {
        return new WidgetData(id, Kind.BARS, moreUrl, null, rows, List.of(), null, List.of(), List.of(), empty, null);
    }

    /** Несколько чисел; rows - пояснение, которое видно только в большом виде. */
    public static WidgetData nums(String id, List<Cell> cells, List<Row> rows, String moreUrl) {
        return new WidgetData(id, Kind.NUMS, moreUrl, null, rows, cells, null, List.of(), List.of(), null, null);
    }

    public static WidgetData table(String id, Table table, String moreUrl, String empty) {
        return new WidgetData(id, Kind.TABLE, moreUrl, null, List.of(), List.of(), table, List.of(), List.of(), empty,
                String.valueOf(table.rows().size()));
    }

    public static WidgetData tips(String id, List<Tip> tips, String empty) {
        return new WidgetData(id, Kind.TIPS, null, null, List.of(), List.of(), null, tips, List.of(), empty, String.valueOf(tips.size()));
    }

    public static WidgetData links(String id, List<Link> links) {
        return new WidgetData(id, Kind.LINKS, null, null, List.of(), List.of(), null, List.of(), links, null, null);
    }

    public static WidgetData denied(String id) {
        return new WidgetData(id, Kind.DENIED, null, null, List.of(), List.of(), null, List.of(), List.of(), null, null);
    }

    /** Длина полоски для столбцов: от наибольшего значения. */
    public static int pct(long n, long max) {
        return max <= 0 || n <= 0 ? 0 : (int) Math.max(2, Math.round(n * 100.0 / max));
    }
}
