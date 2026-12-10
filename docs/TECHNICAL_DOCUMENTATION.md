# FORMA Fitness Club — техническая документация

## 1. Назначение и состав

Учебная клиент-серверная система клуба: адаптивный браузерный интерфейс, HTTP/JSON API на стандартном `com.sun.net.httpserver.HttpServer`, JDBC и PostgreSQL. Это простая Java 17 программа без Spring Boot. Точка входа — `org.example.Main`, сервер — `org.example.Server`, подключение и первоначальная схема — `org.example.Database`.

### Реальная архитектура

```mermaid
flowchart LR
  B[Браузер: HTML / CSS / JavaScript] -->|HTTP GET, POST, DELETE| H[Java HttpServer / Server]
  H -->|валидация полей, PreparedStatement| J[JDBC / PostgreSQL Driver]
  J --> P[(PostgreSQL: fitness_club)]
  D[Database.initialize / schema.sql / demo seed] --> P
  H -->|статические ресурсы| B
  S[Security controls present: loopback binding, parameterized SQL,
  validation, JSON error handling, nosniff, no-store] -. controls .-> H
  L[Not implemented: authentication, authorization, CSRF token,
  rate limiting, separate least-privilege DB role] -. gap .-> H
```

В текущей версии `Server` одновременно обслуживает REST-маршруты, проверяет входные поля, формирует SQL и сериализует JSON. Отдельных `Service`/`Repository` классов нет: слойные названия из задания нельзя выдавать за уже реализованный код. Для следующего этапа можно выделить `MemberService` и `MemberRepository`, сохранив HTTP-слой тонким.

### Таблицы и связи

| Таблица | Назначение и ключевые ограничения |
|---|---|
| `members` | Клиенты; PK `id`, уникальный `email`, планы `START/PREMIUM/ROYAL`, состояния `ACTIVE/EXPIRED` |
| `trainers` | Тренеры; PK `id`, опыт неотрицательный |
| `bookings` | Персональные занятия; FK `member_id → members.id` с каскадным удалением и `trainer_id → trainers.id` с запретом удаления тренера при занятиях |

Клиент может иметь много бронирований, тренер может вести много бронирований. Внешние ключи обеспечивают ссылочную целостность. Индексы: PK, unique email, `lower(full_name)` для поиска и `session_at` для расписания.

## 2. REST API

Полная OpenAPI 3.0.3 спецификация: [`openapi.yaml`](openapi.yaml). Базовый адрес локального запуска: `http://localhost:5000`. Тела форм передаются как `application/x-www-form-urlencoded`; ответы API — JSON UTF-8.

| Метод и путь | Назначение | Ответы |
|---|---|---|
| `GET /api/dashboard` | Общее число клиентов, активных абонементов, тренеров и занятий недели | `200`, `500` |
| `GET /api/members?q=&status=ALL\|ACTIVE\|EXPIRED` | Список, поиск по имени/email/телефону и фильтр статуса | `200`, `500` |
| `POST /api/members` | `name`, `email`, `phone`, `plan` создать клиента | `201`, `400`, `409`, `500` |
| `POST /api/members/{id}/status` | Переключить `ACTIVE` / `EXPIRED` | `200`, `404`, `500` |
| `DELETE /api/members/{id}` | Удалить клиента (связанные записи удаляются FK cascade) | `200`, `404`, `500` |
| `GET /api/trainers` | Список тренеров | `200`, `500` |
| `GET /api/bookings` | До 12 ближайших записей с именами клиента и тренера | `200`, `500` |
| `POST /api/bookings` | `memberId`, `trainerId`, `sessionAt`, опционально `note` создать запись в будущем | `201`, `400`, `500` |

Формат ошибок: `{"error":"описание"}`. Дублирующий email преобразуется в HTTP `409`; валидация — `400`; неизвестный маршрут — `404`.

## 3. Тестирование

Интеграционный сценарий запускается скриптом [`scripts/test-integration.ps1`](../scripts/test-integration.ps1) при работающих PostgreSQL и Java API. Проверены 18 сценариев: положительные чтения/создание, фактическое чтение только что созданной строки через API, успешная и отклонённая запись на занятие, смена статуса, ошибки валидации/дубликата и обработка отсутствующего клиента. Скрипт создаёт уникального временного клиента и удаляет его в `finally` (тестовое бронирование удаляется каскадно).

