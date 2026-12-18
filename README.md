# subscription-billing

Сервис биллинга подписок и квот потребления для корпоративных клиентов: тарифные планы, организации, жизненный цикл
подписок, идемпотентный приём событий потребления, выставление счетов и их оплата через внешний платёжный шлюз,
частичные возвраты, события для других сервисов через outbox, транзакционный аудит.

Стек: Java 21, Gradle 8.14 (`./gradlew`), Spring Boot 4.0.7, Spring JDBC (`JdbcClient`), H2 (режим PostgreSQL),
миграции Flyway, `RestClient` для платёжного шлюза, JUnit 6.

```bash
./gradlew test
./gradlew bootRun
```

Эксплуатационные параметры, схема таблиц и перечень событий аудита описаны в [`docs/operations.md`](docs/operations.md).

## Пакеты `com.example.billing`

| Пакет | Назначение | Разрешённые зависимости |
|---|---|---|
| `domain` | `Money`, `Plan`, `Account`, `Subscription`, `UsageRecord`, `Invoice`, `AuditEvent`, `SubscriptionPolicy`, `InvoiceCalculator` | нет |
| `domain` | `Payment`, `Refund`, `PaymentCalculator`, `RefundCalculator`, `OutboxEvent`, `OutboxPayloads`, `GatewayChargeEvent` | нет |
| `application` | транзакционные сервисы, порты хранилищ, валидация входа, `BillingException` | `domain` |
| `application` | платежи, возвраты, вебхук, сверка и публикация outbox: оркестраторы без транзакции, шаги записи с `@Transactional`, порты шлюза, ожидания и публикации | `domain` |
| `adapter.persistence` | SQL-репозитории на `JdbcClient` поверх схемы миграций Flyway (`db/migration`) | `application`, `domain` |
| `adapter.web` | HTTP-контроллеры, JSON-представления, маппинг ошибок | `application`, `domain` |
| `adapter.gateway` | клиент платёжного шлюза на `RestClient`, классификация ответов, пауза между повторами | `application`, `domain` |
| `adapter.scheduling` | фоновые задачи сверки и публикации outbox | `application` |
| `adapter.outbox` | публикация событий outbox в лог сервиса | `application`, `domain` |
| `config` | сборка бинов инфраструктуры (`Clock`, `IdGenerator`, репозитории) и сервисов | `adapter`, `application`, `domain` |

## Инварианты и соглашения

