/*
 * Письма из карточек CRM: копирование адреса по клику, окно "Новое письмо" и письмо по шаблону в один клик.
 * Письмо открывается в почтовой программе по ссылке mailto. Подписи берутся из #hub-mail в layout.html.
 */
(function () {
    'use strict';
    var labels = document.getElementById('hub-mail');
    if (!labels) { return; }
    // Windows обрезает длинные ссылки (около 2000 знаков), а русская буква в ссылке занимает 6 знаков
    var LINK_LIMIT = /Windows/.test(navigator.userAgent) ? 1900 : 100000;
    var dialog = null;

    function toast(text) { if (window.hubToast) { window.hubToast(text); } }

    // На странице без HTTPS браузер не дает navigator.clipboard, остается копирование через выделение
    function copyBySelection(text) {
        var host = dialog && dialog.open ? dialog : document.body;
        var active = document.activeElement;
        var area = document.createElement('textarea');
        area.value = text;
        area.className = 'mail-clipboard';
        area.setAttribute('aria-hidden', 'true');
        host.appendChild(area);
        area.select();
        var done = false;
        try { done = document.execCommand('copy'); } catch (e) { /* ниже покажем, что не вышло */ }
        area.remove();
        if (active && active.focus) { active.focus(); }
        return done;
    }

    function copy(text) {
        if (navigator.clipboard && window.isSecureContext) {
            return navigator.clipboard.writeText(text).then(function () { return true; }, function () { return copyBySelection(text); });
        }
        return Promise.resolve(copyBySelection(text));
    }

    function copyAndTell(text, message) {
        return copy(text).then(function (done) { toast(done ? message : labels.dataset.lCopyFailed); return done; });
    }

    function openInMail(letter) {
        var address = 'mailto:' + encodeURIComponent(letter.to).replace(/%40/g, '@') + '?subject=' + encodeURIComponent(letter.subject);
        var full = address + '&body=' + encodeURIComponent(letter.body.replace(/\r?\n/g, '\r\n'));
        if (full.length <= LINK_LIMIT) {
            window.location.href = full;
            return Promise.resolve();
        }
        return copyAndTell(letter.body, labels.dataset.lPaste).then(function () { window.location.href = address; });
    }

    function load(path, params, json) {
        var query = new URLSearchParams();
        Object.keys(params).forEach(function (key) { if (params[key]) { query.set(key, params[key]); } });
        return fetch(path + '?' + query, { headers: { 'X-Requested-With': 'XMLHttpRequest' }, credentials: 'same-origin' })
            .then(function (response) {
                if (!response.ok || response.redirected) { throw new Error('mail ' + response.status); }
                return json ? response.json() : response.text();
            });
    }

    function failed() { toast(labels.dataset.lFailed); }

    function openDialog(button) {
        var data = button.dataset;
        load('/mail/compose', { company: data.mailCompany, contact: data.mailContact, deal: data.mailDeal }, false).then(function (html) {
            if (!dialog) {
                dialog = document.createElement('dialog');
                dialog.className = 'scheme-dialog mail-dialog';
                dialog.setAttribute('aria-labelledby', 'mail-dialog-title');
                document.body.appendChild(dialog);
            }
            dialog.innerHTML = html;
            bind(dialog.querySelector('form'));
            dialog.showModal();
            dialog.querySelector('#mail-subject').focus();
        }).catch(failed);
    }

    function bind(form) {
        var subject = form.elements.subject;
        var body = form.elements.body;
        var filled = subject.value + '\n' + body.value;
        var turn = 0;

        function letter() {
            return { to: form.elements.contact.selectedOptions[0].dataset.email, subject: subject.value.trim(), body: body.value };
        }
        function refresh(event) {
            // Правки человека не затираем: при смене получателя или сделки текст меняется, только если его не трогали
            if (event.target !== form.elements.template && subject.value + '\n' + body.value !== filled) { return; }
            var current = ++turn;
            load('/mail/text', { company: form.dataset.company, contact: form.elements.contact.value,
                deal: form.elements.deal && form.elements.deal.value, template: form.elements.template.value }, true).then(function (text) {
                if (current !== turn) { return; }
                subject.value = text.subject;
                body.value = text.body;
                filled = subject.value + '\n' + body.value;
            }).catch(failed);
        }
        form.addEventListener('change', function (event) {
            if (event.target.tagName === 'SELECT') { refresh(event); }
        });
        form.addEventListener('submit', function (event) {
            if (!event.submitter || event.submitter.value !== 'cancel') { event.preventDefault(); }
        });
        form.querySelector('[data-mail-copy-text]').addEventListener('click', function () { copyAndTell(body.value, labels.dataset.lTextCopied); });
        form.querySelector('[data-mail-open]').addEventListener('click', function () {
            openInMail(letter()).then(function () { dialog.close(); });
        });
    }

    document.addEventListener('click', function (event) {
        var button = event.target.closest('[data-copy-email], .mail-write, [data-mail-quick], [data-mail-mark]');
        if (!button) { return; }
        if (button.dataset.copyEmail) {
            event.preventDefault();
            copyAndTell(button.dataset.copyEmail, labels.dataset.lCopied);
        } else if (button.dataset.mailQuick) {
            var box = button.closest('.mail-quick');
            load('/mail/text', { company: box.dataset.mailCompany, deal: box.dataset.mailDeal,
                contact: box.querySelector('[data-mail-recipient]').value, template: button.dataset.mailQuick }, true)
                .then(openInMail).catch(failed);
        } else if (button.dataset.mailMark) {
            var form = button.closest('form');
            var field = form.dataset.lastField === 'subject' ? form.elements.subject : form.elements.body;
            field.setRangeText(button.dataset.mailMark, field.selectionStart, field.selectionEnd, 'end');
            field.focus();
        } else {
            openDialog(button);
        }
    });
    document.addEventListener('focusin', function (event) {
        if (event.target.form && event.target.closest('.mail-templates') && /^(subject|body)$/.test(event.target.name)) {
            event.target.form.dataset.lastField = event.target.name;
        }
    });
})();