Результаты последнего запуска хранятся в [`reports/technical/integration-results.csv`](../reports/technical/integration-results.csv). Для сдачи приложить CSV после повторного запуска тестов на демонстрационной машине. Сценарии явно проверяют границы API, а не подменяют их модульными тестами.

## 4. Установка и запуск

1. Установить JDK 17+ и PostgreSQL 18 (или совместимую версию), создать пустую базу `fitness_club`.
2. В IntelliJ открыть корень репозитория, дождаться загрузки Maven.
3. В Run Configuration `Server` задать `FITNESS_DB_URL=jdbc:postgresql://localhost:5432/fitness_club`, `FITNESS_DB_USER=postgres`, `FITNESS_DB_PASSWORD=<локальный пароль>` и `FITNESS_PORT=5000`.
4. Запустить `org.example.Server` (или `org.example.Main`) и открыть `http://localhost:5000`.
5. Проверить API: `Invoke-RestMethod http://localhost:5000/api/dashboard`.
6. Интеграционная проверка: `powershell -ExecutionPolicy Bypass -File scripts/test-integration.ps1`.

Сервер при старте применяет `schema.sql` и добавляет демонстрационные строки, если таблицы пусты. Уже существующие строки автоматически не очищаются.

## 5. Безопасность и границы применения

- JDBC credentials читаются из переменных окружения; шаблон `.env.example` оставляет пароль пустым, реальные `.env` исключены через `.gitignore`.
- SQL для параметров клиента и бронирования использует `PreparedStatement`. План/почта/обязательные поля/время проверяются перед вставкой; уникальность, CHECK и FK проверяет PostgreSQL.
- Сервер слушает только `127.0.0.1`; ответы добавляют `X-Content-Type-Options: nosniff` и `Cache-Control: no-store`; DB/internal error клиенту возвращается без stack trace.
- Приложение не реализует вход, авторизацию, CSRF-защиту, HTTPS, ограничение запросов или отдельную роль БД. Это локальный учебный прототип: его нельзя публиковать в интернет или считать пригодным для реальных клиентских данных.
- Рекомендуемые следующие шаги: Service/Repository слои, роли с минимальными правами, пользовательская аутентификация и authorization, CSRF/HTTPS для развёртывания, автоматические тесты в CI.

## 6. Git и секреты

В репозитории должен быть только шаблон `.env.example`, не заполненный `.env`, пароль, дамп базы или персональные данные. Перед сдачей выполнить `git status --short`, проверить `git ls-files`, историю `git log -p` и поиск `rg -n "FITNESS_DB_PASSWORD=|password\s*=|jdbc:postgresql://[^ ]+:[^ ]+@" -g "!*target*"`. Секреты нельзя добавлять в README, OpenAPI, исходники или коммиты. `.gitignore` игнорирует `.env*` кроме `.env.example`, `target/` и IntelliJ metadata.

Для публикации включайте только исходный код и документацию. Перед каждым коммитом проверяйте `git status --short`, список отслеживаемых файлов и историю на отсутствие паролей, дампов и персональных данных.

## 7. Краткая демонстрация и технический отчёт

1. Показать главную страницу и кабинет клуба; объяснить браузер → HTTP API → JDBC → PostgreSQL.
2. Показать `GET /api/dashboard`, затем таблицу клиентов в pgAdmin (`fitness_club → Schemas → public → Tables → members`).
3. Добавить временного клиента через форму, обновить страницу и показать сохранённую строку; удалить тестовую строку после демонстрации.
4. Показать OpenAPI-спецификацию и CSV интеграционных проверок.

Проблемы, решённые при разработке/интеграции:

1. Локальный сайт сначала не открывался, потому что не был запущен Java HTTP сервер; проверили порт, запустили конфигурацию `Server` в IntelliJ и подтвердили доступность через Chrome.
2. API не подключался к PostgreSQL из-за отсутствующей переменной `FITNESS_DB_PASSWORD`; добавили переменные среды в Run Configuration вместо хранения секрета в Java-файле.
3. В pgAdmin было трудно найти реальные таблицы и имелись старые подключения к другой версии сервера; выбрали PostgreSQL 18 и путь `fitness_club/public/Tables`, запросом проверили строки `members`.

Числа записей в демо-базе меняются после регистраций и не являются фиксированным результатом теста.