- Деньги хранятся в `Money` (`NUMERIC(14, 2)`), всегда два десятичных знака, округление `HALF_EVEN`. В JSON денежные поля передаются строкой `"120.50"`; значения с числом дробных знаков больше двух отвергаются.
- Время читается только через бин `Clock` (UTC). Расчётный период подписки — полуинтервал дат `[periodStart, periodEnd)` в UTC: один календарный месяц для `MONTHLY` и один год для `ANNUAL`.
- У активной организации (`AccountStatus.ACTIVE`) одновременно допускается не более одной неотменённой подписки (`ACTIVE` или `PAUSED`).
- Стоимость периода по тарифу составляет `seats × basePrice`, включённая квота периода — `seats × includedUnits`. При создании подписки в той же транзакции выпускается счёт `RECURRING` в статусе `OPEN`.
- Приём потребления идемпотентен по паре `(subscriptionId, idempotencyKey)`: первая запись возвращает `201` (`replayed: false`), повтор с теми же `metric`, `units`, `recordedAt` — `200` (`replayed: true`), повтор с другими параметрами — `409 IDEMPOTENCY_CONFLICT`.
- Закрытие периода (`close-period`) доступно для `ACTIVE`-подписки при `today >= periodEnd` (UTC): при `usedUnits > seats × includedUnits` выпускается счёт `OVERAGE`, период подписки сдвигается вперёд с проверкой оптимистической версии `version`, выпускается счёт `RECURRING` следующего периода.
- Любой отказ возвращается в формате `{"error": "<КОД>", "detail": "<подробность>"}`: `400 VALIDATION` (`detail` — имя поля или `body`), `401` неверная подпись вебхука, `404 NOT_FOUND`, `409` конфликт уникальности или версии, `422` нарушение бизнес-правила. Таймаут блокировки строки и другие временные конфликты БД дают `409 CONCURRENT_MODIFICATION` с `detail` `transaction`.
- Платёж списывает полный `total` счёта. Платёж записывается `PENDING` в своей транзакции, затем идёт вызов шлюза вне транзакции: до `billing.gateway.max-attempts` вызовов с паузой `initial-backoff × 2^(n−1)` перед `n+1`-м, повтор только после временной ошибки: любой ответ, кроме `201` с разобранным телом и `400`/`409`/`422`, а также таймаут и обрыв соединения. `201 SUCCEEDED` в одной транзакции закрывает платёж, переводит счёт в `PAID`, пишет событие outbox `INVOICE_PAID` и аудит; `DECLINED` и отказ шлюза `400`, `409`, `422` дают `FAILED` и `PAYMENT_FAILED`; `PENDING` и исчерпанные повторы оставляют платёж `PENDING`. У счёта не больше одного платежа `PENDING`; платёж идемпотентен по `(invoiceId, idempotencyKey)`, повтор отвечает `200` с `replayed: true` при любом текущем состоянии.
- Каждый шаг, который меняет счёт или решает судьбу его платежа (создание платежа, ручные `pay` и `void`, итог платежа), начинается с блокировки строки счёта; создание и итог возврата — с блокировки строки платежа. Переход из `PENDING` — условное обновление: запись, которую уже закрыл другой путь (ответ шлюза, вебхук, сверка), не меняется второй раз, и у счёта не бывает второго `INVOICE_PAID`.
- Вебхук шлюза принимается только с заголовком `Gateway-Signature: t=<секунды Unix>,v1=<HMAC-SHA256>`: подпись считается по строке `<t>.<сырое тело>` секретом `billing.gateway.webhook-secret` и сравнивается за постоянное время, `|t − now|` не больше `billing.gateway.signature-tolerance`. Подпись проверяется до разбора тела. Событие принимается один раз по `eventId`; повтор отвечает `DUPLICATE`.
- События `INVOICE_PAID`, `PAYMENT_FAILED`, `PAYMENT_REFUNDED` пишутся в таблицу `outbox_events` в транзакции изменения состояния; фоновая задача публикует их в порядке `seq` и ставит `published_at`. Доставка — «хотя бы один раз». Ручная оплата `pay` пишет только аудит.
- Возврат — часть успешного платежа: сумма успешных и ожидающих возвратов не превышает сумму платежа, иначе `422 REFUND_EXCEEDS_PAYMENT` с остатком. Успешный возврат увеличивает `refundedAmount` и переводит платёж в `PARTIALLY_REFUNDED` или `REFUNDED`; счёт остаётся `PAID`. Возврат идемпотентен по `(paymentId, idempotencyKey)` и сумме.
- Сверка раз в `billing.payments.reconcile-interval` и по `POST /api/payments/reconcile` проверяет до 100 платежей и до 100 возвратов `PENDING` старше `billing.payments.stuck-after`: один запрос статуса в шлюз на запись за прогон, ответ закрывает запись так же, как ответ на списание или возврат, `404` — `FAILED` с `NOT_CHARGED` или `NOT_REFUNDED`.

## HTTP API

