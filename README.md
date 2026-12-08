# center-metrics
Система учёта показателей эффективности сотрудников: достижения, баллы, цели РОП, согласование и отчётность

Текущая версия — **1.0.0** ([что вошло и чего ещё нет](CHANGELOG.md)).

## Документы

- [Архитектура](docs/ARCHITECTURE.md): три контейнера, пакеты, кто от кого зависит, миграции, мапперы
- [Контракт API](docs/api.md): список адресов. Поля запросов и ответов — в [openapi.yaml](app/src/main/resources/static/openapi.yaml)
- [База данных](docs/DATABASE.md): таблицы, ограничения, индексы
- [Развёртывание и эксплуатация](docs/DEPLOY.md): установка, `.env`, запуск, остановка, обновление, неполадки
- [Версии и выпуски](docs/RELEASES.md) и [список изменений](CHANGELOG.md)
- [Инциденты](docs/INCIDENTS.md): порядок обработки и разборы
- [Мониторинг](docs/MONITORING.md): показатели, журнал, Prometheus и Grafana, предупреждения, SLI/SLO
- [Качество кода](docs/QUALITY.md): показатели, статический анализ PMD, исходная оценка, Quality Gate
- [Руководство оператора](docs/USER_GUIDE.md): работа сотрудника, РОП, директора и администратора
- [Матрица прослеживаемости](docs/TRACEABILITY.md), [протокол испытаний](docs/TEST_REPORT.md), [комплект документации](docs/DOCUMENTATION.md)

## Как устроено

Три контейнера: `frontend` (nginx раздаёт React и пересылает `/api`) → `backend` (Spring Boot) → `db` (PostgreSQL 16). Подробнее — в [архитектуре](docs/ARCHITECTURE.md#docker).

## Запуск в Docker (как на защите)

Нужен только Docker. Java, Maven и Node.js ставить не надо: всё собирается внутри контейнеров.

```bash
cp .env.example .env        # задайте свои пароли вместо change-me-…
docker compose -f docker-compose.yml up -d --build
```

Через пару минут сайт откроется на http://localhost (порт меняется в `.env`: `WEB_PORT`). Остановить: `docker compose down`, удалить и данные: `docker compose down -v`.

Без `-f docker-compose.yml` подключится `docker-compose.override.yml`: откроются порты базы (5432) и бэкенда (8080) и включится профиль `dev`.

## Что нужно для бэкенда

- JDK 25
- PostgreSQL 16 для запуска, Docker для тестов с базой

Maven ставить не нужно: проект собирается через `./mvnw`, нужная версия скачается сама.

## Сборка и тесты

```bash
./mvnw verify
```

В Windows (cmd, PowerShell) вместо `./mvnw` — `mvnw.cmd`.

`verify` также запускает статический анализ PMD: критические нарушения останавливают сборку. Показатели качества и Quality Gate — как в CI:

```bash
./mvnw -pl app -DskipTests pmd:pmd -Dquality.ruleset=metrics
python3 scripts/quality_metrics.py --json app/target/quality.json
python3 scripts/quality_gate.py app/target/quality.json config/quality/baseline.json
```

Тесты `*FlowTests`, `*ConcurrencyTests` и `KpiApplicationTests` поднимают PostgreSQL в Docker через Testcontainers. Если Docker не запущен, они пропускаются, остальные проходят; в CI Docker есть, поэтому там они выполняются всегда.

## Запуск

Локально с профилем `dev`: база `center_metrics` на `localhost:5432`, пользователь и пароль `center_metrics`.

```bash
./mvnw -pl app spring-boot:run -Dspring-boot.run.profiles=dev
```

Другие параметры базы задаются переменными `DB_URL`, `DB_USER`, `DB_PASSWORD`, папка для файлов — `APP_STORAGE_DIR` (по умолчанию `./uploads`).

| Адрес | Что там |
|---|---|
| http://localhost:8080/api/health | проверка сервера |
| http://localhost:8080/swagger-ui.html | Swagger UI: весь контракт API и то, что уже реализовано |
