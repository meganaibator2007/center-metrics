# Развёртывание и эксплуатация

Инструкция для нового рабочего места или стенда. Система — три контейнера Docker:
`frontend` (nginx отдаёт клиент React и пересылает `/api`) → `backend` (Spring Boot) → `db` (PostgreSQL 16).

## 1. Что нужно установить

| Компонент | Версия | Зачем | Проверка |
|---|---|---|---|
| Git | любая | получить код | `git --version` |
| Docker Engine или Docker Desktop с Compose v2 | Docker 24+, Compose 2.20+ | собрать и запустить все три контейнера | `docker compose version` |
| Свободные порты | 80 (сайт); для режима разработки ещё 5432 и 8080 | доступ к сайту, базе и API | `docker ps`, `lsof -i :80` |

JDK, Maven и Node.js для запуска в Docker не нужны: сборка идёт внутри образов.
Для разработки без Docker — JDK 25 и Node.js 24 (см. README).

## 2. Получить код

```bash
git clone https://github.com/meganaibator2007/center-metrics.git
cd center-metrics
git checkout main        # выпущенная версия; dev — текущая разработка
```

## 3. Настроить конфигурацию

Все параметры, которые зависят от среды, задаются в файле `.env` в корне проекта. В репозитории лежит только
пример без настоящих паролей — `.env.example`; сам `.env` в `.gitignore` и в git не попадает.

```bash
cp .env.example .env
# откройте .env и задайте свои пароли
```

| Переменная | Где используется | Пример | Секрет |
|---|---|---|---|
| `DB_NAME` | имя базы в контейнере `db` | `center_metrics_db` | нет |
| `DB_USER` | пользователь базы | `center_metrics` | нет |
| `DB_PASSWORD` | пароль базы. **Читается PostgreSQL только при первом создании тома** | — | да |
| `DB_PORT` | порт базы наружу, только в режиме разработки | `5432` | нет |
| `WEB_PORT` | порт сайта на сервере | `80` | нет |
| `APP_PORT` | порт API наружу, только в режиме разработки | `8080` | нет |
| `ADMIN_LOGIN` | логин первого администратора | `admin` | нет |
| `ADMIN_PASSWORD` | пароль первого администратора; простой пароль система попросит сменить при входе | — | да |

Внутри контейнеров бэкенд получает настройки переменными окружения (`SPRING_DATASOURCE_*`, `APP_STORAGE_DIR`,
`ADMIN_*`) из `docker-compose.yml`. В исходном коде и в `application.yml` паролей нет: там только ссылки на переменные.
Единственное значение по умолчанию — `center_metrics` для локальной базы разработчика в `application-dev.yml`;
на стенде профиль `dev` не включается.

## 4. Запустить

Стенд (как на защите): только сайт на порту `WEB_PORT`, база и API наружу не открыты.

```bash
docker compose -f docker-compose.yml up -d --build
```

Режим разработки: дополнительно открыты база (`DB_PORT`) и API (`APP_PORT`), профиль `dev`.

```bash
docker compose up -d --build
```

Первый запуск занимает 3–7 минут: скачиваются образы и зависимости Maven и npm.

## 5. Проверить, что система работает

```bash
docker compose ps                                   # у всех трёх контейнеров статус healthy / running
curl http://localhost/api/health                    # {"status":"UP"}
curl http://localhost/api/info                      # версия выпуска, например "version":"1.0.0"
```

Откройте `http://localhost` (или `http://<адрес-стенда>:<WEB_PORT>`) и войдите под `ADMIN_LOGIN` / `ADMIN_PASSWORD`.

## 6. Остановить и обновить

```bash
docker compose stop                 # остановить, данные сохраняются
docker compose start                # запустить снова
docker compose down                 # удалить контейнеры, тома с базой и файлами остаются
docker compose down -v              # удалить ВСЁ, включая базу и загруженные файлы — только для тестовой среды
```

Обновление до новой версии:

```bash
git fetch --tags && git checkout v1.0.0            # нужный выпуск
docker compose -f docker-compose.yml up -d --build  # миграции Flyway применятся при старте бэкенда сами
curl http://localhost/api/info                      # убедиться, что стоит нужная версия
```

## 7. Журналы и мониторинг

```bash
docker compose logs -f backend                       # журнал сервера
docker compose logs backend | grep <requestId>       # все записи одного запроса (номер — в заголовке X-Request-Id и в ошибке 500)
docker compose logs --since 10m db                   # журнал базы за 10 минут
docker compose -f docker-compose.yml -f docker-compose.monitoring.yml up -d   # Prometheus и Grafana
```

Показатели, предупреждения и действия по ним — docs/MONITORING.md.

## 8. Неполадки

| Признак | Причина | Что сделать |
|---|---|---|
| Сайт открывается, но вход и данные не работают; `docker compose ps` — backend `restarting`; в журнале `FATAL: password authentication failed for user` | Поменяли `DB_PASSWORD` в `.env` после первого запуска. PostgreSQL берёт пароль только при создании тома и продолжает ждать старый | Вернуть в `.env` прежний пароль **или** сменить пароль в самой базе: `docker compose exec db psql -U "$DB_USER" -d "$DB_NAME" -c "ALTER USER \"$DB_USER\" PASSWORD '<новый пароль>';"`, затем `docker compose restart backend` (разбор — docs/INCIDENTS.md, INC-01) |
| `port is already allocated` | порт 80, 5432 или 8080 занят | поменять `WEB_PORT`, `DB_PORT` или `APP_PORT` в `.env` |
| `container name ... is already in use` | запущена другая копия проекта | `docker compose down` в папке той копии |
| backend не стартует, в журнале ошибка Flyway `Validate failed` | база от другой версии схемы | на тестовой среде: `docker compose down -v` и запуск заново; на стенде — к разработчикам, базу не удалять |
| `/api/health` отвечает `DOWN` или 503 | бэкенд не видит базу | `docker compose ps db`, `docker compose logs db`; после восстановления базы бэкенд подключится сам |

## 9. Проверка инструкции

Инструкцию проверяет участник команды, который раньше не разворачивал проект, на своём компьютере, без подсказок автора.
Замечания вносятся в эту инструкцию отдельным коммитом.

| Дата | Кто проверял | Окружение | Результат | Замечания |
|---|---|---|---|---|
| | | | | |

Проверка при подготовке выпуска 1.0.0 (не заменяет проверку новым участником): 08.12.2026, Linux, Docker 29.10 — стек из
`docker-compose.yml` поднят за 47 с, все контейнеры `healthy`, `/api/info` = 1.0.0, основной сценарий прошёл 89 раз без
ошибок (docs/TEST_REPORT.md, раздел 4). Образы собирались из готовых артефактов той же версии, сборка из исходников не проверялась.
