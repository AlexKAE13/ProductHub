// Выбор периода на "Плане продаж": листание года без перезагрузки, закрытие по Escape и клику мимо.
document.addEventListener('DOMContentLoaded', function () {
    var pick = document.querySelector('.crm-period-pick');
    if (!pick) { return; }
    var pop = pick.querySelector('.crm-period-pop');
    var label = pop.querySelector('[data-year-label]');
    var selected = Number(pop.dataset.year);
    var year = selected;

    function show(value) {
        year = Math.min(2100, Math.max(2000, value));
        label.textContent = year;
        pop.querySelectorAll('.crm-period-grid a').forEach(function (link) {
            var url = new URL(link.href);
            url.searchParams.set('year', year);
            link.href = url.pathname + url.search;
            link.classList.toggle('other-year', year !== selected);
        });
    }

    pop.addEventListener('click', function (event) {
        var step = event.target.closest('[data-year-step]');
        if (step) { show(year + Number(step.dataset.yearStep)); }
    });
    pick.addEventListener('toggle', function () { if (!pick.open) { show(selected); } });
    document.addEventListener('click', function (event) { if (!pick.contains(event.target)) { pick.open = false; } });
    pick.addEventListener('keydown', function (event) {
        if (event.key === 'Escape' && pick.open) {
            pick.open = false;
            pick.querySelector('summary').focus();
        }
    });
});
