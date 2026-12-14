// Дашборд: режим настройки. Перетаскивание (SortableJS), размер S/M/L, скрыть и добавить виджет.
// Каждое изменение сразу сохраняется на сервере, поэтому раскладка одинакова на любом компьютере.
(function () {
    var board = document.getElementById('dash-board');
    if (!board) {
        return;
    }
    var editBtn = document.getElementById('dash-edit');
    var editbar = document.getElementById('dash-editbar');
    var catalog = document.getElementById('dash-catalog');
    var nothing = document.getElementById('dash-nothing');
    var catalogEmpty = document.getElementById('dash-catalog-empty');
    var sortable = null;

    function csrf() {
        var token = document.querySelector('meta[name="_csrf"]');
        var header = document.querySelector('meta[name="_csrf_header"]');
        var h = {'Content-Type': 'application/x-www-form-urlencoded;charset=UTF-8'};
        if (token && header && token.content) {
            h[header.content] = token.content;
        }
        return h;
    }

    function layout() {
        return Array.prototype.map.call(board.querySelectorAll(':scope > .dash-w'), function (w) {
            return w.dataset.id + ':' + w.dataset.size;
        }).join(',');
    }

    function save() {
        nothing.hidden = board.querySelector(':scope > .dash-w') !== null;
        fetch(board.dataset.save, {method: 'POST', headers: csrf(), credentials: 'same-origin',
            body: 'widgets=' + encodeURIComponent(layout())}).then(function (r) {
            if (!r.ok && window.hubToast) {
                window.hubToast(board.dataset.error || 'Не удалось сохранить');
            }
        });
    }

    function setEditing(on) {
        board.classList.toggle('editing', on);
        editbar.hidden = !on;
        editBtn.setAttribute('aria-pressed', on ? 'true' : 'false');
        if (!on) {
            catalog.hidden = true;
        }
        if (on && !sortable && window.Sortable) {
            sortable = Sortable.create(board, {
                handle: '.dash-handle', draggable: '.dash-w', animation: 150, ghostClass: 'dash-ghost',
                onEnd: save
            });
        }
        if (sortable) {
            sortable.option('disabled', !on);
        }
    }

    function catalogItem(id) {
        return catalog.querySelector('li[data-id="' + id + '"]');
    }

    function refreshCatalog() {
        var any = false;
        catalog.querySelectorAll('.dash-catalog-group').forEach(function (g) {
            var visible = g.querySelectorAll('li:not([hidden])').length > 0;
            g.hidden = !visible;
            any = any || visible;
        });
        catalogEmpty.hidden = any;
    }

    editBtn.addEventListener('click', function () {
        setEditing(!board.classList.contains('editing'));
    });
    document.getElementById('dash-done').addEventListener('click', function () {
        setEditing(false);
    });
    document.getElementById('dash-add-open').addEventListener('click', function () {
        catalog.hidden = false;
        refreshCatalog();
        catalog.scrollIntoView({behavior: 'smooth', block: 'nearest'});
    });
    document.getElementById('dash-add-close').addEventListener('click', function () {
        catalog.hidden = true;
    });

    // размер
    board.addEventListener('change', function (e) {
        var input = e.target;
        var w = input.closest('.dash-w');
        if (!w || input.type !== 'radio') {
            return;
        }
        w.classList.remove('size-' + w.dataset.size);
        w.dataset.size = input.value;
        w.classList.add('size-' + input.value);
        save();
    });

    // скрыть: виджет возвращается в каталог
    board.addEventListener('click', function (e) {
        var btn = e.target.closest('.dash-hide');
        if (!btn) {
            return;
        }
        var w = btn.closest('.dash-w');
        var item = catalogItem(w.dataset.id);
        if (item) {
            item.hidden = false;
        } else {
            // виджета не было в каталоге при открытии страницы: запоминаем рамку, чтобы его можно было вернуть
            var template = document.createElement('template');
            var shell = w.cloneNode(true);
            shell.querySelector('.dash-w-body').innerHTML = '';
            template.content.appendChild(shell);
            item = document.createElement('li');
            item.dataset.id = w.dataset.id;
            var add = document.createElement('button');
            add.type = 'button';
            add.className = 'link-btn dash-add';
            add.dataset.id = w.dataset.id;
            add.innerHTML = '<span aria-hidden="true">+</span> ';
            add.appendChild(document.createTextNode(w.querySelector('h2').textContent));
            item.appendChild(add);
            item.appendChild(template);
            var group = catalog.querySelector('.dash-catalog-group ul') || catalog;
            group.appendChild(item);
        }
        w.remove();
        refreshCatalog();
        save();
    });

    // добавить из каталога: рамка ставится в конец сетки, содержимое догружается
    catalog.addEventListener('click', function (e) {
        var btn = e.target.closest('.dash-add');
        if (!btn) {
            return;
        }
        var item = btn.closest('li');
        var template = item.querySelector('template');
        var shell = template.content.firstElementChild.cloneNode(true);
        board.appendChild(shell);
        item.hidden = true;
        var body = shell.querySelector('.dash-w-body');
        if (window.htmx) {
            body.setAttribute('hx-trigger', 'load');
            htmx.process(shell);
        }
        refreshCatalog();
        save();
        shell.scrollIntoView({behavior: 'smooth', block: 'nearest'});
    });
})();
