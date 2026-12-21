package ru.eltex.producthub.crm.repo;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** План продаж и данные об оплате сделок. */
@Repository
public class SalesPlanRepository {

    public record Payment(BigDecimal equipmentAmount, LocalDate paidOn, LocalDate paidOn1c) {
    }

    /** Закрытая выигранная сделка с оплатой: сумма в валюте сделки и дата, по которой она идет в факт. */
    public record Paid(long dealId, long ownerId, String currency, BigDecimal amount) {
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

    /** Планы месяца: ключ - id менеджера, 0 - отдел. */
    public Map<Long, BigDecimal> plans(String team, int year, int month) {
        return db.sql("select user_id, amount_rub from crm_sales_plan where team_code = :t and plan_year = :y and plan_month = :m")
                .param("t", team).param("y", year).param("m", month)
                .query((rs, i) -> Map.entry(rs.getLong(1), rs.getBigDecimal(2))).list().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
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
     * Сделки в факте месяца: выиграны, закрыты, оплачены целиком. Дата оплаты - из 1С, а если ее нет, введенная вручную.
     * Сумма - оборудование, а если оно не указано, вся сумма сделки.
     */
    public List<Paid> paid(String team, LocalDate from, LocalDate until) {
        return db.sql("""
                select d.id deal_id, d.owner_id, d.currency, coalesce(d.equipment_amount, d.amount) amount
                from crm_deal d join crm_company c on c.id = d.company_id
                where c.team_code = :t and c.deleted = false and d.deleted = false
                  and d.state = 'CLOSED' and d.outcome = 'WON'
                  and coalesce(d.paid_on_1c, d.paid_on) >= :from and coalesce(d.paid_on_1c, d.paid_on) < :until
                  and coalesce(d.equipment_amount, d.amount) is not null
                """).param("t", team).param("from", from).param("until", until).query(Paid.class).list();
    }

    public Optional<String> teamOf(long userId) {
        return db.sql("select team_code from crm_member where user_id = :u").param("u", userId).query(String.class).optional();
    }
}
