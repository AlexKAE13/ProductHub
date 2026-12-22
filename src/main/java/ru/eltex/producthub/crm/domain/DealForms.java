package ru.eltex.producthub.crm.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import ru.eltex.producthub.crm.domain.DealData.DealType;
import ru.eltex.producthub.crm.domain.DealData.EventKind;
import ru.eltex.producthub.crm.domain.DealData.ManagerCategory;
import ru.eltex.producthub.crm.domain.DealData.Outcome;
import ru.eltex.producthub.crm.domain.DealData.PartyKind;
import ru.eltex.producthub.crm.domain.DealData.Priority;
import ru.eltex.producthub.crm.domain.DealData.RequiredField;
import ru.eltex.producthub.crm.domain.DealData.RuleAssignee;
import ru.eltex.producthub.crm.domain.DealData.Sort;
import ru.eltex.producthub.crm.domain.DealData.State;

public final class DealForms {

    private DealForms() {
    }

    public record DealForm(
            @NotBlank @Size(max = 200) String name, @Positive @NotNull Long companyId, @Positive Long siteId,
            @Positive @NotNull Long pipelineId, @Positive @NotNull Long ownerId, @NotBlank @Size(max = 80) String direction,
            @Size(max = 3000) String description, @Size(max = 120) String productClass,
            @Size(max = 500) @Pattern(regexp = "(?i)(https?://\\S+)?") String specificationUrl,
            @Size(max = 200) String expectedDateSource, @Size(max = 200) String registrationRef,
            @Size(max = 120) String registrationStatus, LocalDate registrationUntil,
            @DecimalMin("0") @Digits(integer = 15, fraction = 2) BigDecimal amount,
            @Pattern(regexp = "[A-Za-z]{3}|") String currency, @PositiveOrZero Long version,
            DealType dealType, ManagerCategory managerCategory, LocalDate expectedPaymentOn,
            List<Long> lineIds, Map<Long, BigDecimal> lineShares) {
        public DealType type() {
            return dealType == null ? DealType.PROJECT : dealType;
        }

        public ManagerCategory category() {
            return managerCategory == null ? ManagerCategory.PIPELINE : managerCategory;
        }

        public List<Long> chosenLines() {
            return lineIds == null ? List.of() : lineIds.stream().filter(java.util.Objects::nonNull).distinct().toList();
        }

        public BigDecimal shareOf(long line) {
            BigDecimal share = lineShares == null ? null : lineShares.get(line);
            return share == null ? BigDecimal.ZERO : share;
        }

    }

    public record Filter(@Size(max = 200) String q, @Positive Long pipeline, @Positive Long stage,
                         State state, @Positive Long company, @Positive Long site, @Positive Long owner,
                         @Size(max = 80) String direction, @Size(max = 200) String partner,
                         LocalDate from, LocalDate through, LocalDate registrationThrough, Boolean registrationExpired,
                         Boolean noNext, Boolean resumeDue, Sort sort, Boolean mine,
                         @Size(max = 120) String article, Priority priority, @Positive Long priceType,
                         @Positive Long marketing, Boolean deep) {
        public Filter withMine(boolean value) {
            return new Filter(q, pipeline, stage, state, company, site, owner, direction, partner, from, through,
                    registrationThrough, registrationExpired, noNext, resumeDue, sort, value, article, priority, priceType,
                    marketing, deep);
        }
    }

    public record TermsForm(Priority priority, @Positive Long partnerCompanyId, @Positive Long partnerContactId,
                            @Positive Long priceTypeId, @NotNull @PositiveOrZero Long version) {
    }

    public record ItemForm(@NotBlank @Size(max = 120) String article, @NotNull @Positive @Max(1000000) Integer quantity,
                           @Size(max = 500) String note) {
    }

    public record PortalStatusForm(@NotBlank @Size(max = 120) String name, @Size(max = 120) String groupName,
                                   @NotNull @Positive Long stageId, @NotNull State state, Outcome outcome) {
    }

    public record MarketingForm(@NotBlank @Size(max = 200) String name, LocalDate heldOn, @Size(max = 200) String place) {
    }

    public record TaskForm(@NotBlank @Size(max = 180) String title, @Size(max = 1200) String description,
                           @Positive @NotNull Long assignee, @NotNull LocalDate dueOn, Boolean next, @Pattern(regexp = "BEFORE|ON_DAY") String dueMode) {
    }

    /** Участник указан либо именем, либо контактом из карточки компании. */
    public record PartyForm(@Size(max = 200) String name, @NotNull PartyKind kind, @Size(max = 120) String role,
                            @NotNull @PositiveOrZero @Max(10000) Integer position, @Positive Long contactId) {
    }

    public record ProposalForm(@NotBlank @Size(max = 80) String edition, @NotBlank @Size(max = 200) String recipient,
                               @NotNull LocalDate sentOn, @NotBlank @Size(max = 500)
                               @Pattern(regexp = "(?i)https?://\\S+") String url) {
    }

    public record EventForm(@NotNull EventKind kind, @NotNull LocalDate eventOn, @NotBlank @Size(max = 2400) String text) {
    }

    public record StageForm(@NotBlank @Size(max = 120) String name, @Size(max = 300) String hint,
                            @NotNull @PositiveOrZero @Max(10000) Integer order,
                            Boolean active, @Positive Long replacement, @NotNull @PositiveOrZero Long revision) {
    }

    public record RuleForm(@Positive @NotNull Long from, @Positive @NotNull Long to, RequiredField requiredField,
                           Boolean needsNext, @Size(max = 180) String taskTitle,
                           @NotNull @PositiveOrZero @Max(365) Integer taskDays, @NotNull RuleAssignee taskAssignee,
                           @NotNull @PositiveOrZero Long revision) {
    }

    public static String clean(String value) {
        return value == null ? "" : value.strip();
    }
}
