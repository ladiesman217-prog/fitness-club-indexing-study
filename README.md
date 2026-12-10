# FORMA Fitness Club

Учебное клиент-серверное приложение для демонстрации управления фитнес-клубом: клиенты, абонементы, тренеры и записи на персональные занятия.

## Возможности

- просмотр и поиск клиентов по имени, email и телефону;
- фильтрация клиентов по статусу;
- регистрация клиентов с планами `START`, `PREMIUM`, `ROYAL`;
- смена статуса абонемента и удаление клиента;
- каталог тренеров и бронирование будущего занятия;
- сводные показатели клуба и расписание;
- REST API и браузерный интерфейс на русском языке.

## Технологии и структура

- Java 17, стандартный `HttpServer`, JDBC;
- PostgreSQL и PostgreSQL JDBC Driver;
- HTML, CSS, JavaScript;
- Maven для сборки.

```text
src/main/java/org/example/     Java API, запуск и JDBC
src/main/resources/            UI ресурсы и schema.sql
database/                      создание базы
docs/TECHNICAL_DOCUMENTATION.md Архитектура, установка, безопасность, защита
docs/openapi.yaml               Полная OpenAPI 3.0.3 спецификация
scripts/test-integration.ps1    Интеграционные проверки REST API
reports/technical/              CSV результаты проверок
```

Фактическая реализация — небольшое приложение без Spring Boot и без отдельных Service/Repository слоёв: HTTP маршруты, прикладная логика и JDBC сейчас сосредоточены в `Server.java`. Архитектура и ограничение отражены в технической документации.

## Требования

- JDK 17 или новее;
- PostgreSQL 18 (допускается совместимая версия);
- IntelliJ IDEA с поддержкой Maven или установленный Maven.

## Установка и запуск

1. Создай базу данных `fitness_club` в PostgreSQL. Можно выполнить `database/create_database.sql` через Query Tool базы `postgres`.
2. Открой эту папку как Maven-проект в IntelliJ IDEA и дождись загрузки зависимостей.
3. В **Run → Edit Configurations → Server → Environment variables** задай локальные значения:

   ```text
   FITNESS_DB_URL=jdbc:postgresql://localhost:5432/fitness_club
   FITNESS_DB_USER=postgres
   FITNESS_DB_PASSWORD=<пароль PostgreSQL>
   FITNESS_PORT=5000
   ```

   Не записывай пароль в исходный код, README или Git. `.env.example` — шаблон с пустым значением; реальные `.env` игнорируются.

4. Запусти `org.example.Server` или `org.example.Main`.
5. Открой [http://localhost:5000](http://localhost:5000).

При запуске приложение создаёт таблицы `members`, `trainers`, `bookings` и добавляет демонстрационные записи, если соответствующие таблицы пусты. Оно не удаляет существующие данные.

Для локального запуска вне IDEA можно после Maven package задать те же переменные среды и выполнить:

```text
java -jar target/fitness-club-management-system-1.0.0-shaded.jar
```

## REST API

Полная документация методов, параметров, форм запросов, схем ответов и кодов ошибок находится в [`docs/openapi.yaml`](docs/openapi.yaml). Её можно просмотреть Swagger Editor-ом, загрузив YAML.

| Метод | Путь | Назначение |
|---|---|---|
| GET | `/api/dashboard` | Сводные показатели клуба |
| GET | `/api/members?q=&status=ALL` | Поиск и фильтр клиентов |
| POST | `/api/members` | Добавить клиента |
| POST | `/api/members/{id}/status` | Переключить статус клиента |
| DELETE | `/api/members/{id}` | Удалить клиента |
| GET | `/api/trainers` | Список тренеров |
| GET | `/api/bookings` | Ближайшие занятия |
| POST | `/api/bookings` | Создать запись на занятие |

Формы POST передаются как `application/x-www-form-urlencoded`; API отвечает JSON. Ошибки валидации — `400`, существующий email — `409`, отсутствующий клиент — `404`.

## Интеграционные проверки

При работающем сервере выполни в PowerShell:

```powershell
powershell -ExecutionPolicy Bypass -File scripts/test-integration.ps1
```

Сценарии проверяют основные чтения, поиск, создание и сохранение клиента, дубликат email, неверный план/email, некорректное бронирование, отсутствие клиента и очистку временной строки. Результаты записываются в `reports/technical/integration-results.csv`. См. [техническую документацию](docs/TECHNICAL_DOCUMENTATION.md).

## Безопасность

Приложение читает секрет БД из переменных окружения; SQL с пользовательскими параметрами использует PreparedStatement. Сервер привязан к loopback `127.0.0.1`. В учебном прототипе нет аутентификации и авторизации пользователей, CSRF-защиты, HTTPS, ограничения частоты запросов или отдельной роли БД с минимальными правами. Не выставляй сервер в интернет и не храни в нём реальные клиентские данные.

`.gitignore` исключает `.env`, `target/`, `.idea/` и временные материалы. До каждого коммита проверь `git status --short` и поиск секретов; не добавляй дампы БД и персональные данные.

## Демонстрация

Схема потоков, план показа сайта и таблиц, результаты проверок и три решённые технические проблемы описаны в [`docs/TECHNICAL_DOCUMENTATION.md`](docs/TECHNICAL_DOCUMENTATION.md).
