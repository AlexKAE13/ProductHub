package ru.eltex.producthub.search.service;

import ru.eltex.producthub.security.HubUserDetails;

/**
 * Поставщик сделок CRM для общего поиска. Тексты сделок и комментариев лежат в индексе Lucene, а кому что видно,
 * решает модуль CRM: без доступа к CRM ответ пустой.
 */
public interface DealSearchProvider {

    SearchService.Group search(HubUserDetails user, String q, int offset, int limit);
}
