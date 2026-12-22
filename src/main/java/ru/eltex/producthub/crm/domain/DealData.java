package ru.eltex.producthub.crm.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public final class DealData {

    private DealData() {
    }

    public enum State { ACTIVE, PAUSED, CLOSED }

    public enum Outcome { WON, LOST }

    public enum DealType { PROJECT, TENDER, STOCK, SERVICE }

    public enum ManagerCategory { COMMIT, BEST_CASE, PIPELINE }

    public record LineShare(long lineId, String code, String name, java.math.BigDecimal share) {
    }

    public record LineDeal(long dealId, String dealName, String company, String owner, String stage, String state,
                           java.math.BigDecimal share, java.math.BigDecimal amount, String currency,
                           java.math.BigDecimal lineAmount) {
    }

    public record LineTotal(String currency, long dealCount, java.math.BigDecimal amount) {
    }

    public enum PartyKind { PARTNER, SUPPLIER, EXTERNAL }

    public enum EventKind {
        CREATED, UPDATED, OWNER, LOCATION, REGISTRATION, STAGE, PAUSED, RESUMED, CLOSED, TEAM, PARTY, TASK, NEXT, PROPOSAL, CONFIRMED,
        NOTE, CALL, MEETING, PILOT, TENDER, COMMENT, ITEM, MARKETING
    }

    public enum Priority { LOW, NORMAL, HIGH }

    /** Что показывать в ленте сделки. */
    public enum Feed { ALL, COMMENTS, CHANGES }

    public enum RequiredField { DESCRIPTION, SITE, REGISTRATION_REF, PROPOSAL, CONFIRMED_PROPOSAL }

    public enum RuleAssignee { OWNER, AUTHOR }

    public enum Sort { UPDATED, CREATED, AMOUNT }

    public enum Work { ALL, TODAY, OVERDUE, UPCOMING }

    public record Pipeline(long id, String name, boolean published, long draftVersion) {
    }

    public record Stage(long id, String name, String hint, int sortOrder, boolean active, String draftName, String draftHint, int draftOrder,
                        boolean draftActive, Long replacementId, long openDeals) {
    }

    public record Rule(long fromStage, long toStage, String requiredField, boolean needsNext, String taskTitle, int taskDays,
                       RuleAssignee taskAssignee) {
    }

    public record Deal(long id, long pipelineId, long stageId, long companyId, Long siteId, long ownerId, String name,
                       String direction, String description, String productClass, String specificationUrl,
                       String expectedDateSource, String legacyNumber, String legacyStatus, String registrationRef,
                       String registrationStatus, LocalDate registrationUntil, BigDecimal amount, String currency, State state,
                       String outcome, String reason, LocalDate resumeOn, Long nextTaskId, long version,
                       LocalDateTime createdAt, String companyName, String siteName, String ownerName, String stageName,
                       String nextTitle, LocalDate nextDue, String flag, String nextDueMode, DealType dealType,
                       ManagerCategory managerCategory, LocalDate expectedPaymentOn, Long lossReasonId, Long competitorId,
                       String lossReasonName, String competitorName, LocalDateTime updatedAt, Priority priority,
                       Long partnerCompanyId, String partnerCompanyName, Long partnerContactId, String partnerContactName,
                       Long priceTypeId, String priceTypeName) {
        public String number() {
            return "CRM-" + id;
        }
    }

    /** Внешний участник. Если он выбран из карточки компании, известны контакт, его компания и должность. */
    public record Party(long id, String name, PartyKind partyKind, String partyRole, int sortOrder, Long contactId,
                        String contactPosition, Long contactCompanyId, String contactCompany) {
    }

    /** Участник команды Eltex с ролью. Дата назначения пуста у тех, кого добавили до появления ролей. */
    public record Member(long id, String name, Long roleId, String roleName, LocalDateTime assignedAt) {
    }

    /** Строка спецификации. model и skuStatus заполнены, если артикул есть в каталоге. */
    public record Item(long id, long dealId, String article, int quantity, String note, String model, String skuName) {
    }

    /** Сделка на карточке SKU. */
    public record SkuDeal(long dealId, String dealName, String company, String stage, String state, long quantity) {
    }

    public record CommentFile(long id, long commentId, String fileName, String storageKey, long fileSize) {
        public boolean previewable() {
            return ru.eltex.producthub.artifact.storage.FileTypes.isInlineSafe(fileName);
        }
    }

    public record Comment(long id, long eventId, long authorId, String body, LocalDateTime editedAt, boolean deleted,
                          List<CommentFile> files) {
    }

    /** Контакт компании, которого можно выбрать участником сделки. */
    public record ContactOption(long id, long companyId, String company, String name, String position) {
    }

    public record MarketingEvent(long id, String name, LocalDate heldOn, String place, boolean active, long deals, long companies) {
    }

    /** Сколько активных сделок требует внимания: подписи над реестром. */
    public record Counters(long noNext, long resumeDue, long registrationExpired, long high) {
    }

    /** Сопоставление статуса портала со стадией. stageActive = false, если стадию отключили и строку надо поправить. */
    public record PortalStatus(long id, String name, String groupName, long pipelineId, String pipelineName, long stageId,
                               String stageName, boolean stageActive, State state, String outcome) {
    }

    public record UnmappedStatus(String name, long deals) {
    }

    public record SavedView(long id, String name, String query) {
    }

    public record Proposal(long id, String edition, String recipient, LocalDate sentOn, String documentUrl,
                           LocalDate confirmedOn) {
    }

    public record Task(long id, long dealId, String title, String description, long assigneeId, String assigneeName,
                       LocalDate dueOn, LocalDateTime doneAt, String dealName, String status, String dealFlag, String dueMode) {
        public boolean open() {
            return doneAt == null;
        }
    }

    public record Event(long id, EventKind kind, String author, LocalDateTime createdAt, LocalDate eventOn, String details,
                        String oldValue, String newValue) {
    }

    public record Total(long stageId, String currency, long dealCount, BigDecimal amount) {
    }

    public record Column(Stage stage, List<Deal> deals, List<Total> totals, long count) {
    }

    public record SiteOption(long id, long companyId, String name) {
    }

    public record Option(long id, String name) {
    }

    public record Card(Deal deal, List<Stage> stages, List<Member> members, List<Party> parties, List<Proposal> proposals,
                       List<Task> tasks, List<Event> events, List<LineShare> lines) {
        public List<Option> team() {
            return members.stream().map(m -> new Option(m.id(), m.name())).toList();
        }
    }
}
