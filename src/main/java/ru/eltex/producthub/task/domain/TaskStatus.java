package ru.eltex.producthub.task.domain;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Колонки канбана. Основные четыре: Новые, В работе, На проверке, Закрыто. На своих досках можно добавлять
 * дополнительные колонки EXTRA_1..EXTRA_6 (всего до 10); они показываются между "На проверке" и "Закрыто".
 */
public enum TaskStatus {
    NEW, IN_PROGRESS, REVIEW, DONE, EXTRA_1, EXTRA_2, EXTRA_3, EXTRA_4, EXTRA_5, EXTRA_6;

    /** Максимум колонок на своей доске. */
    public static final int MAX_COLUMNS = 10;

    private static final List<TaskStatus> CORE = List.of(NEW, IN_PROGRESS, REVIEW, DONE);

    /** Порядок слева направо: закрывающая колонка всегда последняя. */
    private static final List<TaskStatus> DISPLAY = display();

    private static List<TaskStatus> display() {
        List<TaskStatus> r = new ArrayList<>(List.of(NEW, IN_PROGRESS, REVIEW));
        for (TaskStatus s : values()) {
            if (s.isExtra()) {
                r.add(s);
            }
        }
        r.add(DONE);
        return List.copyOf(r);
    }

    public boolean isExtra() {
        return name().startsWith("EXTRA_");
    }

    /** Четыре основные колонки (системная доска "Входящие запросы", задачи CRM). */
    public static List<TaskStatus> core() {
        return CORE;
    }

    /** Все возможные колонки в порядке показа. */
    public static List<TaskStatus> displayOrder() {
        return DISPLAY;
    }

    /** Данные колонки в порядке показа. */
    public static List<TaskStatus> ordered(Set<TaskStatus> present) {
        return DISPLAY.stream().filter(present::contains).toList();
    }

    public static Set<TaskStatus> coreSet() {
        return EnumSet.copyOf(CORE);
    }
}
