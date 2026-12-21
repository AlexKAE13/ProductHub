package ru.eltex.producthub.crm.domain;

import java.util.List;
import java.util.stream.Stream;

import ru.eltex.producthub.common.AuditLog;

public final class CrmData {

    private CrmData() {
    }

    public enum SiteKind {
        BRANCH, SITE
    }

    public record Scope(long userId, String team, boolean leading) {
    }

    public record Company(long id, String name, String inn, String category, String region, String industry,
                          String channel, long version) {
    }

    /** Справочные поля компании. Значения ведет руководитель, остальные выбирают из списка. */
    public enum DictionaryKind {
        CATEGORY, REGION, INDUSTRY, CHANNEL
    }

    public record Dictionaries(List<String> categories, List<String> regions, List<String> industries,
                               List<String> channels) {
        public static final Dictionaries EMPTY = new Dictionaries(List.of(), List.of(), List.of(), List.of());

        /** Список для выпадающего поля: значения справочника и текущее значение, если его там нет. */
        public List<String> including(List<String> values, String current) {
            if (current == null || current.isBlank() || values.stream().anyMatch(current::equalsIgnoreCase)) {
                return values;
            }
            var result = new java.util.ArrayList<>(values);
            result.add(current);
            return result;
        }
    }

    public record LegalEntity(long id, long companyId, String name, String country, String identifierType,
                              String identifierNumber, String address, String kpp, String ogrn) {
    }

    public record Site(long id, SiteKind kind, String name, String city, String address, String kpp) {
    }

    public record Contact(long id, String name, String position, String email, String phone, long version,
                          List<Site> sites, Long personId, String prospect, List<CompanyRef> otherCompanies) {
    }

    /** Ссылка на компанию (название и id) для связей холдинга и слияния. */
    public record CompanyRef(long id, String name) {
    }

    /** Реквизиты и признаки компании, которых нет в списках. Читаются только в карточке. */
    public record Profile(String fullName, String shortName, String kpp, String ogrn, String country,
                          String macroregion, String locality, String activityType, String priceLevel, String workTerms,
                          boolean blacklisted, String blacklistReason, boolean archived, boolean projectsForbidden,
                          String projectsForbiddenReason, long version) {
        /** Нет ни одного заполненного реквизита и ни одного признака. */
        public boolean blank() {
            return !blacklisted && !archived && !projectsForbidden
                    && Stream.of(fullName, shortName, kpp, ogrn, country, macroregion, locality, activityType, priceLevel,
                            workTerms, blacklistReason, projectsForbiddenReason).allMatch(value -> value == null || value.isEmpty());
        }
    }

    /** Холдинг: головная организация, дочерние и связанные компании (только те, что видит пользователь). */
    public record Holding(CompanyRef parent, List<CompanyRef> children, List<CompanyRef> related) {
        public static final Holding EMPTY = new Holding(null, List.of(), List.of());
    }

    public record ExternalRef(String system, String externalId, String externalKey) {
    }

    /** Контакт с уровнем перспективности для отчета. */
    public record ProspectRow(long contactId, long companyId, String companyName, String name, String position,
                              String prospect, java.time.LocalDateTime changedAt) {
    }

    /** Человек из других компаний команды, которого можно выбрать при создании контакта. */
    public record PersonOption(long id, String label) {
    }

    public record Manager(long id, String fullName, String login) {
        public String auditLabel() {
            return fullName + " (" + login + ")";
        }
    }

    public record Assignment(long scopeId, String siteName, String direction, long userId, String fullName,
                             String login) {
        public String auditLabel() {
            return fullName + " (" + login + ")";
        }
    }

    public record Detail(Company company, List<LegalEntity> legalEntities, List<Site> sites, List<Contact> contacts,
                         List<Assignment> assignments, List<AuditLog> history, Profile profile, Holding holding,
                         List<ExternalRef> externalRefs) {
    }

    /** Полная история изменений компании постранично. */
    public record HistoryPage(List<AuditLog> rows, int page, long total, int size) {
        public boolean hasNext() {
            return (long) (page + 1) * size < total;
        }

        public boolean hasPrevious() {
            return page > 0;
        }
    }

    public enum Prospect {
        HOT, WARM, COLD
    }
}
