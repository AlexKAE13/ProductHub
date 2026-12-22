// Вкладки не вошли в одну строку: помечаем строку классом wrapped, чтобы активная вкладка не выглядела оторванной от панели.
document.addEventListener('DOMContentLoaded', function () {
    document.querySelectorAll('.crm-section-nav, .tabs, .scheme-tabs').forEach(function (row) {
        function check() {
            var tabs = row.querySelectorAll(':scope > a, :scope > button');
            var wrapped = tabs.length > 1 && tabs[tabs.length - 1].offsetTop - tabs[0].offsetTop > 8;
            row.classList.toggle('wrapped', wrapped);
        }
        check();
        if (window.ResizeObserver) { new ResizeObserver(check).observe(row); }
    });
});
