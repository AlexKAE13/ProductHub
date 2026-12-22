/*
 * Тосты об успешных действиях. Один контейнер #hub-toasts в layout.html (role=status, aria-live=polite):
 * экранный диктор зачитывает текст, ошибки форм остаются на своих местах и сюда не попадают.
 * Источники: data-initial (флеш-атрибут toast после переадресации), заголовок HX-Trigger {"hub-toast":{"text":...}}
 * и вызов window.hubToast('Текст') из других скриптов. Можно добавить действие: hubToast('Текст', 'Вернуть', функция).
 */
(function () {
    'use strict';
    var SHOW_MS = 4000;
    var box = document.getElementById('hub-toasts');
    if (!box) { return; }

    function show(text, label, run) {
        if (!text) { return; }
        var toast = document.createElement('div');
        toast.className = 'hub-toast';
        var msg = document.createElement('span');
        msg.className = 'hub-toast-text';
        msg.textContent = text;
        var close = document.createElement('button');
        close.type = 'button';
        close.className = 'hub-toast-close';
        close.setAttribute('aria-label', box.dataset.lClose || 'Закрыть');
        close.textContent = '×';
        toast.appendChild(msg);
        if (label && run) {
            var action = document.createElement('button');
            action.type = 'button';
            action.className = 'hub-toast-action';
            action.textContent = label;
            action.addEventListener('click', function () { remove(); run(); });
            toast.appendChild(action);
        }
        toast.appendChild(close);
        box.appendChild(toast);

        var timer = null;
        function remove() {
            if (timer) { clearTimeout(timer); }
            toast.classList.add('is-leaving');
            setTimeout(function () { toast.remove(); }, 200);
        }
        function arm() { timer = setTimeout(remove, SHOW_MS); }
        function pause() { if (timer) { clearTimeout(timer); timer = null; } }
        close.addEventListener('click', remove);
        toast.addEventListener('mouseenter', pause);
        toast.addEventListener('mouseleave', arm);
        toast.addEventListener('focusin', pause);
        toast.addEventListener('focusout', arm);
        // Не больше трех одновременно: старые уходят первыми
        while (box.children.length > 3) { box.firstElementChild.remove(); }
        arm();
    }

    window.hubToast = show;
    document.body.addEventListener('hub-toast', function (e) {
        show(e.detail && (e.detail.text || e.detail.value));
    });
    if (box.dataset.initial) {
        // Небольшая пауза, чтобы диктор успел прочитать заголовок страницы
        setTimeout(function () { show(box.dataset.initial); }, 150);
    }
})();
