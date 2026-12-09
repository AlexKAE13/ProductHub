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
            @Size(max = 300) String address) {
        public LegalForm {
            name = clean(name);
            country = clean(country).toUpperCase(Locale.ROOT);
            identifierType = clean(identifierType).toUpperCase(Locale.ROOT);
            if ("INN".equals(identifierType)) {
                identifierType = "ИНН";
            }
            identifierNumber = identifier(identifierNumber);
            address = clean(address);
        }
    }

    public record SiteForm(@NotNull SiteKind kind, @NotBlank @Size(max = 200) String name,
                           @Size(max = 120) String city, @Size(max = 300) String address) {
        public SiteForm {
            name = clean(name);
            city = clean(city);
            address = clean(address);
        }
    }

    public record ContactForm(
            @NotBlank @Size(max = 200) String name, @Size(max = 200) String position,
            @Email @Size(max = 200) String email, @Size(max = 80) String phone,
            @Size(max = 100) List<@Positive Long> siteIds, @PositiveOrZero Long version) {
        public ContactForm {
            name = clean(name);
            position = clean(position);
            email = clean(email);
            phone = clean(phone);
            siteIds = siteIds == null ? List.of() : siteIds;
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
                         @Size(max = 100) String channel, @Positive Long owner) {
        public Filter {
            q = clean(q);
            category = clean(category);
            region = clean(region);
            industry = clean(industry);
            channel = clean(channel);
        }

        public int activeCount() {
            return (int) List.of(category, region, industry, channel).stream().filter(value -> !value.isEmpty()).count()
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
