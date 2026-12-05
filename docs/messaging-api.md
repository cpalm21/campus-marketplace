# Messaging backend

The messaging backend introduced by [PR #27](https://github.com/cpalm21/campus-marketplace/pull/27)
and [PR #28](https://github.com/cpalm21/campus-marketplace/pull/28) is now merged into
`main` through [PR #29](https://github.com/cpalm21/campus-marketplace/pull/29). The
December 2 cleanup review fetched `main` at `d643265` and checked the latest
messaging changes. This guide covers the current endpoints and the follow-up
retry-race fix and immutable membership guard. No hosted migrations or deployments
are performed as part of the cleanup.

## Authentication and privacy

Every endpoint requires `Authorization: Bearer <Firebase ID token>` and a
registered participating-university profile, using `CurrentUserService`.
Token email must match the stored profile, and its domain must still belong to
the stored university. Reads permit unverified email; opening conversations,
sending, and acknowledging reads require a verified token claim. Refresh the
Firebase ID token after verifying an email.

A conversation has a listing, its actual seller, and one interested buyer.
There is one conversation per listing/buyer, including empty conversations.
Different buyers always have separate histories. The caller must be one of the
two participants and both profiles must belong to the caller's university.
Unknown, nonparticipant, and other-campus conversation IDs return 404.

Listing, buyer, and seller membership are fixed when the conversation is created,
including empty conversations. There is no reassignment endpoint; the database
also rejects membership changes made through direct SQL. Activity updates and
same-value conversation upserts remain supported.

The server derives sender, receiver, buyer, and seller IDs. Extra participant
fields in a request cannot redirect a message. Responses expose conversation,
listing, and message IDs but not participant IDs, emails, or Firebase UIDs.
Names use profile first/last names, falling back to `Buyer` or `Seller` when absent.

## Routes

| Method | Route | Success | Behavior |
| --- | --- | --- | --- |
| POST | `/api/listings/{listingId}/conversation` | 200 | Open or reuse the caller's buyer conversation; no body required. |
| GET | `/api/users/me/conversations` | 200 | Paginated buyer/seller inbox with listing metadata, latest message, and unread counts. |
| GET | `/api/users/me/conversations/unread-count` | 200 | Total unread incoming messages across all eligible conversations. |
| GET | `/api/users/me/conversations/{conversationId}` | 200 | One conversation summary, including removed/sold listing state. |
| GET | `/api/users/me/conversations/{conversationId}/messages` | 200 | Paginated message history for either participant. |
| POST | `/api/users/me/conversations/{conversationId}/messages` | 201 | Send to the other participant, including seller replies. |
| PUT | `/api/users/me/conversations/{conversationId}/read` | 200 | Acknowledge incoming messages through an explicitly displayed message. |
| POST | `/api/listings/{listingId}/messages` | 201 | Compatible buyer-to-seller send from PR #27; creates/reuses a conversation. |
| GET | `/api/listings/{listingId}/messages` | 200 | Compatible bare array of the buyer's latest 200 messages; use the conversation API for full history. |

Path IDs are UUIDs. Opening twice returns the same conversation, preserving its
original activity time. A seller cannot initiate a conversation with themselves
or choose an arbitrary buyer; they reply to an existing conversation from their
inbox. Opening a new conversation requires an Available or Reserved listing.
An existing buyer conversation can still be reopened after sale or removal.

## Inbox and summaries

Inbox parameters are `limit` (default 20, range 1–100) and optional `cursor`:

```json
{
  "items": [
    {
      "conversationId": "11111111-1111-4111-8111-111111111111",
      "listingId": "22222222-2222-4222-8222-222222222222",
      "listingTitle": "Wooden desk",
      "listingPrice": 40.00,
      "listingImage": "https://example.com/desk.jpg",
      "listingStatus": "Available",
      "listingRemoved": false,
      "participantName": "Sam Seller",
      "latestMessage": {
        "messageId": "33333333-3333-4333-8333-333333333333",
        "text": "Is this still available?",
        "sentAt": "2026-11-30T20:00:00Z",
        "isMine": true,
        "isRead": false
      },
      "unreadCount": 0,
      "updatedAt": "2026-11-30T20:00:00Z"
    }
  ],
  "nextCursor": null
}
```

Opening a conversation or reading its detail returns the same summary object
without the page wrapper. Empty conversations have `latestMessage: null`.
Listings without image metadata have `listingImage: null`; clients supply a
placeholder. Inbox summaries include only the latest message, not entire histories.

Order is last activity descending, then conversation UUID descending. Pass
`nextCursor` unchanged for the next page; null means the end. Cursors are bounded,
versioned, and scoped to the caller. A different account's cursor is rejected.
The inbox is a live view: a send moves its conversation to the top. Refresh from
the first page after sending or when polling; activity between pages can move a
conversation outside an earlier page boundary. No snapshot or total conversation
count is promised. Total unread counts are available independently as
`{"unreadCount":3}` and do not depend on how many inbox pages were loaded.

## Sending, retries, and listing state

Both send routes accept:

```json
{
  "text": "Is the desk still available?",
  "clientMessageId": "44444444-4444-4444-8444-444444444444"
}
```

Text is required, trimmed, and limited to 1–2,000 Unicode code points. Blank text
and null characters are rejected. The optional `clientMessageId` must be a UUID.
The response is a message object with `messageId`, `text`, `sentAt`, `isMine`, and
`isRead`, as shown above. `isMine` is computed for the caller; `isRead` always
describes whether the receiver acknowledged that message.

Generate one request UUID per new outgoing message and reuse it when retrying
that same normalized text and destination. The key is unique per sender across
all conversations. Repeated or concurrent attempts return the original message
ID and persist one message. A different text or destination with the same key
returns 409. The other participant may independently use the same UUID.
Without a key, repeated POSTs are separate messages. Successful replays return
201 as well, retaining the original send route's response contract.

A verified participant can replay an existing successful request after its listing
is sold or removed; that returns the stored message without sending again. New
sends require Available or Reserved. Sold returns 409; removed returns 404.
The latest message and inbox activity time advance on a new send. A normal
successful replay does not reorder the inbox.

Retry detection runs again after waiting for the listing lock. If the original
send committed while that retry waited, the stored message is returned even if
the listing was sold or removed in the meantime. This also covers an initial
buyer send whose conversation did not exist when the retry first checked.

Send transactions lock the listing first, then the conversation. A concurrent
sale or soft removal therefore completes before a waiting send rechecks the state.
Opening a new conversation uses the same listing lock. No Firebase network calls
occur while those database locks are held: token verification happens in the
controller before service invocation.

## Reading history

History accepts `limit` (default 50, range 1–200) and optional `cursor`:

```json
{"items":[{"messageId":"...","text":"Hello","sentAt":"...","isMine":false,"isRead":false}],"nextCursor":"..."}
```

The first page contains the most recent messages. Each page is returned in
chronological order for rendering; its cursor fetches the next **older** page,
which should be prepended. Cursors are scoped to the conversation. Pagination
uses an internal increasing message position rather than timestamps, so tied
timestamps and new messages do not shift older-page boundaries. Positions can
have gaps and are not public message IDs. There is no silent 200-message cap on
this endpoint; keep loading older pages until `nextCursor` is null.

History remains readable after Sold or soft removal, and conversations remain in
both inboxes. `listingStatus` and `listingRemoved` let the client disable sending
and show why. Campus/profile eligibility still applies to history. The legacy
listing-level buyer GET also retains readable existing history but returns only
the latest 200 messages. A seller using that legacy GET receives 409 because
a listing alone cannot choose which buyer conversation to read.

## Read acknowledgments

GET requests never change read state. Once messages are actually displayed,
acknowledge the last displayed message in that conversation:

```json
{"throughMessageId":"33333333-3333-4333-8333-333333333333"}
```

Response:

```json
{"markedRead":2,"unreadCount":1}
```

Only incoming messages addressed to the caller, at or before that message's
internal position, are marked read. The marker must belong to the same
conversation; unknown or foreign-thread markers return 404. It can be an outgoing
message that establishes the displayed position, but outgoing rows themselves
are not changed. Missing markers return 400. Repeating a marker is safe and
returns zero newly marked messages. Advancing a marker changes unread counts,
not inbox activity order. A newer unseen message remains unread even when it
arrives while the acknowledgment waits for the conversation lock.

This uses the existing `is_read` boolean. Exact read timestamps are not stored.

## Schema, migration, and deployment

Apply `20261201034800_persistent_messaging_conversations.sql` after PR #27's
`20261120152115_messaging_threads.sql`. The filename is the CLI-generated UTC
timestamp; this work was reviewed on November 30 in America/New_York.

The migration:

- Creates conversations with unique listing/buyer membership and a foreign key
  tying its seller to the actual listing owner.
- Backfills conversations for existing messages in both directions, including
  sold/removed listings, preserving message IDs, content, timestamps, and read flags.
- Adds required message conversation membership and an ordered identity position,
  initializing positions by existing `(sent_at, message_id)` history order.
- Adds optional sender-scoped request IDs, ordered-thread/unread indexes, and
  per-participant inbox indexes. New message timestamps use database clock time.
- Enforces matching listing/participants with an invoker trigger. Its search path
  is explicit; it does not use SECURITY DEFINER or privileged policy bypasses.
- Enables RLS on conversations, matching the existing messages table. No direct
  Data API policies are granted; Firebase authorization runs through the trusted
  Java backend connection.

The follow-up `20261203004256_immutable_conversation_membership.sql` migration adds
the membership immutability guard. It changes no existing rows, grants no direct
client access, and uses an invoker trigger with an empty search path. Apply it
after the conversation migration; existing history, opens, sends, and read
acknowledgments retain their contracts.

Legacy messages that do not include the listing's actual seller cause the
migration to stop with a clear exception. It does not guess membership, drop
rows, or expose one buyer's history to another. Reconcile those rows manually,
then retry the transaction. The migration and its indexes are transactional;
it takes normal DDL locks and is intended for a coordinated deployment.

Stop old messaging writes, apply the migration, deploy this backend, then resume
traffic. Old PR #27 code does not supply the now-required `conversation_id`, so
it must not keep serving sends after this migration. Startup does not run schema
migrations automatically. No hosted database changes are performed by this PR.

The local sample seed creates the corresponding demo conversations before their
messages. The CI RLS probe now covers all ten tables and verifies that an
unprivileged role with table grants cannot read conversations/messages or write
through the Data API access model.

## Frontend integration and limitations

The messaging UI still uses an in-memory demo. These backend changes do not
replace that adapter or claim the existing page delivers messages yet.

To connect it, use the authenticated API client, open the listing conversation,
route using `conversationId`, page inbox summaries separately from history, and
map `messageId` to the UI's `ChatMessage.id`. Send with a stable per-attempt request
UUID, refresh the summary after success, and acknowledge only displayed history.
Clear state when the account changes. The current demo type embeds every message
inside a conversation; adapt it to the separate paginated history response.

These are REST endpoints. New-message polling, WebSockets/SSE, notifications,
attachments, message edits/deletion, blocking, moderation, and delivery receipts
are not implemented. A successful send means committed to the database, not that
the receiver's browser is connected. The request key protects retries only when
the client supplies and retains it.

## Errors and verification

Application failures return `{"message":"..."}`: 400 for invalid text/UUIDs,
limits, cursors, or read markers; 401 for invalid/missing Firebase tokens; 403 for
ineligible profiles, unverified writes, or self-messaging; 404 for hidden/missing
resources and wrong-thread read markers; 409 for sold sends or conflicting request
IDs; 503 for unavailable infrastructure. SQL and credentials are not exposed.

Tests use disposable databases and mock Firebase verification. Integration tests
cover inboxes, separate buyers, seller replies, participant/campus boundaries,
history beyond the legacy cap, tied timestamps, cursor scope, unread counts,
bounded acknowledgments, removed/sold history, retries, and database constraints.
Competing-transaction tests cover duplicate opens/sends, conflicting retry keys,
sale-versus-send locking, and a new unseen message arriving before an acknowledgment.
Migration checks cover fresh schema/seed, populated legacy conversion, and rollback
on ambiguous legacy data. Never run these fixture-writing tests against production.

### November 30 validation

The full Maven suite passed **167 tests with zero failures, errors, or skips** on
an isolated PostgreSQL 14 database and Java 21, with
`-Duser.timezone=America/New_York`. Fresh migrations plus the updated sample seed
and the ten-table RLS probe passed. Earlier ordinary integration checks also ran
against PostgreSQL 16; GitHub Backend CI uses PostgreSQL 17.

A populated upgrade check converted five legacy messages into four conversations,
preserving both directions, IDs, content, timestamps, and read flags. A separate
ambiguous-data check confirmed the migration failed and rolled back, retaining
the original row and leaving no partial conversations schema. No production data
or hosted schemas were used for these checks.

CI also exposed a pre-existing listing-test race: polling `pg_stat_activity` inside
one transaction could keep a cached backend snapshot and miss a newly opened
waiting connection. Both messaging and listing concurrency checks now inspect
live `pg_locks` entries and their blockers instead of relying on that snapshot.

### December 2 cleanup

The follow-up consists of three focused commits: replay successful requests that
commit while a retry waits for the listing lock, protect conversation membership
from reassignment, and isolate message normalization/validation from the legacy
buyer service. Sends and replay comparisons now share a validated draft, and
requests without retry keys skip optional retry-key lookups.

Four competing-transaction regressions first reproduced the sale/removal retry
failure on both send routes, then passed with the fix. Three database regressions
verify that buyer, seller, and listing reassignment fail with the membership guard,
including empty conversations. Existing open/upsert, read, send, and privacy tests
continue to validate unchanged API contracts.

Final cleanup verification passed 174 tests with no failures, errors, or skips on
PostgreSQL 16 / Java 21 with `-Duser.timezone=America/New_York`. The complete
migration chain, updated seed, and ten-table RLS probe passed on a fresh database;
the new membership guard also passed on the populated test database. No hosted
database changes were applied.
