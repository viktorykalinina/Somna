export const copy = {
  ru: {
    invite: 'Вас пригласили в Somna', open: 'Открыть Somna',
    inviteText: 'Вы сможете сравнивать длительность сна по дням. Войдите в тот аккаунт Google, на который пришло приглашение, и подтвердите доступ в приложении. Ваши итоги останутся личными.',
    inviteHelp: 'Если приложение не открылось, скопируйте ссылку из письма. В Somna зайдите в «Настройки», откройте «Приглашения и доступ» и нажмите «Вставить приглашение из письма».',
    menu: 'Навигация', skip: 'К содержанию', how: 'Как работает', data: 'Данные', home: 'Главная',
    title: 'Дневник сна', sub: 'для Android',
    intro: 'Отмечайте сон и пробуждения, следите за режимом и записывайте утреннее самочувствие.',
    alt: 'Экран истории сна в Somna. За день отмечено 9 часов 16 минут сна.',
    description: 'Дневник сна для Android. Отмечайте ночной сон и короткие перерывы на сон, учитывайте пробуждения и сравнивайте результат с личной нормой.',
    guide: 'Как работает Somna', privacy: 'Политика конфиденциальности', terms: 'Условия использования',
    topics: 'Возможности Somna', contents: 'Содержание', updated: '29 декабря 2026 г.', privacyUpdated: '29 декабря 2026 г.', source: 'Исходный код', download: 'Скачать APK',
    cards: [
      ['Дневник', 'Отметьте сон и привычки. По желанию запишите звуки сна на телефоне.'],
      ['Статистика', 'Сравните сон с личной нормой и проверьте регулярность режима за неделю.'],
      ['Данные', 'Дневник хранится на телефоне. Синхронизацию с Google Диском вы включаете сами.']
    ],
    contact: {title:'Связь с разработчиком', paragraphs:[
      'По вопросам о Somna, конфиденциальности или удалении данных напишите на адрес поддержки приложения, указанный на экране согласия при входе через Google. Не отправляйте пароли и файлы дневника.'
    ]},
    host: {title:'Посещение сайта', paragraphs:[
      'Сайт Somna размещен на GitHub Pages. Для защиты сервиса GitHub регистрирует IP-адрес посетителя. На сайте нет форм входа, рекламы или собственной аналитики. Сайт не получает записи дневника.',
      'Только на странице приглашения работает JavaScript самого сайта. Идентификатор файла идет в ссылке после знака #. При открытии страницы браузер не отправляет эту часть адреса серверу. Скрипт проверяет формат идентификатора в браузере и готовит кнопку «Открыть Somna». Страница не обращается к Диску. После нажатия кнопки идентификатор передается приложению. Для доступа к итогам требуется подтверждение в приложении и в окне Google.'
    ]},
    hostLink: 'Конфиденциальность на GitHub',
    guideSections: [
      {id:'diary', title:'Как записать сон', paragraphs:[
        'Проведите по полосе дней в «Истории сна» вправо для перехода к предыдущей неделе или влево для перехода к следующей. В «Настройках» можно выбрать начало недели в понедельник или воскресенье.',
        'Чтобы перейти к другой дате, откройте календарь Somna. Нажмите на заголовок с месяцем и годом для выбора месяца, затем на год для выбора года. Выберите день и нажмите «Применить».',
        'В «Истории сна» откройте «Сон», выберите день и нажмите «Редактировать сон». Отметьте все периоды, когда вы спали, и нажмите «Сохранить». Остальные предложения за этот день перейдут в архив. Кнопка «Просмотреть архивные» открывает все периоды, включая отмеченные. Там можно изменить выбор.',
        'Проверьте дату над списком. В редакторе и архиве рядом с датой видны «Сегодня» или «Вчера». Для перехода с прошлого дня на текущий нажмите «Сегодня». Если время окончания записи еще не наступило по часам телефона, Somna сохранит запись и учтет ее только после окончания. Для разделенной записи важен конец последней части.',
        'Чтобы получать подсказки, разрешите доступ к истории использования телефона. Somna предложит паузы дольше 15 минут. Паузы от 15 минут каждая можно объединить, если между ними прошло меньше двух минут. Несколько коротких включений и выключений экрана внутри этого промежутка не мешают объединению. Работа распознанного будильника считается бездействием. История до обновления не пересчитывается.',
        'При открытии редактора Somna может заранее отметить две или больше длинных пауз. Каждая должна длиться не меньше часа, перерывы между ними - не больше 30 минут, а суммарная длительность самих пауз - не меньше 3 часов. Ранее проверенные периоды и совпадающие записи часов остаются без изменений. Проверьте отметки и снимите лишние. Выбор попадет в дневник только после нажатия «Сохранить».',
        'Если вы уснули с включенным экраном, выберите «Экран включен» и укажите границы сна. Если нужного периода нет, нажмите «Добавить сон вручную». Кнопка «Добавить пробуждение» делит период на две части. Время засыпания по умолчанию составляет 10 минут. Для каждой части его можно изменить от нуля до полной длительности этой части.',
        'Чтобы считать сон с самого начала периода, нажмите «0 минут» на его карточке, затем «Сохранить». В окне редактирования под полем времени засыпания тоже есть кнопка «0 минут». В этом случае сначала нажмите «Применить». Другие периоды и настройка по умолчанию не изменятся.',
        'Чтобы сразу считать сон с начала всех новых периодов, в «Настройках» выберите «Засыпание», нажмите «0 минут» и «Сохранить». Уже записанный сон не изменится.'
      ]},
      {id:'zones', title:'Сон в разных часовых поясах', paragraphs:[
        'Если вы уснули и проснулись в разных часовых поясах, ищите сон на местную дату пробуждения. Somna вычитает время засыпания из фактически прошедшего времени. После смены пояса телефона сохраненные периоды не сдвигаются.',
        'В «Редактировать сон» откройте период и проверьте пояс отдельно у начала и конца. В поиске укажите город или смещение UTC. «Сохранить момент и длительность» меняет показания часов в выбранном поясе. «Оставить время на часах» сохраняет местное время и может изменить длительность. Если при переводе часов время повторяется, выберите нужное смещение UTC.',
        'В авиарежиме телефон может определить новый пояс с задержкой. При первом чтении старых периодов без пояса Somna применяет текущий пояс телефона. Проверьте время сна в поездках вручную.'
      ]},
      {id:'moon', title:'Фаза Луны на карточке сна', paragraphs:[
        'Фаза Луны зависит от выбранной даты. Somna рассчитывает ее на телефоне без разрешений. Без координат небесный север на изображении находится сверху.',
        'Чтобы уточнить наклон Луны, нажмите на нее и выберите «Использовать примерное местоположение». Разрешите доступ при использовании приложения. Для прошлых дат Somna тоже использует текущее место наблюдения. Координаты обрабатываются только в памяти телефона и не попадают в дневник.'
      ]},
      {id:'continuity', title:'Основной сон и пробуждения', paragraphs:[
        'Somna автоматически определяет основной сон за день. Это самый длинный период сна с учетом перерывов. Части сна с перерывами до 60 минут включительно относятся к одному периоду. Если вы добавили пробуждение внутри одной записи, ее части остаются вместе и при более долгом перерыве. Время бодрствования вычитается. Короткий дневной сон вне основного периода учитывается отдельно.',
        'В разделе «Сон» откройте выбранную дату. Начиная с возраста 3 лет Somna оценивает непрерывность основного сна по числу пробуждений дольше 5 минут и общему времени бодрствования между засыпанием и подъемом. Оценка опирается на рекомендации National Sleep Foundation и зависит от полноты записей. Дневник не видит незаписанных пробуждений.',
        'Самочувствие после пробуждения и собственную оценку качества сна укажите отдельно в разделе «Дневник».'
      ], sources:[
        ['https://pubmed.ncbi.nlm.nih.gov/28346153/', 'Рекомендации National Sleep Foundation по качеству сна']
      ]},
      {id:'habits', title:'Как записать самочувствие и привычки', paragraphs:[
        'В «Истории сна» выберите дату пробуждения. В разделе «Дневник» откройте «Самочувствие и привычки» и нажмите «Добавить отметки». Оцените утреннее самочувствие и качество сна от 1 до 5. Если сна не было, пропустите оценку качества.',
        'Отметьте кофеин, алкоголь, тренировку, стресс и прием лекарств за время бодрствования перед этим сном, даже если это было вчера. Выбирайте «Нет», если этого точно не было. Если не уверены, пропустите вопрос. Названия, количество и другие подробности можно указать по желанию.',
        'Отметки хранятся только на телефоне. Можно удалить отметки за отдельный день, сохранив записи сна.'
      ]},
      {id:'sounds', title:'Как записать и проверить звуки сна', paragraphs:[
        'В «Истории сна» откройте «Звуки», затем «Звуки сна». Сначала получите согласие всех, кто может попасть на запись. Потребуются доступ к микрофону и уведомления с кнопкой «Стоп». Для разового сеанса нажмите «Начать запись».',
        'Чтобы записывать звуки ежедневно, укажите начало и конец интервала и включите «Автозапись». По умолчанию она выключена. Исходное время с 23:00 до 07:00 можно изменить. Расписание следует за местным временем телефона. Сеанс длится не больше 12 часов.',
        'Пока действует расписание, на телефоне видно постоянное уведомление. В ожидании микрофон выключен. Когда наступает время записи, Somna автоматически выделяет фрагменты до 15 секунд и пропускает длительную тишину. Экран можно выключить. В режиме энергосбережения Android может задержать начало.',
        'В конце интервала микрофон выключается до следующего сеанса. «Стоп» в приложении или уведомлении отключает и запись, и расписание. Если Android остановил Somna, вы убрали ее из списка недавних приложений или перезагрузили телефон, откройте Somna для восстановления включенного расписания.',
        'После остановки откройте дату окончания сеанса. Прослушайте фрагмент и выберите категорию звука. В статистику храпа за день и 7 дней входит только время звучания в сохраненных фрагментах, которые вы отметили как «Храп». Somna не переносит их на всю ночь и не меняет длительность сна.',
        'Somna автоматически экономит место. На Android 10 и новее Somna может сжимать новые фрагменты с потерями качества в формате Opus. Если Opus недоступен, приложение использует сжатие без потерь или оставляет исходный звук. Старые записи текущего архива Somna постепенно сжимает в фоне без потерь. Метки и сроки хранения сохраняются.',
        'Somna запоминает местное время начала фрагмента и дату окончания сеанса. Для старых записей без смещения UTC Somna при первом чтении использует текущий пояс телефона. После смены пояса дата и время в архиве не сдвигаются.',
        'По умолчанию каждый фрагмент доступен 30 суток с момента его начала. Новые записи не вытесняют старые. По истечении срока файл становится недоступен. Somna удалит его при обращении к архиву или ближайшей фоновой очистке. Android может отложить очистку.',
        'Нажмите «Сохранить навсегда» у любого фрагмента, чтобы исключить его из автоматической очистки. Фильтр «Сохраненные» покажет такие записи за все даты. При отмене сохранения действует исходный срок. Если он уже истек, фрагмент будет удален сразу после подтверждения.',
        'Somna хранит записи в зашифрованном виде только на телефоне. В «Звуках» можно удалить отдельный фрагмент или весь текущий архив вместе с метками. При очистке данных или удалении приложения будут удалены и бессрочно сохраненные записи. Восстановить их из облака нельзя.',
        'При переходе с версии до 1.9.0 прежний локальный архив звуков остается отдельно на телефоне. Somna Free не может открыть или автоматически очистить его. Удалите ненужные фрагменты до перехода.'
      ]},
      {id:'stats', title:'Как читать статистику', paragraphs:[
        'Ночь относится к дате окончательного пробуждения. К ней добавляется дневной сон за тот же день. Somna вычитает время засыпания из каждой части и учитывает пересечения один раз, в том числе при ручном вводе. Если сна совсем не было, нажмите «Сна не было» в истории. Этот день войдет в среднее с нулем, а дни без отметок останутся пропусками.',
        'В «Статистике» откройте «Мой сон». Выберите дни, недели, месяцы или календарные годы. Для недель, месяцев и лет доступны сумма и среднее за отмеченные дни. Серый пунктир и индикатор прогресса учитывают вашу личную норму на каждую дату. История норм сохраняется.',
        'Цвет в карточке «Всего сна», статистике и виджетах зависит от общей длительности сна за сутки, включая дневной сон. Somna использует возрастные рекомендации National Sleep Foundation (NSF). Это ориентир для сравнения. По цвету нельзя судить о состоянии здоровья.',
        'Зеленый означает, что длительность сна входит в рекомендуемый диапазон. Желтый отмечает более короткий или долгий сон, который может подходить некоторым людям этого возраста. Красный отмечает слишком короткий или долгий сон за пределами расширенного диапазона. Дни без записей остаются без подсветки.',
        'Чтобы указать свой возраст, откройте «Настройки», нажмите «Рассчитать норму», введите возраст и нажмите «Сохранить и выйти». Применять новую норму не нужно. Для всех дат Somna использует текущий возраст из сохраненной анкеты. Если вы не указали возраст, приложение показывает ориентир для взрослых 26-64 лет.',
        'В «Настройках» задайте норму вручную или рассчитайте ее по возрасту, привычной длительности сна или выбранным дням отдыха. Для расчета по дневнику отметьте от 3 до 28 дней. Норма действует со дня применения. Если изменить ее несколько раз за день, сохранится последнее значение. Здесь же можно выбрать начало недели и обычное время засыпания.'
      ]},
      {id:'routine', title:'Как проверить регулярность сна', paragraphs:[
        'В «Статистике» откройте «Режим». По умолчанию показаны последние семь полных дней, включая вчерашний. Перелистывайте недели или выберите последнюю дату периода в календаре.',
        'Дефицит за 7 дней показывает, сколько минут суммарно не хватило до личной нормы. Somna считает нехватку отдельно по норме каждой даты и складывает только положительные значения. Если вы отметили «Сна не было», учитывается вся норма. Пропуски исключаются. Более долгий сон в другие дни не уменьшает дефицит.',
        'Индекс регулярности сна (SRI) показывает, как часто вы спите или бодрствуете в одно и то же время в соседние дни. Somna сравнивает отметки с разницей в 24 часа, включая дневной сон и пробуждения. Чем чаще состояние совпадает, тем выше индекс. Длительность сна оценивается отдельно.',
        'Для этого расчета сутки идут с 20:00 накануне до 20:00 выбранной даты. Somna сравнивает только соседние отмеченные дни. Somna пропускает дни без отметок, сутки с переводом часов и дни со сменой пояса во время сна. Соседние дни с разными смещениями UTC на их границе также не сравниваются. Отметка «Сна не было» учитывается как бодрствование. Если нет соседних дней для сравнения или в них совсем не было сна, оценки нет.',
        'При неполных данных индекс предварительный. За полную неделю его можно сравнить с результатами исследования взрослых 40-79 лет. Значения ниже 71,6 относятся к низкой регулярности, от 71,6 до 87,3 включительно - к средней, выше 87,3 - к высокой. Эти границы отражают результаты участников исследования. Они не задают медицинскую норму и не применяются к несовершеннолетним.'
      ], sources:[
        ['https://pmc.ncbi.nlm.nih.gov/articles/PMC8503839/', 'Как рассчитывают индекс регулярности сна'],
        ['https://pubmed.ncbi.nlm.nih.gov/39603689/', 'Исследование регулярности сна у взрослых 40-79 лет']
      ]},
      {id:'widgets', title:'Как добавить виджет', paragraphs:[
        'В Somna Free 1.10.0 откройте «Настройки», затем «Виджеты». Выберите виджет и нажмите «Добавить на главный экран». Подтвердите размещение в окне приложения главного экрана. Somna проверит, появился ли новый виджет. Нажмите «Открыть главный экран» и проверьте соседние страницы.',
        'Если добавление не подтверждено, проверьте свободное место и блокировку раскладки. Если добавление из приложения не поддерживается, удерживайте палец на свободном месте главного экрана, откройте «Виджеты» и выберите Somna вручную.',
        '«Сон сегодня» показывает подтвержденную длительность сна и вашу норму на сегодня. Нажмите на виджет, чтобы открыть историю сна.',
        '«Моя неделя» показывает график за текущую неделю. Она начинается с понедельника или воскресенья по вашему выбору в настройках. Среднее учитывает только отмеченные дни, включая дни с отметкой «Сна не было». Нажмите на виджет, чтобы открыть статистику.',
        'В разделе «Форма образца» выберите исходные пропорции, широкий, квадратный или высокий вид. Это меняет только образец. На главном экране удерживайте виджет и потяните рамку по горизонтали или вертикали. Доступные размеры зависят от приложения рабочего стола.',
        'Итоги можно увидеть, не открывая Somna. Чтобы скрыть их, удерживайте виджет и удалите его с главного экрана. Записи останутся в дневнике.'
      ]},
      {id:'drive', title:'Как синхронизировать личный дневник', paragraphs:[
        'Перед синхронизацией через аккаунт или файл обновите Somna на всех устройствах до 1.10.0 или новее. В личную копию входят пояса или смещения UTC для начала и конца периодов. В общие итоги они не попадают. Ранние версии Somna могут не прочитать обновленную копию.',
        'Откройте первый раздел «Синхронизация» в «Настройках» или нажмите кнопку аккаунта справа вверху любой основной вкладки. На ней видно «Без аккаунта» или первую букву адреса Google.',
        'Нажмите «Войти через Google». Если аккаунт уже подключен для приглашений, нажмите «Синхронизировать дневник». Проверьте адрес и подтвердите объединение. На другом телефоне подключите тот же аккаунт. Somna найдет копию в скрытой папке Диска. Можно также оставить дневник только на телефоне.',
        'Личная копия включает записи сна, архив, историю экрана, нормы и анкету расчета нормы. Отметки о самочувствии и привычках, звуки и их метки остаются только на телефоне. Это относится и к копии в отдельном файле.',
        'При переходе с файла на аккаунт сначала проверьте, что на телефоне есть все нужные записи. После подтверждения файл останется в хранилище без дальнейших обновлений. Облачные изменения отправляются автоматически. После перерыва связи или роуминга Somna дождется доступа к интернету вне роуминга.'
      ]},
      {id:'files', title:'Как сохранить копию с паролем', paragraphs:[
        'Для отдельной копии без прямой синхронизации через аккаунт разверните «Синхронизация через файл». Нажмите «Создать защищенную копию» и сохраните Somna.somna в личной папке. Введите пароль длиной от 12 до 256 символов, повторите его и нажмите «Зашифровать и сохранить».',
        'Сохраните пароль в надежном месте. Somna не может его восстановить. На другом телефоне откройте Somna и нажмите «Открыть существующий файл», выберите ту же копию, введите пароль и подтвердите объединение.',
        'Обновление старых JSON приостановлено. Кнопка «Проверить старую копию» позволяет отдельно подтвердить «Синхронизировать без шифрования». Если нужные записи уже на телефоне, можно отключить JSON и создать защищенную копию. Старый файл останется доступен прежним читателям.',
        'Снимки экрана сохраняются отдельно от зашифрованного дневника. Проверьте, куда галерея отправляет их автоматически. Окно ввода пароля защищено от снимков.'
      ]},
      {id:'sharing', title:'Как пригласить по почте', paragraphs:[
        'В «Настройках» ниже синхронизации нажмите «Приглашения и доступ», затем «Пригласить по почте». Если Google запросит отдельное разрешение для обмена итогами, подтвердите его. Укажите основной адрес аккаунта Google получателя, проверьте его и нажмите «Пригласить и открыть доступ». Чтобы поделиться итогами с несколькими людьми, пригласите каждого отдельно.',
        'Google Диск отправит новому получателю письмо со ссылкой. Ему будут видны даты и общая длительность сна по дням. Подробный дневник оставьте закрытым. Для действующего получателя можно нажать «Скопировать приглашение». Чтобы закрыть доступ, нажмите «Отозвать доступ» у нужного адреса и дождитесь подтверждения Google.',
        'Если раньше вы обменивались файлами вручную, выберите «Перейти к приглашениям» и подтвердите «Отключить файлы». Сами файлы и выданные права останутся в хранилище. Личная синхронизация продолжит работать.'
      ]},
      {id:'receive', title:'Как принять приглашение и сравнить сон', paragraphs:[
        'На Android откройте ссылку Somna из письма и нажмите «Открыть Somna». Если приложение не открылось, скопируйте ссылку и в разделе «Приглашения и доступ» нажмите «Вставить приглашение из письма».',
        'Используйте аккаунт, на который пришло письмо. Нажмите «Принять приглашение» и подтвердите предложенную сводку в окне Google. Итоги будут обновляться автоматически. Ваш сон останется личным, пока вы сами не откроете доступ.',
        'В «Статистике» откройте «Сравнение». Выберите одного человека, который открыл вам доступ, и сравните свой сон с его итогами по дням, неделям, месяцам или календарным годам. Чтобы посмотреть другие итоги, выберите другого человека.'
      ]},
      {id:'watch', title:'Как добавить сон с часов', paragraphs:[
        'Somna учитывает смещения UTC начала и конца сеанса, если Health Connect их передает. Проверьте местное время сна в поездке перед сохранением.',
        'В приложении часов включите передачу сна в Health Connect. В «Настройках» Somna откройте «Умные часы» и нажмите «Подключить часы». Подтвердите чтение сна. Для подсказок о движении можно отдельно включить «Также читать шаги».',
        'В «Истории сна» откройте «Сон» и выберите день с сохраненным сном. Пока приложение открыто, Somna показывает фазы сна за последние 14 суток, если часы передали их в Health Connect. Рядом на отдельной ленте видна активность экрана телефона. По ней нельзя определить фазы сна. Somna не сохраняет и не передает исходные данные о фазах.',
        'Когда вы открываете Somna, приложение автоматически сравнивает записи сна с часов и активность телефона, если вы разрешили доступ к истории использования. Включенный экран, фоновое видео или случайное переключение трека с наушников сами по себе не сокращают сон.',
        'В редакторе сна нажмите «Проверить периоды» в подсказке часов. Частые переходы между приложениями могут указывать на пробуждение. Шаги служат подсказкой и не сокращают сон автоматически.',
        'Если возможное пробуждение по телефону длилось меньше двух минут, а часы отметили не менее 15 минут сна с каждой стороны, Somna по умолчанию оставит это время во сне. При проверке вы можете изменить выбор. Пробуждения, которые вы указали сами или которые зафиксировали часы, сохраняются.',
        'Сверьте границы, добавьте периоды в редактор и нажмите «Сохранить». Для сна с часов время засыпания по умолчанию равно нулю. Ручные записи сохраняются, а пересечения учитываются один раз.'
      ]}
    ],
    termsSections: [
      {title:'Для чего нужна Somna', paragraphs:[
        'Somna Free 1.10.0 - личный дневник сна для Android 9 и новее. Для смены языка откройте «Настройки» и нажмите на глобус вверху. Доступны русский, английский, испанский, португальский, французский, немецкий, вьетнамский и упрощенный китайский. Можно выбрать язык телефона или найти язык по названию. Приложение помогает записывать сон, просматривать статистику и сравнивать длительность сна с выбранной нормой. Сайт содержит описание приложения и инструкции.',
        'Паузы в использовании телефона, записи с часов и расчет нормы дают ориентир. Проверяйте предложенные периоды и исправляйте ошибки. Приложение не предназначено для диагностики или лечения.'
      ]},
      {title:'Доступ и хранение', paragraphs:[
        'Дневник можно вести на устройстве без регистрации. Доступ к истории использования телефона, Health Connect, микрофону, уведомлениям и Google Диску нужен только для соответствующих функций. Вы можете отозвать разрешения.',
        'Отключите автозапись, если рядом есть люди, которые не дали согласия на запись.',
        'Включайте запись только с согласия всех присутствующих. Перед тем как отметить храп, прослушайте фрагмент. Итог зависит от ваших отметок и охватывает только сохраненные фрагменты.',
        'Отметки о самочувствии и привычках, звуки и их метки остаются на телефоне. Восстановить их из копии дневника нельзя.',
        'Перед удалением приложения или сменой телефона проверьте, что у вас есть доступ к актуальной копии дневника. Без копии восстановить удаленные записи с сервера Somna невозможно. У приложения нет такого сервера.'
      ]},
      {title:'Обмен итогами', paragraphs:[
        'Делитесь только данными, на передачу которых у вас есть право. Проверьте адрес получателя перед открытием доступа. Не передавайте другим людям полный файл дневника для сравнения итогов.',
        'Уважайте конфиденциальность других участников. Спросите их согласие, прежде чем передавать их результаты кому-либо еще. После отзыва доступа у получателей могут остаться сделанные ими копии.'
      ]},
      {title:'Сторонние сервисы', paragraphs:[
        'Доступность облачной синхронизации и импорта зависит от устройства, сети, аккаунта, разрешений и настроек выбранного сервиса. К Google Диску, Health Connect и другим подключенным сервисам применяются их собственные условия.'
      ]}
    ]
  },
  en: {
    invite: 'You are invited to Somna', open: 'Open Somna',
    inviteText: 'Compare daily sleep totals. Sign in with the Google account that received the invitation and confirm access in the app. Your own totals stay private.',
    inviteHelp: 'If Somna does not open, copy the link in your email. In Somna, go to Settings, open Invites and access and paste the invitation from your email.',
    menu: 'Navigation', skip: 'Skip to content', how: 'How it works', data: 'Data', home: 'Home',
    title: 'Sleep diary', sub: 'for Android', intro: 'Track sleep and awakenings, check your routine and log how you feel in the morning.',
    alt: 'Sleep history in Somna with a daily total of 9 hours and 16 minutes.',
    description: 'An Android sleep diary for nights and naps. Record time awake and see how your sleep compares with your personal goal.',
    guide: 'How Somna works', privacy: 'Privacy policy', terms: 'Terms of use',
    topics: 'Somna features', contents: 'Contents', updated: 'December 29, 2026', privacyUpdated: 'December 29, 2026', source: 'Source code', download: 'Download APK',
    cards: [
      ['Diary', 'Log your sleep and habits. You can also record sleep sounds on your phone.'],
      ['Statistics', 'Compare your sleep with your goal and check how regular your week was.'],
      ['Data', 'Your diary stays on your phone unless you choose to sync it with Google Drive.']
    ],
    contact: {title:'Contact the developer', paragraphs:[
      'For questions about Somna, privacy or data deletion, use the support email shown on the Google consent screen when signing in to Somna. Please keep passwords and diary files private.'
    ]},
    host: {title:'Visiting this website', paragraphs:[
      'GitHub Pages hosts the Somna website. GitHub logs visitors’ IP addresses for security. Somna adds no sign-in forms, ads or analytics to these pages. The website does not receive diary entries.',
      'Only the invitation page runs JavaScript, served by this site. The file ID follows the # sign in the link. When you open the page, your browser does not send that part of the address to the server. The script checks the ID format in your browser and prepares the Open Somna button. The page does not contact Drive. Tapping the button passes the ID to the app. Accessing the totals requires confirmation in Somna and in the Google window.'
    ]},
    hostLink: 'GitHub Privacy Statement',
    guideSections: [
      {id:'diary', title:'Record your sleep', paragraphs:[
        'In Sleep history, swipe right on the row of dates for the previous week or left for the next week. Choose Monday or Sunday as the first day of the week in Settings.',
        'To jump to a date, open the Somna calendar. Tap the month and year heading to choose a month, then tap the year to choose a year. Select a day and tap Apply.',
        'In Sleep history, open Sleep, pick a date and tap Edit sleep. Select all the periods you slept through and tap Save. Somna archives the remaining suggestions for that day. Tap View archive to review every period, including those already selected, and change your choices.',
        'Check the date above the list. The editor and archive label today and yesterday. Tap Today to return from a past date. If a record ends in the future according to your phone clock, Somna keeps it and waits until it ends before including it in sleep totals. For a split record this means the end of the last segment.',
        'For suggestions, grant usage access on your phone. Somna suggests breaks in screen activity longer than 15 minutes. Somna can combine breaks lasting at least 15 minutes each if the gap between them is under two minutes, even if the screen turned on and off several times during that gap. Time in a recognized alarm app counts as inactivity. The update leaves earlier history unchanged.',
        'When you open the editor, Somna may preselect two or more long breaks in screen activity. Each break must last at least an hour, gaps between breaks must be 30 minutes or less, and the breaks themselves must total at least 3 hours. Somna leaves previously reviewed periods and overlapping watch records unchanged. Check the selection and remove any extra periods. Only tapping Save adds your selection to your diary.',
        'If you left the screen on, choose Screen on and enter your sleep times. If the period is missing, tap Add sleep manually. Use Add awake time to split a period in two. The default time to fall asleep is 10 minutes. You can set it for each part from zero up to the length of that part.',
        'To count sleep from the start of a period, tap 0 minutes on its card, then Save. You can also tap 0 minutes below the time to fall asleep field in the editor, then Apply and Save. Other periods and your default stay unchanged.',
        'To use zero minutes for all new periods, open Settings, choose Time to fall asleep, then tap 0 minutes and Save. Existing records stay unchanged.'
      ]},
      {id:'zones', title:'Sleep across time zones', paragraphs:[
        'If you went to sleep and woke up in different time zones, look for your sleep on the local date you woke up. Somna subtracts your time to fall asleep from the actual elapsed time. Changing the phone time zone does not shift saved periods.',
        'In Edit sleep, open the period and check the start and end time zones separately. Search by city or UTC offset. Keep the same instant and duration shows the same moment in the chosen zone. Keep the local clock time preserves the time shown on the clock and may change the duration. If a clock change repeats a local time, choose the UTC offset you meant.',
        'In airplane mode, the phone may detect a new time zone late. When Somna first reads older periods without a zone, it uses the current phone time zone. Check your travel dates manually.'
      ]},
      {id:'moon', title:'Moon phase on the sleep card', paragraphs:[
        'Somna calculates the Moon phase for the selected date on your phone without needing permission. Without a location, the image shows celestial north at the top.',
        'To adjust the tilt, tap the Moon and choose Use approximate location. Allow access while using the app. Somna uses your current viewing location even for past dates. It handles the coordinates only in memory and leaves them out of your diary.'
      ]},
      {id:'continuity', title:'Main sleep and awakenings', paragraphs:[
        'Somna automatically identifies your longest sleep period as your main sleep. It combines sleep segments separated by up to 60 minutes. If you add an awakening within a single entry, the segments stay together even when that break lasts longer. Time awake is excluded from sleep duration. Short naps outside the main sleep period are counted separately.',
        'Open a date under Sleep. For ages 3 and up, Somna estimates continuity from awakenings longer than 5 minutes and total time awake within the main sleep period. This estimate follows National Sleep Foundation recommendations and depends on your entries. Somna misses unrecorded awakenings.',
        'In Diary, you can separately rate how you felt on waking and your own sleep quality.'
      ], sources:[
        ['https://pubmed.ncbi.nlm.nih.gov/28346153/', 'National Sleep Foundation recommendations on sleep quality']
      ]},
      {id:'habits', title:'Log wellbeing and habits', paragraphs:[
        'In Sleep history, choose the date you woke up. In Diary, open Wellbeing and habits and tap Add check-in. Rate morning wellbeing and sleep quality from 1 to 5. Skip the quality rating if you had no sleep.',
        'Log caffeine, alcohol, exercise, stress and medication during the waking period before that sleep, even if it was yesterday. Choose No if you know something did not happen. Skip a question if you are unsure. Names, amounts and other details are optional.',
        'Check-ins stay on your phone. You can delete a check-in for one day without deleting sleep records.'
      ]},
      {id:'sounds', title:'Record and review sleep sounds', paragraphs:[
        'In Sleep history, open Sounds, then Sleep sounds. Get consent from everyone who could be recorded. Allow microphone access and notifications with a Stop button. For one session, tap Start recording.',
        'For daily sessions, choose a start and end time and turn on Automatic recording. It is off by default. You can change the preset hours of 23:00 to 07:00. Somna uses your phone’s local time. Each session lasts up to 12 hours.',
        'A persistent notification shows when the schedule is active. The microphone stays off while waiting. At the scheduled time, Somna automatically saves clips of up to 15 seconds, skipping long silences. The screen can be off. Android power saving can delay the start.',
        'The microphone turns off at the end of the interval until the next session. Tap Stop in Somna or the notification to turn off both recording and the schedule. If Android stops Somna, you remove it from recent apps or you restart your phone, reopen Somna to resume an enabled schedule.',
        'After you stop recording, open the date the session ended. Play a clip and select its sound category. Daily and 7-day snoring totals count only audible time in saved clips you marked Snoring. Somna does not extrapolate to the whole night or change your sleep duration.',
        'Somna saves space automatically. On Android 10 and later, Somna uses lossy Opus compression for new clips when the phone supports it. Otherwise it uses lossless compression or keeps the original audio. Somna uses only lossless compression for older clips and processes them in the background, a few at a time. Labels and retention periods stay the same.',
        'Somna keeps the local start time of a clip and the local date the session ended. For older clips without UTC offsets, it uses the phone time zone when it first reads them. Later time zone changes do not shift these dates and times.',
        'By default each clip is available for 30 days from its start. New clips do not displace older ones. Expired clips are no longer accessible. Somna deletes the files the next time it accesses the archive or runs a background cleanup. Android may delay cleanup.',
        'Tap Keep forever on any clip to exclude it from automatic cleanup. The Saved filter shows these clips across all dates. If you undo this choice, the original expiry still applies. If the clip has already expired, it is deleted as soon as you confirm.',
        'Somna stores encrypted recordings only on your phone. In Sounds you can delete one clip or the entire current archive, including labels. Clearing app data or uninstalling Somna also deletes clips marked Keep forever. You cannot restore them from the cloud.',
        'When you upgrade from a version before 1.9.0, the old sound archive stays separate on your phone. Somna Free cannot open or automatically clear it. Delete unwanted clips before switching.'
      ]},
      {id:'stats', title:'Read your statistics', paragraphs:[
        'Nighttime sleep counts toward the date you finally wake up, together with that day’s naps. Somna subtracts the time it took to fall asleep from each part and counts overlaps only once, including manual entries. If you did not sleep at all, tap No sleep in your history. That day counts as zero in the average. Unmarked days remain gaps.',
        'In Statistics, open My sleep. Choose days, weeks, months or calendar years. For weeks, months and years, switch between total and average sleep for recorded days. The gray dashed line and progress indicator use your personal goal for each date. Somna keeps your goal history.',
        'Colors on the Total sleep card, in statistics and on widgets reflect your total sleep over 24 hours, including naps. Somna uses the age ranges recommended by the National Sleep Foundation (NSF). The colors are a visual guide and cannot diagnose a health condition.',
        'Green means your sleep falls within the recommended range. Yellow means you slept a little less or more, within a wider range that may suit some people your age. Red means your sleep falls below or above that wider range. Days without entries have no highlight.',
        'To enter your age, open Settings, tap Calculate sleep goal, enter your age and tap Save and close. You can keep your personal goal unchanged. Somna uses the current age in your saved questionnaire for all dates. If you have not entered an age, it shows the reference range for adults aged 26 to 64.',
        'In Settings, enter a goal or calculate one using your age, usual sleep duration or days you felt rested. For a diary estimate, select 3 to 28 days. A goal applies from the day you set it. If you change it several times in one day, the last value counts. You can also choose the first day of the week and your usual time to fall asleep.'
      ]},
      {id:'routine', title:'Check your sleep regularity', paragraphs:[
        'In Statistics, open Routine. By default, you see the seven completed days ending yesterday. Browse earlier weeks or pick the last date of the period on the calendar.',
        'The 7-day shortfall adds up the minutes you fell short of your personal goal on each recorded date. A day marked No sleep contributes its entire goal. Missing days are skipped. Extra sleep on other days does not reduce the total.',
        'The Sleep Regularity Index (SRI) measures how often you are in the same state, asleep or awake, at points 24 hours apart on consecutive days. It includes naps and awakenings. More matches mean a higher index. Sleep duration is assessed separately.',
        'For this calculation, a day runs from 8 pm the previous evening to 8 pm on the selected date. Somna compares consecutive recorded days only. It skips missing days, days with a clock change and days when you changed time zones during sleep. It also skips pairs with different UTC offsets at the boundary between days. A day marked No sleep counts as time awake. There is no score without consecutive recorded days or if there was no sleep in the days compared.',
        'A partial week gives a preliminary index. For a complete week, you can compare the index with results from a study of adults aged 40 to 79. Regularity was low below 71.6, moderate from 71.6 through 87.3 and high above 87.3. These research categories are not medical standards and do not apply to anyone under 18.'
      ], sources:[
        ['https://pmc.ncbi.nlm.nih.gov/articles/PMC8503839/', 'How the Sleep Regularity Index is calculated'],
        ['https://pubmed.ncbi.nlm.nih.gov/39603689/', 'Study of sleep regularity in adults aged 40 to 79']
      ]},
      {id:'widgets', title:'Add a home screen widget', paragraphs:[
        'In Somna Free 1.10.0, open Settings, then Widgets. Choose a widget and tap Add to home screen. Confirm placement in your launcher. Somna checks whether a new widget appeared. Tap Open home screen and check the other pages too.',
        'If placement was not confirmed, check for free space and unlock the home screen layout. If your launcher cannot add widgets from Somna, press and hold an empty area on your home screen, open Widgets and choose Somna manually.',
        'Sleep today shows how much sleep you recorded today and your goal for the day. Tap it to open Sleep history.',
        'My week shows the current week starting on the day you chose in Settings. The average includes only recorded days, including days marked No sleep. Tap the widget to open Statistics.',
        'Under Preview shape, try Default, Wide, Square or Tall. This changes the preview only. On your home screen, touch and hold the widget and drag its edges horizontally or vertically. Available sizes depend on your launcher.',
        'Anyone who can see your home screen can see these totals. To hide them, touch and hold the widget and remove it from the home screen. Your diary entries stay in Somna.'
      ]},
      {id:'drive', title:'Sync your private diary', paragraphs:[
        'Before syncing by account or file, update every device to Somna 1.10.0 or later. Personal copies include time zone IDs or UTC offsets at the start and end of each period. Shared totals exclude them. Older versions may be unable to read the updated copy.',
        'Open Sync at the top of Settings or tap the account button at the top right of any main tab. It shows No account or the first letter of your Google email address.',
        'Tap Sign in with Google. If you already use this account for invitations, tap Sync my diary. Check the address and confirm the merge. Use the same account on your other phone. Somna finds the copy in its hidden Drive folder. You can also keep the diary on your phone only.',
        'Your private copy includes sleep records, archived periods, screen history, goals and the goal questionnaire. Your check-ins, sounds and labels stay only on your phone. The same exclusions apply to file backups.',
        'Before switching from a file to an account, check that your phone has all the entries you need. Once you confirm, the file stays in storage and stops receiving updates. Cloud changes sync automatically. If you go offline or start roaming, Somna waits for a non-roaming internet connection.'
      ]},
      {id:'files', title:'Save a password-protected copy', paragraphs:[
        'For a separate copy without direct account sync, expand Sync using a file. Tap Create a protected copy and save Somna.somna in a private folder. Choose a password of 12 to 256 characters, enter it again and tap Encrypt and save.',
        'Keep the password somewhere safe. Somna cannot recover it. On another phone, open Somna and tap Open existing file. Choose the same copy, enter the password and confirm the merge.',
        'Sync with older JSON files is paused. Tap Review previous copy to confirm Sync without encryption separately. If your phone already has all the entries you need, disconnect the JSON file and create a protected copy. Anyone with access to the old file can still read it.',
        'Screenshots are saved outside the encrypted diary. Check where your gallery automatically uploads them. The file password dialog blocks screenshots.'
      ]},
      {id:'sharing', title:'Invite someone by email', paragraphs:[
        'In Settings, below Sync, tap Invites and access, then Invite by email. Google may request separate permission to share totals. Enter the recipient’s primary Google Account email address, check it and tap Invite and share. To share your totals with several people, invite each person separately.',
        'Google Drive emails a link to the new recipient. They can see dates and total sleep for each recorded day. Keep the detailed diary private. For an existing recipient, tap Copy invitation link. To stop sharing, tap Revoke access next to their address and wait for Google to confirm.',
        'If you shared files manually, tap Switch to invitations and confirm Disconnect files. Existing files and permissions stay in your storage service. Private diary sync continues.'
      ]},
      {id:'receive', title:'Accept an invitation and compare sleep', paragraphs:[
        'On Android, follow the Somna link in the email and tap Open Somna. If the app does not open, copy the link, open Invites and access and tap Paste invitation link.',
        'Use the account that received the email. Tap Accept invitation and confirm the suggested summary in the Google window. Totals will update automatically. Your sleep stays private unless you choose to share it.',
        'In Statistics, open Comparison. Choose one person who shared their totals with you. Compare your sleep with theirs by day, week, month or calendar year. To see another person’s totals, select their name.'
      ]},
      {id:'watch', title:'Add sleep from your watch', paragraphs:[
        'Somna uses the UTC offsets for the start and end of the session when Health Connect provides them. Check local times before saving sleep recorded during travel.',
        'Enable sleep sync with Health Connect in your watch app. In Somna settings, open Smartwatch and tap Connect watch. Allow read access to sleep. To see movement hints, you can separately select Also read steps.',
        'In Sleep history, open Sleep and select a day with saved sleep. While the app is open, Somna shows matching sleep stages from the last 14 days if your watch shared them with Health Connect. A separate timeline shows phone screen activity. Screen activity alone cannot identify sleep stages. Somna does not save or share raw sleep stages.',
        'With usage access, Somna automatically compares sleep from your watch with phone activity while Somna is open. Leaving the screen on, playing a video or accidentally skipping a track with your headphones does not by itself shorten your sleep.',
        'In the sleep editor, tap Review periods in a watch suggestion. Repeated app switches can suggest you were awake. Step records are hints and do not automatically reduce your sleep.',
        'If the phone suggests an awakening lasting less than two minutes and the watch recorded at least 15 minutes of sleep on each side, Somna keeps that time as sleep by default. You can change this during review. Awakenings you entered or your watch recorded are preserved.',
        'Check the times, add the periods to the editor and tap Save. Time to fall asleep starts at zero for watch records. Somna preserves manual entries and counts overlapping time only once.'
      ]}
    ],
    termsSections: [
      {title:'Purpose of Somna',paragraphs:[
        'Somna Free 1.10.0 is a personal sleep diary for Android 9 and later. Tap the globe at the top of Settings to follow your phone or search for a language. Choose English, Russian, Spanish, Portuguese, French, German, Vietnamese or Simplified Chinese. It helps you record sleep, review statistics and compare your sleep duration with a chosen goal. This site provides information and instructions for the app.',
        'Screen activity, watch records and the goal calculator provide estimates. Review the suggested periods and correct any mistakes. Somna is not intended to diagnose or treat medical conditions.'
      ]},
      {title:'Access and storage',paragraphs:[
        'You can keep a diary on your phone without registering. Usage access, Health Connect, microphone, notifications and Google Drive permissions are optional and support their respective features. You can revoke them.',
        'Turn off automatic recording if anyone nearby has not consented to being recorded.',
        'Record only with consent from everyone present. Listen to a clip before marking it as snoring. Snoring totals depend on your labels and cover only saved clips.',
        'Wellbeing and habit check-ins, sounds and labels stay on your phone. You cannot restore them from a diary backup.',
        'Before uninstalling the app or changing phones, check that you have access to a current copy of your diary. Somna has no diary server from which the developer can recover deleted records.'
      ]},
      {title:'Sharing totals',paragraphs:[
        'Only share data that you have the right to share. Check the recipient’s address before granting access. Keep the full diary private when comparing sleep totals.',
        'Respect other participants’ privacy. Ask their permission before passing their results on to anyone else. Recipients may keep copies they made before you revoked access.'
      ]},
      {title:'Third-party services',paragraphs:[
        'Cloud sync and imports depend on your device, connection, account, permissions and provider settings. Google Drive, Health Connect and other connected services have their own terms.'
      ]}
    ]
  }
}
