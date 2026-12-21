/*
 * Состояния загрузки списков и виджетов (U-06): "загрузка", "ошибка" и порядок ответов.
 *
 * - Пока пользователь печатает в поиске и ответ еще не пришел, прежний результат помечается как устаревший
 *   ("Загрузка..."), чтобы старое "Ничего не найдено" не выглядело ответом на новый запрос.
 * - В область результатов попадает только ответ на последний запрос: ответ на более ранний, пришедший позже,
 *   отбрасывается (гонка запросов поиска).
 * - Если запрос не удался, вместо вечной загрузки показывается ошибка с кнопкой "Повторить".
 *
 * Области помечаются атрибутом data-load-state. Подписи берутся из атрибутов тега script (components/empty-state :: script).
 */
(function () {
    var script = document.currentScript;
    var text = {
        loading: (script && script.dataset.loading) || 'Загрузка...',
        error: (script && script.dataset.error) || 'Не удалось загрузить данные.',
        retry: (script && script.dataset.retry) || 'Повторить'
    };
    var latest = new WeakMap();

    /** Область, которую обновит запрос этого элемента: его hx-target или он сам. */
    function targetOf(el) {
        var owner = el.closest('[hx-target]');
        if (!owner) { return null; }
        var sel = owner.getAttribute('hx-target');
        var t = sel === 'this' ? owner : document.querySelector(sel);
        return t && t.hasAttribute('data-load-state') ? t : null;
    }

    function markBusy(t) {
        if (!t || t.getAttribute('aria-busy') === 'true') { return; }
        t.setAttribute('aria-busy', 'true');
        t.classList.add('is-stale');
        if (t.getAttribute('data-load-state') !== 'quiet' && !t.querySelector(':scope > .es-loading')) {
            var p = document.createElement('p');
            p.className = 'es-loading muted small';
            p.setAttribute('role', 'status');
            p.textContent = text.loading;
            t.insertBefore(p, t.firstChild);
        }
    }

    function clearBusy(t) {
        if (!t) { return; }
        t.removeAttribute('aria-busy');
        t.classList.remove('is-stale');
        var p = t.querySelector(':scope > .es-loading');
        if (p) { p.remove(); }
    }

    // Ввод в поиске: результат устарел сразу, а не после паузы перед запросом
    document.addEventListener('input', function (e) {
        if (e.target && e.target.matches && e.target.matches('input[type="search"]')) {
            markBusy(targetOf(e.target));
        }
    });

    document.addEventListener('htmx:beforeRequest', function (e) {
        var t = e.detail.target;
        if (!t || !t.hasAttribute || !t.hasAttribute('data-load-state')) { return; }
        latest.set(t, e.detail.xhr);
        markBusy(t);
    });

    // Ответ на устаревший запрос не показываем: в области остается место для последнего
    document.addEventListener('htmx:beforeSwap', function (e) {
        var t = e.detail.target;
        if (t && latest.has(t) && latest.get(t) !== e.detail.xhr) {
            e.detail.shouldSwap = false;
        }
    });

    document.addEventListener('htmx:afterRequest', function (e) {
        var t = e.detail.target;
        if (t && latest.get(t) === e.detail.xhr && e.detail.successful) {
            clearBusy(t);
        }
    });

    function showError(e) {
        var t = e.detail.target;
        if (!t || !t.hasAttribute || !t.hasAttribute('data-load-state')) { return; }
        if (latest.has(t) && latest.get(t) !== e.detail.xhr) { return; }
        clearBusy(t);
        var cfg = e.detail.requestConfig || {};
        var path = (e.detail.pathInfo && e.detail.pathInfo.finalRequestPath) || cfg.path;
        var swapOwner = e.detail.elt && e.detail.elt.closest ? e.detail.elt.closest('[hx-swap]') : null;
        var swap = swapOwner ? swapOwner.getAttribute('hx-swap') : 'innerHTML';
        var box = document.createElement('div');
        box.className = 'empty-state es-error';
        box.setAttribute('data-empty', 'error');
        box.setAttribute('role', 'alert');
        var p = document.createElement('p');
        p.className = 'es-reason';
        p.textContent = text.error;
        box.appendChild(p);
        if (path && window.htmx) {
            var b = document.createElement('button');
            b.type = 'button';
            b.className = 'btn';
            b.textContent = text.retry;
            b.addEventListener('click', function () {
                window.htmx.ajax('GET', path, {target: t, swap: swap});
            });
            box.appendChild(b);
        }
        t.replaceChildren(box);
    }
    document.addEventListener('htmx:responseError', showError);
    document.addEventListener('htmx:sendError', showError);
})();
