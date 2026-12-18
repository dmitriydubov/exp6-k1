# Эксплуатация `subscription-billing`

Сводка конфигурации, таблиц реляционного хранилища и событий транзакционного аудита. Описание предметной модели и HTTP API приведено в [`README.md`](../README.md).

## Свойства конфигурации (`application.properties`)

| Свойство | Значение по умолчанию | Назначение |
|---|---|---|
| `spring.application.name` | `subscription-billing` | Имя сервиса в контексте Spring Boot |
| `spring.datasource.url` | `jdbc:h2:mem:billing;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1` | Встроенная БД H2 в режиме совместимости с PostgreSQL |
| `spring.datasource.driver-class-name` | `org.h2.Driver` | JDBC-драйвер хранилища |
| `spring.sql.init.mode` | `never` | Скрипты инициализации отключены: схему создают миграции Flyway из `classpath:db/migration` |
| `billing.gateway.base-url` | `http://localhost:8099` | Адрес платёжного шлюза |
| `billing.gateway.connect-timeout` | `PT1S` | Таймаут соединения со шлюзом |
| `billing.gateway.read-timeout` | `PT2S` | Таймаут ответа шлюза |
| `billing.gateway.max-attempts` | `3` | Вызовов шлюза на одно списание или возврат: первый и повторы после временной ошибки |
| `billing.gateway.initial-backoff` | `PT0.2S` | Пауза перед вторым вызовом; каждая следующая вдвое больше |
| `billing.gateway.currency` | `USD` | Валюта списаний |
| `billing.gateway.webhook-secret` | `${BILLING_GATEWAY_WEBHOOK_SECRET:local-dev-secret}` | Ключ HMAC-SHA256 подписи вебхуков шлюза |
| `billing.gateway.signature-tolerance` | `PT5M` | Допустимое расхождение времени подписи вебхука и часов сервиса |
| `billing.payments.stuck-after` | `PT15M` | Платёж или возврат `PENDING` старше этого проверяет сверка; значение больше длительности цепочки вызовов шлюза (с умолчаниями до 9,6 с) |
| `billing.payments.reconcile-interval` | `PT1M` | Период фоновой сверки; первый прогон — через интервал после старта |
| `billing.outbox.publish-interval` | `PT1S` | Период фоновой публикации событий outbox |

## Переменные окружения

| Переменная | Свойство | Назначение |
|---|---|---|
| `BILLING_GATEWAY_WEBHOOK_SECRET` | `billing.gateway.webhook-secret` | Секрет подписи вебхуков шлюза; в эксплуатации обязателен, умолчание `local-dev-secret` — только для локального запуска. Значение и заголовок подписи не пишутся в логи, ответы, аудит и outbox |

## Реляционная схема (`src/main/resources/db/migration`)

Схему создают версионные миграции Flyway (версия — из BOM Spring Boot, стартер `spring-boot-starter-flyway`) при старте
контекста: `V1__baseline.sql` — исходная схема сервиса, `V2__payments.sql` — платежи, возвраты, outbox и события вебхука.
Применённые версии записаны в `flyway_schema_history`. Миграции не правятся после выкладки: изменение схемы — новая версия.

| Таблица | Ключи и ограничения | Назначение |
|---|---|---|
| `plans` | `PRIMARY KEY (code)` | Каталог тарифных планов (`MONTHLY` / `ANNUAL`, базовая ставка за место, квота за место, ставка перерасхода) |
| `accounts` | `PRIMARY KEY (id)`, `UNIQUE (external_ref)` | Организации-клиенты и их статус (`ACTIVE`, `SUSPENDED`) |
| `subscriptions` | `PRIMARY KEY (id)`, `FOREIGN KEY (account_id, plan_code)`, поле `version` | Подписки, границы текущего периода `[period_start, period_end)` и версия оптимистической блокировки |
| `usage_records` | `PRIMARY KEY (id)`, `UNIQUE (subscription_id, idempotency_key)` | События потребления ресурсов с защитой от дублей |
| `invoices` | `PRIMARY KEY (id)`, `FOREIGN KEY (subscription_id, account_id)` | Выставленные счета (`RECURRING`, `OVERAGE`) и их статус (`OPEN`, `PAID`, `VOID`) |
| `invoice_lines` | `PRIMARY KEY (id)`, `FOREIGN KEY (invoice_id) ON DELETE CASCADE` | Строки счёта в порядке `line_order` |
| `audit_events` | `PRIMARY KEY (id)`, `UNIQUE (seq)` | Журнал доменных событий, записываемый в одной транзакции с изменением состояния |
| `payments` | `PRIMARY KEY (id)`, `UNIQUE (seq)`, `UNIQUE (invoice_id, idempotency_key)`, `FOREIGN KEY (invoice_id, account_id)`, индекс `(status, created_at)` | Платежи счетов через шлюз: сумма, возвращённая сумма, статус (`PENDING`, `SUCCEEDED`, `FAILED`, `PARTIALLY_REFUNDED`, `REFUNDED`), `charge_id`, причина отказа, число вызовов |
| `refunds` | `PRIMARY KEY (id)`, `UNIQUE (seq)`, `UNIQUE (payment_id, idempotency_key)`, `FOREIGN KEY (payment_id)`, индекс `(status, created_at)` | Возвраты платежей: сумма, статус (`PENDING`, `SUCCEEDED`, `FAILED`), `gateway_refund_id`, причина отказа |
| `outbox_events` | `PRIMARY KEY (id)`, `UNIQUE (seq)`, индекс `(published_at, seq)` | События для других сервисов: `aggregate_type`, `aggregate_id`, `event_type`, JSON `payload`, `created_at`, `published_at` (`NULL` до публикации) |
| `payment_gateway_events` | `PRIMARY KEY (event_id)` | Принятые вебхуки шлюза: тип, `merchant_reference`, `charge_id`, `occurred_at`, `received_at`; ключ отсекает повторную доставку |

