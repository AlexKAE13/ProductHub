/*
 * Колокольчик уведомлений: открывает и закрывает панель (список приходит через HTMX по клику),
 * закрывает по Esc и клику вне панели, возвращает фокус на кнопку.
 */
(function () {
    'use strict';
    var bell = document.getElementById('notifBell');
    var panel = document.getElementById('notifPanel');
    if (!bell || !panel) { return; }

    function open() {
        panel.hidden = false;
        bell.setAttribute('aria-expanded', 'true');
    }
    function close(focusBell) {
        if (panel.hidden) { return; }
        panel.hidden = true;
        bell.setAttribute('aria-expanded', 'false');
        if (focusBell) { bell.focus(); }
    }

    // HTMX загружает список по тому же клику; повторный клик закрывает панель без запроса
    bell.addEventListener('htmx:confirm', function (e) {
        // Счетчик внутри кнопки тоже шлет запросы: их не трогаем
        if (e.target === bell && !panel.hidden) {
            e.preventDefault();
            close(false);
        }
    });
    bell.addEventListener('click', function () {
        if (panel.hidden && !window.htmx) { window.location.href = '/notifications'; }
    });
    // htmx шлет событие от элемента-инициатора, поэтому слушаем документ и смотрим на цель
    document.body.addEventListener('htmx:afterSwap', function (e) {
        if (!e.detail || e.detail.target !== panel) { return; }
        open();
        var first = panel.querySelector('a, button');
        if (first && document.activeElement === bell) { first.focus(); }
    });
    document.addEventListener('keydown', function (e) {
        if (e.key === 'Escape' && !panel.hidden) { close(true); }
    });
    document.addEventListener('click', function (e) {
        if (!panel.hidden && !panel.contains(e.target) && !bell.contains(e.target)) { close(false); }
    });
    // После "Прочитать все" обновляем счетчик сразу, не дожидаясь опроса
    document.body.addEventListener('htmx:afterSwap', function (e) {
        if (!e.detail || e.detail.target !== panel) { return; }
        var badge = document.getElementById('notifBadge');
        if (badge && window.htmx) { window.htmx.trigger(badge, 'notif-refresh'); }
    });
})();
