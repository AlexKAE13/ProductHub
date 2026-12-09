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

    public record Company(long id, String name, String category, String region, String industry, String channel,
                          long version) {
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
