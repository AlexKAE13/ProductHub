package ru.eltex.producthub.crm.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import ru.eltex.producthub.crm.domain.DealData.EventKind;
import ru.eltex.producthub.crm.domain.DealForms.DealForm;
import ru.eltex.producthub.crm.repo.DealRepository;
import ru.eltex.producthub.crm.repo.PipelineRepository;

@Component
@Profile("dev")
@Order(20)
@ConditionalOnProperty(name = "producthub.crm.demo", havingValue = "true")
public class DealDemoData implements ApplicationRunner {

    private static final String TEAM = "crm-demo";
    private final JdbcTemplate db;
    private final PipelineRepository pipelines;
    private final DealRepository deals;
    private final DealService service;

    public DealDemoData(JdbcTemplate db, PipelineRepository pipelines, DealRepository deals, DealService service) {
        this.db = db;
        this.pipelines = pipelines;
        this.deals = deals;
        this.service = service;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (!pipelines.pipelines(TEAM, true).isEmpty()) {
            return;
        }
        long funnel = pipelines.add(TEAM, "Основная воронка");
        List<String> names = List.of("Первичный контакт", "Квалификация проекта", "Проработка решения",
                "КП отправлено", "КП согласовано", "Оплата / Отгрузка");
        List<String> hints = List.of("Уточнить запрос заказчика", "Проверить задачу и сроки", "Подобрать оборудование",
                "Получить обратную связь по КП", "Согласовать коммерческие условия", "Сопроводить исполнение");
        for (int i = 0; i < names.size(); i++) {
            pipelines.addStage(funnel, names.get(i), hints.get(i), (i + 1) * 10);
        }
        pipelines.publish(funnel);
        var stages = pipelines.stages(funnel, false);
        LocalDate today = service.today();
        Long north = company("0000000001");
        Long orion = company("0000000002");
        if (north == null || orion == null) {
            return;
        }
        long first = deals.add(demo("Wi-Fi на Северной площадке (демо)", north, funnel, owner("sales"),
                new BigDecimal("185000.00"), "RUB", today.plusDays(12)), stages.get(0).id());
        long second = deals.add(demo("Связь для Ориона (демо)", orion, funnel, owner("crm-demo-sales"),
                new BigDecimal("6800.00"), "USD", today.minusDays(2)), stages.get(2).id());
        legacy(first, "DEMO-1042", "Переговоры");
        legacy(second, "DEMO-1043", "Регистрация проекта");
        deals.next(first, deals.addTask(first, owner("sales"), "Уточнить перечень площадок", "", today));
    }

    private void legacy(long deal, String number, String status) {
        db.update("update crm_deal set legacy_number = ?, legacy_status = ? where id = ?", number, status, deal);
        deals.event(deal, EventKind.CREATED, "demo", null, "", "", "");
    }

    private Long company(String identifier) {
        return db.queryForObject("""
                select min(c.id) from crm_company c join crm_legal_entity e on e.company_id = c.id
                where c.team_code = ? and c.deleted = false and e.country = 'RU' and e.identifier_number = ?
                """, Long.class, TEAM, identifier);
    }

    private long owner(String login) {
        return db.queryForObject("select id from app_user where login = ?", Long.class, login);
    }

    private static DealForm demo(String name, long company, long pipeline, long owner, BigDecimal amount, String currency, LocalDate until) {
        return new DealForm(name, company, null, pipeline, owner, "Wi-Fi", "", "", "", "", "", "", until, amount, currency, null,
                ru.eltex.producthub.crm.domain.DealData.DealType.PROJECT, ru.eltex.producthub.crm.domain.DealData.ManagerCategory.PIPELINE, null,
                java.util.List.of(), java.util.Map.of());
    }
}
