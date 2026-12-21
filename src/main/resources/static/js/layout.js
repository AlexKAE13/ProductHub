// Кнопка "свернуть сайдбар": состояние запоминается в личных настройках.
(function () {
    var button = document.getElementById('sidebarToggle');
    if (!button) {
        return;
    }
    button.addEventListener('click', function () {
        var collapsed = document.body.classList.toggle('sidebar-collapsed');
        var token = document.querySelector('meta[name="_csrf"]');
        var header = document.querySelector('meta[name="_csrf_header"]');
        var headers = {'Content-Type': 'application/x-www-form-urlencoded'};
        if (token && header && token.content && header.content) {
            headers[header.content] = token.content;
        }
        fetch('/settings/sidebar', {method: 'POST', headers: headers, body: 'collapsed=' + collapsed, keepalive: true}); // keepalive: запрос доходит, даже если пользователь сразу перешел на другую страницу
    });
})();


// Активный сайдбар: свернут в иконки, раскрывается при наведении курсора (или фокусе с клавиатуры) и прячется обратно.
(function () {
    var body = document.body;
    var sidebar = document.querySelector('.sidebar');
    if (!sidebar || !body.classList.contains('sidebar-active')) {
        return;
    }
    function open() { clearTimeout(timer); body.classList.remove('sidebar-collapsed'); body.classList.add('sidebar-peek'); }
    function close() { clearTimeout(timer); body.classList.add('sidebar-collapsed'); body.classList.remove('sidebar-peek'); }
    // подписи проявляются по очереди: номер строки задает задержку в CSS
    sidebar.querySelectorAll('.brand-text, .menu .label').forEach(function (el, i) { el.style.setProperty('--i', i); });
    // небольшие задержки, чтобы меню не раскрывалось, когда курсор просто проходит мимо
    var timer = 0;
    var OPEN_DELAY = 80, CLOSE_DELAY = 200;
    sidebar.addEventListener('mouseenter', function () { clearTimeout(timer); timer = setTimeout(open, OPEN_DELAY); });
    sidebar.addEventListener('mouseleave', function () {
        if (sidebar.contains(document.activeElement) && document.activeElement.matches(':focus-visible')) { clearTimeout(timer); return; }
        clearTimeout(timer); timer = setTimeout(close, CLOSE_DELAY);
    });
    sidebar.addEventListener('focusin', function (e) { if (e.target.matches(':focus-visible')) { open(); } });
    sidebar.addEventListener('focusout', function (e) { if (!sidebar.contains(e.relatedTarget) && !sidebar.matches(':hover')) { close(); } });
    // Переход по ссылке или форме из раскрытого меню: следующая страница откроется с раскрытым меню (курсор остался на месте).
    window.addEventListener('pagehide', function () {
        if (body.classList.contains('sidebar-peek') && sidebar.matches(':hover')) {
            try { sessionStorage.setItem('hub.sidebarPeek', String(Date.now())); } catch (e) { }
        }
    });
    if (body.dataset.peekRestored === '1') {
        delete body.dataset.peekRestored;
        // анимацию включаем обратно после первой отрисовки
        requestAnimationFrame(function () { requestAnimationFrame(function () { body.classList.remove('sidebar-instant'); }); });
        // меню раскрыто заранее; первое движение мыши показывает, где курсор на самом деле
        var check = function (e) {
            document.removeEventListener('mousemove', check, true);
            if (!sidebar.contains(e.target)) { close(); }
        };
        document.addEventListener('mousemove', check, true);
    }
})();

// Узкое окно (например, половина экрана ноутбука): боковое меню само сворачивается в иконки.
// Это временное состояние, оно не записывается в настройки; на широком окне меню возвращается как было.
(function () {
    var LIMIT = 1100;
    function apply() {
        var body = document.body;
        if (!body.classList.contains('layout-side') || body.classList.contains('sidebar-active')) {
            return;
        }
        var narrow = window.innerWidth < LIMIT;
        if (narrow && !body.classList.contains('sidebar-collapsed')) {
            body.classList.add('sidebar-collapsed');
            body.dataset.autoCollapsed = '1';
        } else if (!narrow && body.dataset.autoCollapsed === '1') {
            body.classList.remove('sidebar-collapsed');
            delete body.dataset.autoCollapsed;
        }
    }
    // ручное нажатие "свернуть" отменяет автоматику: выбор пользователя важнее
    var toggle = document.getElementById('sidebarToggle');
    if (toggle) {
        toggle.addEventListener('click', function () { delete document.body.dataset.autoCollapsed; }, true);
    }
    window.addEventListener('resize', apply);
    apply();
})();
