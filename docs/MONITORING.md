# Мониторинг и диагностика

## Критичные сценарии

| Сценарий | Компоненты | Ресурсы и зависимости | Штатно | Нарушение |
|---|---|---|---|---|
| С1. Достижение от черновика до баллов: создание → подтверждение → отправка → проверка РОП → утверждение директором → «Мои баллы» | nginx → backend: `AchievementController`, `AchievementWorkflowService`, `ScoringEventListener`, `ScoringService` → PostgreSQL | таблицы `ach_*`, `scr_*`, пул соединений Hikari (10) | каждый шаг < 0,3 с, без 5xx, после утверждения появляются начисления | 5xx, ответ дольше 1 с, утверждено без начислений |
| С2. Вход в систему | nginx → backend: `AuthController`, Spring Security, `ActiveUserFilter` → PostgreSQL | `usr_user`, сессия в памяти бэкенда | 200 за < 0,5 с | 5xx, 429 из-за ограничения попыток у многих пользователей сразу |

## Показатели

| Показатель | Назначение | Единица | Источник | Нарушение |
|---|---|---|---|---|
| Доступность бэкенда `up{job="center-metrics"}` | работает ли процесс и отвечает ли | 0/1 | Prometheus, опрос `/api/prometheus` | 0 дольше 1 минуты |
| Доля ошибок 5xx в API | качество обработки запросов | % | `http_server_requests_seconds_count{status=~"5.."}` | > 5 % за 5 минут |
| Время ответа API, 95-й процентиль | скорость для пользователя | с | `http_server_requests_seconds_bucket` | > 1 с в течение 5 минут |
| Соединения с базой: активные, ожидающие, таймауты | доступность и загрузка PostgreSQL | шт. | `hikaricp_connections_active`, `_pending`, `_timeout_total` | хотя бы один таймаут за 2 минуты |
| Решения по достижениям | функциональный: идёт ли согласование | шт./мин | `kpi_achievement_decisions_total{action}` | 0 в рабочее время при открытом периоде (смотрим вручную) |

## Журнал событий

Формат строки (`application.yml`, `logging.pattern.console`):

```
время уровень [номер запроса] [user:id] компонент : сообщение
```

- Номер запроса создаёт `RequestLoggingFilter` (или берёт безопасный `X-Request-Id`), он же в заголовке ответа и в теле ошибки 500.
- `ru.fa.kpi.http` — одна строка на запрос к API: метод, адрес, код, время. 2xx — INFO, 4xx — WARN, 5xx — ERROR.
- `AchievementWorkflowService` — каждое решение маршрута: id достижения, действие, новый статус, показатель, период, кто проверяет, id автора решения.
- `ScoringEventListener` — начисления, отмены, снимок итогов периода.
- Не пишем: пароли, cookie, тела и параметры запросов, логины, ФИО, названия работ и комментарии. Пользователь — только внутренний id.
- В профиле `dev` уровень `ru.fa.kpi` — DEBUG, на стенде — INFO. JSON для сборщика журналов: `LOGGING_STRUCTURED_FORMAT_CONSOLE=ecs`.

Пример штатной работы (01.12.2026):

```
15:38:46.290 INFO [c444fb8b-5d5e] [user:8]  AchievementWorkflowService : Достижение 113: решение SUBMITTED, новый статус ON_REVIEW (показатель 3, период 3, проверяет ROP, автор решения 8)
15:38:46.299 INFO [c444fb8b-5d5e] [user:8]  ru.fa.kpi.http             : POST /api/achievements/113/submit -> 200 за 19 мс
15:38:46.331 INFO [7d5dad8c-25e8] [user:10] ScoringEventListener       : Начисление по достижению 113 (редакция 1): долей сотрудников 1, период 3
15:38:46.336 INFO [7d5dad8c-25e8] [user:10] ru.fa.kpi.http             : POST /api/achievements/113/approve -> 200 за 18 мс
```

## Схема

```mermaid
flowchart LR
    U[Браузер] --> N[nginx<br/>frontend]
    N -->|/api| B[backend<br/>Spring Boot]
    B --> D[(PostgreSQL)]
    B -->|stdout: журнал| L[docker compose logs]
    B -->|/api/prometheus<br/>Micrometer| P[Prometheus<br/>хранение 30 дней,<br/>правила alerts.yml]
    N -. /api/prometheus → 404 .-> X[снаружи закрыто]
    P --> G[Grafana<br/>панель center-metrics]
    P -->|предупреждения| A[/alerts в Prometheus/]
    A --> K[Калинкин И. — DevOps<br/>Готовец В. — backend]
    G --> K
    L --> K
```

Запуск: `docker compose -f docker-compose.yml -f docker-compose.monitoring.yml up -d`.
Prometheus — `http://localhost:9090`, Grafana — `http://localhost:3000` (порты только на 127.0.0.1, на стенде — через SSH-туннель).

## Предупреждения

| Предупреждение | Условие | Период | Критичность | Кто и что делает |
|---|---|---|---|---|
| `BackendDown` | `up == 0` | 1 мин | critical | Калинкин И.: `docker compose ps`, журнал бэкенда, перезапуск, инцидент в Сфера.Задачи |
| `DatabaseConnectionsFailing` | рост `hikaricp_connections_timeout_total` за 2 мин | сразу | critical | Калинкин И.: состояние контейнера `db`, диск, пароль (docs/DEPLOY.md, раздел 8) |
| `HighErrorRate` | доля 5xx > 5 % за 5 мин | 2 мин | warning | Готовец В.: `requestId` из ответа → записи журнала → дефект |
| `SlowRequests` | p95 > 1 с за 5 мин | 5 мин | warning | Калинкин И.: ожидающие соединения, процессор; Готовец В.: медленный `uri` |

## Показатель уровня обслуживания

- **SLI**: доля операций сценария С1 (запросы `POST /api/achievements…` и `GET /api/scores/my`), завершённых без 5xx и быстрее 1 секунды.
- **Расчёт**: `sum(increase(http_server_requests_seconds_bucket{uri=~"/api/(achievements|scores).*", status!~"5..", le="1.0"}[28d])) / sum(increase(http_server_requests_seconds_count{uri=~"/api/(achievements|scores).*"}[28d]))`, на клиенте — по CSV `monitoring/scenario.py`.
- **SLO**: 99,5 % за скользящие 28 дней. Бюджет ошибок — 0,5 % операций.

## Учебная нагрузка

```bash
python3 monitoring/scenario.py --base http://localhost:8080 --admin-password <пароль> [--admin-new-password <новый>] --minutes 10
```

Только для локальной или учебной среды: создаёт тестовых пользователей, показатель и период.
