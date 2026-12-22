package ru.eltex.producthub.mail.service;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import ru.eltex.producthub.crm.domain.CrmData.Scope;
import ru.eltex.producthub.crm.service.CrmAccess;
import ru.eltex.producthub.mail.domain.MailTemplate;
import ru.eltex.producthub.mail.domain.MailTemplateForm;
import ru.eltex.producthub.mail.repo.MailTemplateRepository;
import ru.eltex.producthub.security.HubUserDetails;

/** Шаблоны писем: общие правит руководитель команды, личные - их владелец. */
@Service
public class MailTemplateService {

    private static final List<MailTemplateForm> DEFAULTS = List.of(
            new MailTemplateForm("Запрос статуса", "{Сделка}: есть ли новости?", """
                    {Имя}, добрый день!

                    Подскажите, пожалуйста, как продвигается рассмотрение предложения по проекту "{Сделка}". Если нужны уточнения по составу или срокам, подготовлю.

                    {Подпись}""", true),
            new MailTemplateForm("Отправка КП", "Коммерческое предложение: {Сделка}", """
                    {Имя}, добрый день!

                    Направляю коммерческое предложение по проекту "{Сделка}" для {Компания}.

                    Если появятся вопросы, пишите.

                    {Подпись}""", true),
            new MailTemplateForm("Напоминание после тишины", "Возвращаюсь к вопросу: {Сделка}", """
                    {Имя}, добрый день!

                    Давно не были на связи по проекту "{Сделка}". Он остается актуальным для {Компания}? Если сроки сдвинулись, подскажите, когда лучше вернуться к разговору.

                    {Подпись}""", true),
            new MailTemplateForm("Итоги встречи", "Итоги встречи: {Сделка}", """
                    {Имя}, спасибо за встречу!

                    Фиксирую договоренности:
                    1.
                    2.

                    {Подпись}""", true));

    private final MailTemplateRepository repo;
    private final CrmAccess access;

    public MailTemplateService(MailTemplateRepository repo, CrmAccess access) {
        this.repo = repo;
        this.access = access;
    }

    /** Шаблоны, доступные пользователю. Новой команде при первом обращении добавляется стартовый набор. */
    @Transactional
    public List<MailTemplate> list(HubUserDetails user) {
        Scope scope = access.require(user);
        if (!repo.hadShared(scope.team())) {
            repo.lockTeam(scope.team());
            if (!repo.hadShared(scope.team())) {
                DEFAULTS.forEach(form -> repo.add(scope.team(), null, form));
            }
        }
        return repo.visible(scope.team(), scope.userId());
    }

    public MailTemplate get(HubUserDetails user, long id) {
        Scope scope = access.require(user);
        return repo.visible(scope.team(), scope.userId(), id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    public boolean canEditShared(HubUserDetails user) {
        return access.require(user).leading();
    }

    @Transactional
    public void add(HubUserDetails user, MailTemplateForm form) {
        Scope scope = access.require(user);
        checkShared(scope, form.shared());
        repo.add(scope.team(), form.shared() ? null : scope.userId(), form);
    }

    @Transactional
    public void edit(HubUserDetails user, long id, MailTemplateForm form) {
        checkShared(access.require(user), get(user, id).shared());
        repo.update(id, form);
    }

    @Transactional
    public void delete(HubUserDetails user, long id) {
        checkShared(access.require(user), get(user, id).shared());
        repo.delete(id);
    }

    private static void checkShared(Scope scope, boolean shared) {
        if (shared && !scope.leading()) {
            throw new AccessDeniedException("CRM team lead required");
        }
    }
}