## События outbox

Событие пишется в транзакции изменения состояния. Фоновая задача раз в `billing.outbox.publish-interval` берёт до 100
неопубликованных событий в порядке `seq`, передаёт каждое адаптеру публикации (запись в лог сервиса: `id`, `seq`,
`eventType`, `aggregateType`, `aggregateId`, `payload`) и ставит `published_at`. Сбой публикации останавливает партию на
этом событии, следующий запуск начинает с него. Доставка — «хотя бы один раз»; публикация и сверка рассчитаны на один
экземпляр сервиса.

| `event_type` | `aggregate_type`, `aggregate_id` | `payload` | Когда записывается |
|---|---|---|---|
| `INVOICE_PAID` | `INVOICE`, `id` счёта | `{"invoiceId", "accountId", "subscriptionId", "paymentId", "amount", "paidAt"}` | Платёж шлюза `SUCCEEDED`: ответ на списание, вебхук `charge.succeeded` или сверка |
| `PAYMENT_FAILED` | `PAYMENT`, `id` платежа | `{"paymentId", "invoiceId", "reason"}` | Платёж `FAILED`: отказ шлюза, вебхук `charge.declined`, сверка (`DECLINED`, `NOT_CHARGED`) |
| `PAYMENT_REFUNDED` | `PAYMENT`, `id` платежа | `{"paymentId", "refundId", "amount", "refundedTotal"}` | Возврат `SUCCEEDED` |

Деньги в `payload` — строки с двумя знаками, `paidAt` — момент ISO-8601 в UTC.

## События аудита

| `entity_type` | `event_type` | Когда записывается |
|---|---|---|
| `ACCOUNT` | `ACCOUNT_CREATED` | Создание организации |
| `ACCOUNT` | `ACCOUNT_SUSPENDED` | Перевод активной организации в `SUSPENDED` |
| `ACCOUNT` | `ACCOUNT_ACTIVATED` | Возврат приостановленной организации в `ACTIVE` |
| `SUBSCRIPTION` | `SUBSCRIPTION_CREATED` | Оформление новой подписки |
| `SUBSCRIPTION` | `SUBSCRIPTION_PAUSED` | Приостановка активной подписки |
| `SUBSCRIPTION` | `SUBSCRIPTION_RESUMED` | Возобновление приостановленной подписки |
| `SUBSCRIPTION` | `SUBSCRIPTION_CANCELED` | Отмена подписки |
| `SUBSCRIPTION` | `PERIOD_CLOSED` | Закрытие расчётного периода и переход к следующему |
| `INVOICE` | `INVOICE_ISSUED` | Выпуск счёта (`RECURRING` или `OVERAGE`) |
| `INVOICE` | `INVOICE_PAID` | Оплата открытого счёта: ручная (`pay`) или платежом через шлюз |
| `INVOICE` | `INVOICE_VOIDED` | Аннулирование открытого счёта |
| `PAYMENT` | `PAYMENT_SUCCEEDED` | Платёж через шлюз `SUCCEEDED`; `payload` — `invoiceId=…,amount=…,chargeId=…` |
| `PAYMENT` | `PAYMENT_REFUNDED` | Успешный возврат платежа; `payload` — `refundId=…,amount=…,refundedTotal=…` |
