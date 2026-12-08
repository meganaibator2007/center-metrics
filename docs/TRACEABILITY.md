# Матрица прослеживаемости требований

Требования — «Requirements v1.0» (семинар 4, Сфера.Знания, страница «Команда "Учет"»): FR-01 – FR-27, NFR-01 – NFR-17. Тест-кейсы ТК-01 – ТК-17 — стратегия тестирования (семинар 11). Состояние — версия **1.0.0** (ветка `release/1.0.0`, коммит 8ba7e9a и далее), 162 автотеста, проверка 08.12.2026.

Статусы: **реализовано** — есть код и проверка; **частично** — реализована часть или в изменённом по ТЗ виде (указано, что именно); **не реализовано** — кода нет. Требования задним числом не исключались и не переформулировались: изменения ТЗ указаны в примечаниях.

## Функциональные требования

| ID | Требование (кратко) | Пр. | Компонент / файл | Испытание | Статус и результат |
|---|---|---|---|---|---|
| FR-01 | Вход по логину и паролю | M | user/AuthController, common/SecurityConfig, frontend LoginPage | AuthControllerTest, все *FlowTests (вход через API) | реализовано |
| FR-02 | Выход с завершением сессии | M | SecurityConfig (`/api/auth/logout`) | SecurityConfigTest | реализовано |
| FR-03 | Роли и доступ по роли | M | user/Role, common/SecurityConfig, achievement/AchievementAccess | ТК-05, ТК-10; UserControllerTest, AchievementFlowTests, AchievementWorkflowServiceTest | реализовано в изменённом по ТЗ виде: роли ППС/АУП, РОП, директор, администратор вместо «Преподаватель / Администратор» |
| FR-04 | Учётные записи: создание, правка, блокировка, роли | M | user/UserService, UserController, frontend UsersPage, UserFormPage | UserServiceTest, UserFlowTests (блокировка) | реализовано |
| FR-05 | Смена своего пароля | S | AuthController `/password`, PasswordPolicy | UserServiceTest, PasswordPolicyTest | реализовано |
| FR-06 | Сброс пароля с временным паролем | S | UserController `/reset-password` | ТК-17; UserServiceTest.resetPasswordMakesItTemporary | реализовано |
| FR-07 | Показатели: создание, правка, архив, атрибуты | M | indicator/IndicatorService, IndicatorController, frontend IndicatorsPage | ТК-13; IndicatorServiceTest, IndicatorVersionFlowTests, IndicatorMapperTest | реализовано; правка создаёт новую редакцию |
| FR-08 | Справочник категорий показателей | M | common/Category (перечисление ППС, АУП, РОП) | IndicatorServiceTest | частично: категории фиксированы по ТЗ, редактирования справочника нет |
| FR-09 | Набор полей формы для показателя | S | — | — | не реализовано: поля формы задаются типом достижения (AchievementType) |
| FR-10 | Отчётный период с типом и датами | M | period/PeriodService, PeriodController, frontend PeriodsPage | ТК-11; PeriodServiceTest, PeriodApiFlowTests | реализовано |
| FR-11 | Закрытие периода запрещает изменения | M | PeriodService.close, ScoringService (снимок) | ТК-12; PeriodApiFlowTests, AchievementFlowTests, AchievementWorkflowServiceTest | реализовано; переоткрытие — только директор с основанием |
| FR-12 | Кабинет: данные, период, показатели, статус | M | frontend HomePage, MyIndicatorsPage; report/ScoresController | AchievementFlowTests (`/api/scores/my`) | реализовано |
| FR-13 | Сумма баллов за период | M | report/ReportService, `/api/scores/my` | ТК-03; AchievementFlowTests, ScoringServiceTest | реализовано: утверждённые и на проверке отдельно |
| FR-14 | История прошлых периодов | C | PeriodFilter в кабинете, `/api/scores/my?periodId=` | AchievementFlowTests | частично: баллы любого периода; отдельной истории записей (T-57, T-58) нет |
| FR-15 | Добавление, правка, удаление записей в открытом периоде | M | achievement/AchievementService, AchievementController, frontend AchievementFormPage | ТК-04, ТК-07; AchievementFlowTests, AchievementReturnFlowTests | реализовано |
| FR-16 | Проверка полей до сохранения, ошибка у поля | M | ApiExceptionHandler, FieldValidationException, валидация запросов | ТК-06; ApiExceptionHandlerTest, UserServiceTest, AchievementWorkflowServiceTest | реализовано |
| FR-17 | Подтверждающий файл или ссылка | M | achievement/Evidence, `/evidence` | ТК-06; AchievementFlowTests | частично: только ссылки и реквизиты, загрузки файлов нет (T-54 – T-56) |
| FR-18 | Автоматический расчёт балла | M | scoring/ScoringService, ShareCalculator, ScoringEventListener | ТК-01, ТК-02; ShareCalculatorTest, ScoringServiceTest | реализовано в изменённом по ТЗ виде: начисление после утверждения директором, с долями соавторов |
| FR-19 | Ограничение суммы максимальным баллом | M | ScoringService | ТК-03; ScoringServiceTest | реализовано |
| FR-20 | Пересчёт открытых периодов при изменении коэффициента | S | — | — | не реализовано (T-94): новая редакция действует для новых записей, утверждённые не меняются |
| FR-21 | Отчёт преподавателя за период | M | `/api/scores/my`, frontend ReportsPage | — | частично: баллы по показателям на экране; документа отчёта нет |
| FR-22 | Отправка отчёта за период | M | — | — | не реализовано (T-64, T-65) |
| FR-23 | Экспорт отчётов в PDF и Excel | S | frontend ReportsPage (только заглушки) | ТК-16 не выполнялся | не реализовано (T-70 – T-72) |
| FR-24 | Результаты всех преподавателей, рейтинг | M | `/api/scores/users/{id}` | AchievementFlowTests | частично: баллы конкретного сотрудника; сводного рейтинга нет (T-68, T-69) |
| FR-25 | Список не заполнивших обязательные показатели | M | — | — | не реализовано (T-73, T-74) |
| FR-26 | Дашборд | C | frontend DirectorDashboard (только заглушки) | ТК-15 не выполнялся | не реализовано (T-77 – T-79) |
| FR-27 | Приём или возврат отчёта с комментарием | S | — | — | не реализовано (T-75, T-76); возврат с комментарием есть на уровне отдельного достижения |

