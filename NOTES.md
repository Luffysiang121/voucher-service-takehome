# NOTES

## What I changed and why

**Per-user redemption limit**

- I added a `max_redemptions_per_user` column to `campaign` and a matching field on the `Campaign` entity, with a default of `2`. Existing seeded campaigns take the column default, so nothing else needed backfilling.
- `VoucherService.redeem` counts the user's redemptions in that campaign. When the count has reached the limit, it returns `FAILED` with the message `User has reached the redemption limit for this campaign (N)`.
  - This follows the existing convention that business failures return HTTP 200 with `result: FAILED`. Changing that would break the storefront's contract.
  - The limit check runs after the voucher-status, campaign-active and stock checks, so the existing failure reasons keep their precedence.
- **Voided vouchers don't count.** I count only redemptions whose voucher is not `VOID`. The seed data forced this decision: `user-99` has two redemption rows in campaign 1, but one of them (`RAYA-0005`) was later voided.
  - If every row counted, that user would already be at the limit because of a voucher that was cancelled.
  - I read "void" as an admin cancelling the redemption, so the slot goes back to the user.
- The limit lives on the campaign rather than in global config, because the brief says "each campaign should define" it.

**Made redeem atomic**

Without this, the limit could be bypassed: two simultaneous requests from the same user could both read "1 used" and both succeed. That race already existed for stock and for double-redeeming the same code. A limit check that can be bypassed isn't a real limit, so I treated the fix as part of the feature.

- `redeem` is now `@Transactional`.
- It locks the voucher row and then the campaign row with `SELECT … FOR UPDATE`, always in that order, so the locks can't deadlock.
- The campaign lock serialises every redemption in that campaign, which covers the stock decrement and the per-user count in one place.

**Moved the audit call to after commit**

The audit HTTP call used to run inside the request flow, and `RestTemplate` has no timeout. Inside a transaction it would hold the row locks for as long as the audit server took to answer. It now runs in an `afterCommit` hook, so it never holds locks and never reports a redemption that was rolled back. It is still synchronous and still best-effort, as before.

**Tests**

- I added tests for:
  - the default limit,
  - a rejection over the limit, with its reason,
  - a rejection leaving the stock and voucher untouched,
  - the limit applying per campaign,
  - a per-campaign override,
  - two concurrent redemptions with only one slot left.
- `VoucherServiceTest` is now `@Transactional`, so each test rolls back. Before this, every test shared one H2 database that was never reset, so tests depended on each other's leftovers.
- The concurrency test needs real commits, so it lives in its own class with `@DirtiesContext`.

**Housekeeping**

- I added `.gitattributes` so `gradlew` keeps LF line endings for non-Windows checkouts.
- I restored `gradlew.bat`, which had been renamed for the email.
- I added a README section on the limit.

## Noticed but deliberately did not change

- **Hard-coded audit URL and API key in `AuditClient`.** The key is also sent inside the request body.
  - It should move to config or secrets, and the key should be rotated, because it now lives in git history.
  - I left it alone because it's an operational change I can't verify against the real audit service. It's also outside the feature.
- **The audit call has no timeout and is still synchronous.** Even after commit, the client waits for the audit call before getting a response. The right fix (an outbox table, or async delivery with a timeout) is a design change, not a tweak.
- **Voiding doesn't restore stock and doesn't delete the redemption row.** It also lets you void a voucher that has already been redeemed, with no checks.
  - I don't know whether that's intended (an admin cancelling the redemption) or a bug, and changing it would alter the stock numbers clients see.
  - With my rule, voiding does give back the user's *limit* slot. That is consistent with "the voucher was cancelled", but worth confirming.
- **Stock and voucher rows are independent.** `remaining_stock` is a counter that isn't tied to the voucher rows: campaign 1 has stock 100 but 6 vouchers. The stats endpoint also counts "redeemed" from redemption rows, so it includes voided vouchers. I left it because it's existing reporting behaviour.
- **`CampaignStatsService` runs one query per voucher (N+1).** It also calls `.get()` on `Optional`, as does `redeem`, so a missing campaign produces a 500. These are real problems, but they aren't touched by this feature.
- **Mixed injection style.** Some classes use field `@Autowired` and some use constructor injection. Making it consistent would be churn unrelated to the task.
- **No schema migration tool.** `schema.sql` drops and recreates the tables on every boot. In production, adding the new column needs a migration (`ALTER TABLE campaign ADD COLUMN max_redemptions_per_user INT NOT NULL DEFAULT 2`).

## What I'd do next with another day

- **Run on a real shared database.** Each instance currently gets its own in-memory H2 database. Behind a load balancer, three instances would mean three separate stock counts and three separate per-user counts. With in-memory H2, each instance effectively allows `limit × instances` redemptions per user.
  - The row locks work across instances once they share a real database (Postgres), so that is the first step.
  - After that, add Flyway for migrations.
- **Reduce lock contention on hot campaigns.** The campaign row lock serialises a whole flash sale through one row. Alternatives:
  - a conditional `UPDATE … SET remaining_stock = remaining_stock - 1 WHERE remaining_stock > 0`,
  - a per-(campaign, user) counter row with a check constraint.

  I'd load-test before choosing.
- **Make the audit reliable:** an outbox table written in the same transaction, delivered asynchronously with timeouts and retries.
- **Move the audit config and key** into configuration or secrets, then rotate the key.
- **Add an admin endpoint** to set a campaign's limit. It can only be set in SQL today.
- **Define void semantics** with the product owner (stock, limit slot, already-redeemed vouchers) and enforce them in `voidVoucher`.

## Reflection

> **TODO — rewrite in your own words.** These answers are about your experience; the notes below are only reminders of what happened in the session.

**What did you get wrong first, and how did you notice?**
_Reminder:_ The existing tests looked independent, but they shared one never-reset H2 database. Any test that redeemed a voucher changed what the next test saw. This came up when the AI first read the codebase, before any feature work, and it mattered once the limit tests depended on `user-99`'s seeded history. The fix was to make the test class `@Transactional`. If you got something else wrong first, use that instead; this one is honest only if it matches your experience.

**Which AI suggestion did you reject, and why?**
_Reminder:_ The AI offered to also fix everything else it had flagged (the hard-coded API key, the audit timeout, void not restoring stock, the N+1 stats query). I scoped it down to the feature plus the race condition, because the brief asks for a proportionate change. The AI's alternative of counting voided redemptions toward the limit was also rejected, for the reason given above.

**What took you longest?**
_Reminder:_ Environment setup. There was no JDK on the machine, and the first winget install was killed before the admin prompt was approved, so it needed a second attempt. Deciding how voided vouchers should count was the longest *design* question.
