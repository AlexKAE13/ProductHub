package ru.eltex.producthub.crm.domain;

import java.util.List;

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
                              String identifierNumber, String address) {
    }

    public record Site(long id, SiteKind kind, String name, String city, String address) {
    }

    public record Contact(long id, String name, String position, String email, String phone, long version,
                          List<Site> sites) {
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
                         List<Assignment> assignments, List<AuditLog> history) {
    }
}
