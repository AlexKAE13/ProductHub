package ru.eltex.producthub.crm.repo;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import ru.eltex.producthub.crm.domain.DealData.ManagerCategory;

/** План продаж и данные об оплате сделок. */
@Repository
public class SalesPlanRepository {

    public record Payment(BigDecimal equipmentAmount, LocalDate paidOn, LocalDate paidOn1c) {
    }

    /** Закрытая выигранная сделка с оплатой: сумма в валюте сделки и дата, по которой она идет в факт. */
    public record Paid(long dealId, long ownerId, String currency, BigDecimal amount, LocalDate paidOn) {
    }

    /** План на месяц: userId = 0 - отдел. */
    public record PlanRow(long userId, YearMonth month, BigDecimal amount) {
    }

    /** Неоплаченная сделка с ожидаемой датой оплаты. won - уже выиграна, ждем только деньги. */
    public record Expected(long dealId, String dealName, String company, String owner, LocalDate expectedOn, String currency,
                           BigDecimal amount, ManagerCategory category, boolean won) {
    }

    private final JdbcClient db;

    public SalesPlanRepository(JdbcClient db) {
        this.db = db;
    }

    public BigDecimal usdRate() {
        return db.sql("select setting_value from crm_plan_setting where code = 'usd_rate'").query(String.class).optional()
                .map(BigDecimal::new).orElse(BigDecimal.valueOf(90));
    }

    public void setUsdRate(BigDecimal rate) {
        db.sql("update crm_plan_setting set setting_value = :v where code = 'usd_rate'").param("v", rate.toPlainString()).update();
    }

    public Payment payment(long dealId) {
        return db.sql("select equipment_amount, paid_on, paid_on_1c from crm_deal where id = :id").param("id", dealId)
                .query((rs, i) -> new Payment(rs.getBigDecimal(1), rs.getObject(2, LocalDate.class), rs.getObject(3, LocalDate.class)))
                .single();
    }

    public void setPayment(long dealId, BigDecimal equipmentAmount, LocalDate paidOn) {
        db.sql("update crm_deal set equipment_amount = :e, paid_on = :p, version = version + 1, updated_at = current_timestamp"
                + " where id = :id").param("e", equipmentAmount).param("p", paidOn).param("id", dealId).update();
    }

    /** Планы команды за месяцы с from по last включительно. */
    public List<PlanRow> plans(String team, YearMonth from, YearMonth last) {
        return db.sql("""
                select user_id, plan_year, plan_month, amount_rub from crm_sales_plan
                where team_code = :t and plan_year * 12 + plan_month between :from and :last
                """).param("t", team).param("from", index(from)).param("last", index(last))
                .query((rs, i) -> new PlanRow(rs.getLong(1), YearMonth.of(rs.getInt(2), rs.getInt(3)), rs.getBigDecimal(4))).list();
    }

    private static int index(YearMonth month) {
        return month.getYear() * 12 + month.getMonthValue();
    }

    /** Пустая сумма удаляет план. */
    public void savePlan(String team, long userId, int year, int month, BigDecimal amount) {
        db.sql("delete from crm_sales_plan where team_code = :t and user_id = :u and plan_year = :y and plan_month = :m")
                .param("t", team).param("u", userId).param("y", year).param("m", month).update();
        if (amount != null) {
            db.sql("insert into crm_sales_plan (team_code, user_id, plan_year, plan_month, amount_rub) values (:t, :u, :y, :m, :a)")
                    .param("t", team).param("u", userId).param("y", year).param("m", month).param("a", amount).update();
        }
    }

    /**
     * Сделки в факте периода: выиграны, закрыты, оплачены целиком. Дата оплаты - из 1С, а если ее нет, введенная вручную.
     * Сумма - оборудование, а если оно не указано, вся сумма сделки.
     */
    public List<Paid> paid(String team, LocalDate from, LocalDate until) {
        return db.sql("""
                select d.id deal_id, d.owner_id, d.currency, coalesce(d.equipment_amount, d.amount) amount,
                       coalesce(d.paid_on_1c, d.paid_on) paid_on
                from crm_deal d join crm_company c on c.id = d.company_id
                where c.team_code = :t and c.deleted = false and d.deleted = false
                  and d.state = 'CLOSED' and d.outcome = 'WON'
                  and coalesce(d.paid_on_1c, d.paid_on) >= :from and coalesce(d.paid_on_1c, d.paid_on) < :until
                  and coalesce(d.equipment_amount, d.amount) is not null
                """).param("t", team).param("from", from).param("until", until).query(Paid.class).list();
    }

    /**
     * Сделки, оплату которых ждем в периоде: активные и выигранные без даты оплаты. На паузе и сервисные не берем
     * (в прогнозе только оборудование). owner - только сделки этого менеджера, пусто - вся команда.
     */
    public List<Expected> expected(String team, Long owner, LocalDate from, LocalDate until) {
        return db.sql("""
                select d.id deal_id, d.name deal_name, c.name company, u.full_name owner, d.expected_payment_on expected_on,
                       d.currency, coalesce(d.equipment_amount, d.amount) amount, d.manager_category category,
                       d.state = 'CLOSED' won
                from crm_deal d join crm_company c on c.id = d.company_id join app_user u on u.id = d.owner_id
                where c.team_code = :t and c.deleted = false and d.deleted = false and d.deal_type <> 'SERVICE'
                  and (d.state = 'ACTIVE' or (d.state = 'CLOSED' and d.outcome = 'WON'))
                  and d.paid_on is null and d.paid_on_1c is null
                  and d.expected_payment_on >= :from and d.expected_payment_on < :until
                  and (:everyone = true or d.owner_id = :owner)
                order by d.expected_payment_on, d.id
                """).param("t", team).param("from", from).param("until", until).param("everyone", owner == null)
                .param("owner", owner == null ? 0L : owner).query(Expected.class).list();
    }

    public Optional<String> teamOf(long userId) {
        return db.sql("select team_code from crm_member where user_id = :u").param("u", userId).query(String.class).optional();
    }
}