| Метод и путь | Запрос | Ответ и коды отказа |
|---|---|---|
| `POST /api/plans` | `{"code", "name", "tier", "cycle", "basePrice", "includedUnits", "overageUnitPrice"}` | `201` тариф; `409 DUPLICATE_PLAN_CODE` |
| `GET /api/plans?activeOnly=false` | — | `200` список тарифов |
| `GET /api/plans/{code}` | — | `200` тариф; `404 NOT_FOUND` |
| `POST /api/plans/{code}/deactivate` | — | `200` деактивированный тариф |
| `POST /api/accounts` | `{"externalRef", "name"}` | `201` организация; `409 DUPLICATE_EXTERNAL_REF` |
| `GET /api/accounts/{accountId}` | — | `200` организация; `404 NOT_FOUND` |
| `POST /api/accounts/{accountId}/suspend` | — | `200` организация (`SUSPENDED`) |
| `POST /api/accounts/{accountId}/activate` | — | `200` организация (`ACTIVE`) |
| `GET /api/accounts/{accountId}/invoices` | — | `200` счета организации по времени выпуска |
| `POST /api/subscriptions` | `{"accountId", "planCode", "seats", "startDate"}` | `201` `{"subscription", "initialInvoice"}`; `409 ACTIVE_SUBSCRIPTION_EXISTS`; `422 ACCOUNT_SUSPENDED`, `PLAN_INACTIVE` |
| `GET /api/subscriptions/{subscriptionId}` | — | `200` подписка |
| `POST /api/subscriptions/{subscriptionId}/pause` | — | `200` подписка; `422 SUBSCRIPTION_NOT_ACTIVE` |
| `POST /api/subscriptions/{subscriptionId}/resume` | — | `200` подписка; `422 SUBSCRIPTION_NOT_PAUSED` |
| `POST /api/subscriptions/{subscriptionId}/cancel` | — | `200` подписка; `422 SUBSCRIPTION_ALREADY_CANCELED` |
| `POST /api/subscriptions/{subscriptionId}/close-period` | — | `200` `{"subscription", "renewalInvoice", "overageInvoice"}`; `422 SUBSCRIPTION_NOT_ACTIVE`, `PERIOD_NOT_ENDED` |
| `POST /api/subscriptions/{subscriptionId}/usage` | `{"idempotencyKey", "metric", "units", "recordedAt"}` | `201` новая запись / `200` повтор; `409 IDEMPOTENCY_CONFLICT`; `422 SUBSCRIPTION_NOT_ACTIVE`, `USAGE_OUTSIDE_PERIOD` |
| `GET /api/subscriptions/{subscriptionId}/usage` | — | `200` записи потребления подписки |
| `GET /api/subscriptions/{subscriptionId}/quota` | — | `200` снимок квоты текущего периода |
| `GET /api/invoices/{invoiceId}` | — | `200` счёт со строками |
| `POST /api/invoices/{invoiceId}/pay` | — | `200` оплаченный счёт (`PAID`); `409 PAYMENT_IN_PROGRESS` (`detail` — `id` платежа `PENDING`); `422 INVOICE_NOT_OPEN` |
| `POST /api/invoices/{invoiceId}/void` | — | `200` аннулированный счёт (`VOID`); `409 PAYMENT_IN_PROGRESS` (`detail` — `id` платежа `PENDING`); `422 INVOICE_NOT_OPEN` |
| `GET /api/audit-events?entityType=…&entityId=…` | — | `200` события аудита сущности в порядке записи |
| `POST /api/invoices/{invoiceId}/payments` | `{"idempotencyKey"}` | `201` платёж закрыт (`SUCCEEDED` или `FAILED`) / `202` платёж `PENDING` / `200` повтор (`replayed: true`); `404 NOT_FOUND`; `409 PAYMENT_IN_PROGRESS`; `422 INVOICE_NOT_OPEN` |
| `GET /api/invoices/{invoiceId}/payments` | — | `200` платежи счёта в порядке создания; `404 NOT_FOUND` |
| `GET /api/payments/{paymentId}` | — | `200` платёж `{"id", "invoiceId", "accountId", "amount", "refundedAmount", "status", "chargeId", "failureReason", "attempts", "createdAt", "updatedAt", "replayed"}`; `404 NOT_FOUND` |
| `POST /api/payments/{paymentId}/refunds` | `{"idempotencyKey", "amount"}` | `201` возврат закрыт / `202` возврат `PENDING` / `200` повтор; `404 NOT_FOUND`; `409 IDEMPOTENCY_CONFLICT`; `422 PAYMENT_NOT_REFUNDABLE`, `REFUND_EXCEEDS_PAYMENT` |
| `GET /api/payments/{paymentId}/refunds` | — | `200` возвраты платежа в порядке создания `{"id", "paymentId", "amount", "status", "gatewayRefundId", "failureReason", "createdAt", "updatedAt", "replayed"}`; `404 NOT_FOUND` |
| `POST /api/payments/reconcile` | — | `200` `{"checked", "succeeded", "failed", "stillPending"}` |
| `POST /api/payment-gateway/webhooks` | сырое тело `{"eventId", "type", "chargeId", "merchantReference", "occurredAt", "declineCode"}`, заголовок `Gateway-Signature` | `200` `{"eventId", "outcome"}`: `APPLIED`, `DUPLICATE`, `UNKNOWN_PAYMENT`, `ALREADY_FINAL`; `401 INVALID_SIGNATURE`, `STALE_SIGNATURE`; `400 VALIDATION` |
