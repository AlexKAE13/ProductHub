package ru.eltex.producthub.crm.domain;

import java.util.List;
import java.util.Locale;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import ru.eltex.producthub.crm.domain.CrmData.SiteKind;

public final class CrmForms {

    private CrmForms() {
    }

    public record CompanyForm(
            @NotBlank @Size(max = 200) String name,
            @Pattern(regexp = "|[0-9]{10}|[0-9]{12}") String inn,
            @Size(max = 100) String category, @Size(max = 100) String region,
            @Size(max = 100) String industry, @Size(max = 100) String channel,
            @PositiveOrZero Long version, Boolean confirmName, Boolean confirmInn) {
        public CompanyForm withDictionaryValues(String category, String region, String industry, String channel) {
            return new CompanyForm(name, inn, category, region, industry, channel, version, confirmName, confirmInn);
        }

        public String value(CrmData.DictionaryKind kind) {
            return switch (kind) {
                case CATEGORY -> category;
                case REGION -> region;
                case INDUSTRY -> industry;
                case CHANNEL -> channel;
            };
        }

        public CompanyForm {
            name = clean(name);
            inn = identifier(inn);
            category = clean(category);
            region = clean(region);
            industry = clean(industry);
            channel = clean(channel);
        }
    }

    public record LegalForm(
            @NotBlank @Size(max = 200) String name,
            @Pattern(regexp = "[A-Z]{2}") String country,
            @NotBlank @Size(max = 40) String identifierType,
            @NotBlank @Size(max = 80) String identifierNumber,
            @Size(max = 300) String address,
            @Pattern(regexp = "|[0-9]{9}") String kpp, @Pattern(regexp = "|[0-9]{13}|[0-9]{15}") String ogrn) {
        public LegalForm(String name, String country, String identifierType, String identifierNumber, String address) {
            this(name, country, identifierType, identifierNumber, address, "", "");
        }

        public LegalForm {
            name = clean(name);
            country = clean(country).toUpperCase(Locale.ROOT);
            identifierType = clean(identifierType).toUpperCase(Locale.ROOT);
            if ("INN".equals(identifierType)) {
                identifierType = "ИНН";
            }
            identifierNumber = identifier(identifierNumber);
            address = clean(address);
            kpp = identifier(kpp);
            ogrn = identifier(ogrn);
        }
    }

    public record SiteForm(@NotNull SiteKind kind, @NotBlank @Size(max = 200) String name,
                           @Size(max = 120) String city, @Size(max = 300) String address,
                           @Pattern(regexp = "|[0-9]{9}") String kpp) {
        public SiteForm(SiteKind kind, String name, String city, String address) {
            this(kind, name, city, address, "");
        }

        public SiteForm {
            name = clean(name);
            city = clean(city);
            address = clean(address);
            kpp = identifier(kpp);
        }
    }

    public record ContactForm(
            @NotBlank @Size(max = 200) String name, @Size(max = 200) String position,
            @Email @Size(max = 200) String email, @Size(max = 80) String phone,
            @Size(max = 100) List<@Positive Long> siteIds, @PositiveOrZero Long version,
            @Positive Long personId, @Pattern(regexp = "|HOT|WARM|COLD") String prospect) {
        public ContactForm(String name, String position, String email, String phone, List<Long> siteIds, Long version) {
            this(name, position, email, phone, siteIds, version, null, "");
        }

        public ContactForm {
            prospect = clean(prospect);
            name = clean(name);
            position = clean(position);
            email = clean(email);
            phone = clean(phone);
            siteIds = siteIds == null ? List.of() : siteIds;
        }
    }

    /** Реквизиты компании: все поля необязательные. */
    public record ProfileForm(
            @Size(max = 500) String fullName, @Size(max = 200) String shortName,
            @Pattern(regexp = "|[0-9]{9}") String kpp, @Pattern(regexp = "|[0-9]{13}|[0-9]{15}") String ogrn,
            @Size(max = 100) String country, @Size(max = 100) String macroregion, @Size(max = 120) String locality,
            @Size(max = 100) String activityType, @Size(max = 100) String priceLevel,
            @Size(max = 2000) String workTerms, @PositiveOrZero Long version) {
        public ProfileForm {
            fullName = clean(fullName);
            shortName = clean(shortName);
            kpp = identifier(kpp);
            ogrn = identifier(ogrn);
            country = clean(country);
            macroregion = clean(macroregion);
            locality = clean(locality);
            activityType = clean(activityType);
            priceLevel = clean(priceLevel);
            workTerms = clean(workTerms);
        }
    }

    /** Признаки компании: черный список, архив, запрет регистрации проектов. Меняет руководитель. */
    public record FlagsForm(Boolean blacklisted, @Size(max = 600) String blacklistReason, Boolean archived,
                            Boolean projectsForbidden, @Size(max = 600) String projectsForbiddenReason,
                            @PositiveOrZero Long version) {
        public FlagsForm {
            blacklisted = Boolean.TRUE.equals(blacklisted);
            archived = Boolean.TRUE.equals(archived);
            projectsForbidden = Boolean.TRUE.equals(projectsForbidden);
            blacklistReason = clean(blacklistReason);
            projectsForbiddenReason = clean(projectsForbiddenReason);
        }
    }

    public record AssignmentForm(@NotNull @PositiveOrZero Long scopeId, @NotBlank @Size(max = 80) String direction,
                                 @NotNull @Positive Long userId, @PositiveOrZero Long previousUserId) {
        public AssignmentForm {
            direction = clean(direction);
        }
    }

    public record Filter(@Size(max = 200) String q, @Size(max = 100) String category,
                         @Size(max = 100) String region, @Size(max = 100) String industry,
                         @Size(max = 100) String channel, @Positive Long owner,
                         @Pattern(regexp = "|archived|blacklist|holding") String status) {
        public Filter(String q, String category, String region, String industry, String channel, Long owner) {
            this(q, category, region, industry, channel, owner, "");
        }

        public Filter {
            status = clean(status);
            q = clean(q);
            category = clean(category);
            region = clean(region);
            industry = clean(industry);
            channel = clean(channel);
        }

        public int activeCount() {
            return (int) List.of(category, region, industry, channel, status).stream().filter(value -> !value.isEmpty()).count()
                    + (owner == null ? 0 : 1);
        }
    }

    public static String identifier(String value) {
        return clean(value).replaceAll("[\\s\\p{Zs}]+", "").toUpperCase(Locale.ROOT);
    }

    private static String clean(String value) {
        return value == null ? "" : value.strip();
    }
}
