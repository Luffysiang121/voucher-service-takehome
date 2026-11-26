# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this repo is

A take-home exercise. `BRIEF.md` is the assignment and `voucher-service/` is the Spring Boot app it is about. The task is to **add a per-user redemption limit for each campaign** (default `2` for existing campaigns) and reject redemptions over the limit with a clear reason. The brief asks for:
- a change sized for 3–4 hours,
- real, unsquashed commit history,
- a `NOTES.md` covering what changed, what was deliberately left alone, next steps, and the reflection answers.

Treat the code as an inherited production codebase. Note problems that are outside the task, and change them only when asked.

## Commands

Run all commands from `voucher-service/`. Java 17, Gradle 8.7 wrapper, Spring Boot 3.2.5. No linter is configured.

```
./gradlew bootRun                     # :8080, H2 in-memory, schema+seed loaded on boot
./gradlew test
./gradlew test --tests "com.prizm.campaign.VoucherServiceTest"
./gradlew test --tests "com.prizm.campaign.VoucherServiceTest.redeemActiveVoucherSucceeds"
```

On Windows the batch wrapper ships as `gradlew.bat.txt`, renamed so email filters would let the zip through. Rename it to `gradlew.bat` first, or run `./gradlew` from Git Bash.

## Architecture

Package `com.prizm.campaign` is laid out as controller → service → Spring Data JPA repository → H2.

- **Schema is hand-managed.** `ddl-auto: none`. `src/main/resources/schema.sql` drops and recreates the tables, then `data.sql` seeds them, on every startup (`spring.sql.init.mode: always`). A new column has to be added in `schema.sql`, in the JPA entity, and, if seeded rows need it, in `data.sql`.
- **Entities hold plain IDs, not JPA relations.** `Voucher.campaignId` and `Redemption.voucherId`/`campaignId` are raw `Long`s. Status values are strings: `ACTIVE` / `REDEEMED` / `VOID`.
- **Business failures still return HTTP 200.** `RedeemResponse` carries `result` = `"OK"` or `"FAILED"` and a `message`. `VoucherService.redeem` returns `RedeemResponse.fail(...)` and does not throw. A new rejection reason should follow the same pattern.
- **Redeem flow** (`VoucherService.redeem`):
  1. look up the voucher by code,
  2. check its status,
  3. load the campaign and check it is active and has `remainingStock > 0`,
  4. save the voucher as REDEEMED,
  5. decrement `campaign.remaining_stock`,
  6. insert a `Redemption` row,
  7. call `AuditClient` synchronously, catching and logging any exception.

  There is no `@Transactional` and no locking, so the check-then-write sequence is racy.
- **Stock and redemption counts are tracked separately and can drift.** `campaign.remaining_stock` is a counter that is independent of the voucher rows: campaign 1 has stock 100 but only 6 vouchers. `CampaignStatsService` counts a voucher as "redeemed" when any `redemption` row exists for it, an N+1 query. Voiding a voucher does not delete its redemption row and does not restore stock.
- **`AuditClient`** posts to a hard-coded internal URL with a hard-coded API key, using a `RestTemplate` that has no timeouts. That host can't be reached locally, so each redeem logs `audit call failed`. That is expected.

## Seed data you will hit

- `user-99` has two `redemption` rows in campaign 1. One is for `RAYA-0004` (REDEEMED). The other is for `RAYA-0005`, which is now VOID. Whether redemptions of voided vouchers count toward a per-user limit has to be decided, and with a default limit of 2 the choice changes whether `user-99` can redeem again.
- Campaign 3 is inactive and out of stock.

## Tests

`VoucherServiceTest` is a `@SpringBootTest` against the same in-memory H2 database (`DB_CLOSE_DELAY=-1`) and the same seed data as the running app. The Spring context, and with it the database, is shared across test methods and classes, and nothing resets it. A redemption in one test therefore changes the state the next test sees, and test order matters. When a test changes state, use codes or users no other test touches, add `@DirtiesContext`, or make the test `@Transactional`.
