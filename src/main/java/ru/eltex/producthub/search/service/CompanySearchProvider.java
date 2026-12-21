package ru.eltex.producthub.search.service;

import ru.eltex.producthub.security.HubUserDetails;

/**
 * Поставщик компаний CRM для общего поиска. Реализует модуль CRM: он сам решает, что пользователю видно
 * (членство в CRM, свои компании у менеджера, все у руководителя). Внешний контур и пользователи без CRM ничего не получают.
 */
public interface CompanySearchProvider {

    SearchService.Group search(HubUserDetails user, String q, int offset, int limit);
}