## Нефункциональные требования

| ID | Требование (кратко) | Компонент / средство | Испытание | Статус и результат |
|---|---|---|---|---|
| NFR-01 | 95 % запросов ≤ 500 мс при 50 пользователях | Prometheus, `monitoring/scenario.py` | нагрузочный тест JMeter не проводился | частично: при учебной нагрузке (1 поток, 5–9 операций/с) p95 = 0,027 – 0,056 с; при 50 пользователях не проверено |
| NFR-02 | PDF ≤ 5 с, Excel ≤ 15 с | — | — | не применимо: отчётов нет (FR-23) |
| NFR-03 | Сохранение атомарно | @Transactional сервисов, блокировки строк | ScoringConcurrencyTests, PeriodConcurrencyTests | реализовано; автотест с имитацией сбоя БД не писался |
| NFR-04 | Ежедневные копии, восстановление ≤ 30 мин | — | — | не реализовано (T-96) |
| NFR-05 | BCrypt, пароль ≥ 8 символов | PasswordPolicy, PasswordEncoder | ТК-17; PasswordPolicyTest, UserServiceTest | реализовано |
| NFR-06 | Проверка роли, 403 к чужим данным | SecurityConfig, AchievementAccess | ТК-10; UserControllerTest, AchievementFlowTests (403 к чужим баллам) | реализовано |
| NFR-07 | Сессия 8 ч, блокировка после 5 попыток на 15 мин | LoginThrottle | LoginThrottleTest, ProxyLoginThrottleTest | частично: блокировка реализована; сессия по умолчанию 30 мин, а не 8 ч |
| NFR-08 | Файлы недоступны без авторизации | — | — | не применимо: загрузки файлов нет |
| NFR-09 | Восстановление после перезапуска ≤ 2 мин | `restart: unless-stopped`, healthcheck | INC-01, INC-02 (docs/INCIDENTS.md), запуск 08.12.2026 | реализовано: бэкенд готов за 6 с после старта, стек — за 47 с |
| NFR-10 | Запись за ≤ 2 мин и ≤ 3 перехода | frontend | юзабилити-тест не проводился | не проверено |
| NFR-11 | Браузеры и ширина от 1280 px | frontend | ручное тестирование не проводилось | не проверено |
| NFR-12 | Контраст и формы по WCAG 2.1 AA | frontend | проверка не проводилась | не проверено |
| NFR-13 | Покрытие модуля расчёта ≥ 80 %, CI запрещает слияние | JaCoCo, `.github/workflows/ci.yml`, docs/QUALITY.md | отчёт JaCoCo, Quality Gate | частично: scoring 100 %, CI и Quality Gate работают; запрет слияния при красной проверке включается настройкой защиты веток (обязательные проверки не отмечены) |
| NFR-14 | Схема только миграциями Flyway, слои кода | Flyway V100 – V900, Spring Modulith | ModularityTest, ревью | реализовано |
| NFR-15 | `docker compose up` ≤ 10 минут по инструкции | docker-compose.yml, docs/DEPLOY.md | 08.12.2026: стек из собранных артефактов поднят за 47 с; проверка участником, не разворачивавшим проект (Харламова Е. Р.) | частично: полный `up --build` новым участником — строка проверки в docs/DEPLOY.md, раздел 9, ожидает заполнения |
| NFR-16 | Ошибки и входы в журнал с временем и id пользователя, хранение 30 дней | RequestLoggingFilter, ActiveUserFilter | RequestLoggingFilterTest, журналы INC-02 | частично: журнал с номером запроса и id пользователя есть; срок хранения 30 дней не настроен |
| NFR-17 | NFR-01 на объёме 5 лет, 200 преподавателей, 50 показателей | — | — | не проверено (T-95) |

## Сводка

| Вид | Всего | Реализовано | Частично | Не реализовано / не проверено |
|---|---|---|---|---|
| Функциональные | 27 | 15 | 5 | 7 |
| Нефункциональные | 17 | 5 | 5 | 7 (из них 2 не применимы без отчётов и файлов) |

Реализованы все требования ядра MVP по авторизации, пользователям, показателям, периодам, вводу данных и расчёту баллов (FR-01 – FR-19, кроме FR-09). Не реализован блок отчётности и аналитики (FR-21 – FR-27) — он перенесён в следующие MINOR-версии, задачи остаются в backlog «Сфера.Задачи» (эпики E8, E9).
