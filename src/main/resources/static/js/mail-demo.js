/* Примеры писем для вкладки "Почта" в тестовом режиме. Люди, компания и адреса вымышлены. */
window.hubMailDemo = {
    deal: { company: 'ООО "Вектор"', name: 'Модернизация сети филиалов' },
    people: [
        { name: 'Игорь Савельев', email: 'saveliev@vector.example' },
        { name: 'Ольга Миронова', email: 'mironova@vector.example' },
        { name: 'Павел Климов', email: 'klimov@vector.example' }
    ],
    letters: [
        { account: 0, folder: 'inbox', name: 'Игорь Савельев', email: 'saveliev@vector.example', subject: 'Re: Коммерческое предложение', time: '10:42', unread: true, client: true, files: ['Замечания.docx'],
            body: 'Анна, добрый день!\n\nПосмотрели предложение, в целом подходит. Есть два вопроса:\n1. Можно ли заменить часть коммутаторов на модели с PoE?\n2. Какой срок поставки, если разместим заказ в январе?\n\nЗамечания во вложении.\n\nИгорь Савельев' },
        { account: 0, folder: 'inbox', name: 'Ольга Миронова', email: 'mironova@vector.example', subject: 'Реквизиты для договора', time: '09:15', unread: true, client: true, files: [],
            body: 'Анна, здравствуйте!\n\nПришлите, пожалуйста, ваши реквизиты и проект договора. Хотим успеть согласовать до конца недели.\n\nС уважением,\nОльга Миронова' },
        { account: 0, folder: 'inbox', name: 'Мария Егорова', email: 'egorova@sever.example', subject: 'Тестовый образец точки доступа', time: 'Пн 17:20', unread: true, files: [],
            body: 'Добрый день!\n\nМожно ли получить образец точки доступа на тестирование на две недели? Планируем пилот в одном из офисов.\n\nМария Егорова' },
        { account: 0, folder: 'inbox', name: 'Павел Климов', email: 'klimov@vector.example', subject: 'Вопрос по настройке VLAN', time: 'Пн 11:05', flag: true, client: true, files: [],
            body: 'Анна, подскажите, есть ли пример настройки VLAN для схемы из предложения?\n\nПавел' },
        { account: 0, folder: 'sent', name: 'Игорь Савельев', email: 'saveliev@vector.example', subject: 'Коммерческое предложение', time: 'Пт 16:30', client: true, files: ['КП.pdf'],
            body: 'Игорь, добрый день!\n\nНаправляю коммерческое предложение.\n\nАнна Петрова' },
        { account: 1, folder: 'inbox', name: 'Сергей Лапин', email: 'lapin@local.test', subject: 'Планерка перенесена на 15:00', time: '08:50', files: [],
            body: 'Коллеги, планерку сегодня переносим на 15:00. Повестка прежняя.' },
        { account: 1, folder: 'inbox', name: 'Трекер задач', email: 'tracker@local.test', subject: 'Задача обновлена: проверка требований', time: 'Пн 14:10', unread: true, files: [],
            body: 'Статус изменился: в работе.\nСрок: 15 января.' }
    ]
};
