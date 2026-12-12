# M2 continuity candidate

Authority readback: P14R4 requirements §3.2–3.3 and unified contract
conversation directory / native OpenAI-compatible conversation continuation.
This work preserves the approved Android baseline, original application identity,
legacy profiles and device credential transport.

## Long conversation directory

The native drawer reader opts in with `pagination=cursor` on the existing
conversation directory GET. A compatible endpoint returns `items`, `has_more`,
`next_cursor` and `snapshot_at`. Subsequent requests retain the folder and page
limit, and pass the opaque cursor without interpreting it. The endpoint must freeze
the directory snapshot across pages; directory changes belong to a later refresh.

The Android reader loads both record-bound and free folders, checks every identity
and binding, rejects repeated cursors, duplicate rows, changed snapshot identity,
and empty nonterminal pages, and applies the existing pinned/time/ID ordering.
A failed page does not produce a purported complete directory. Original endpoints
without pagination metadata remain compatible; a full legacy page is explicitly
reported as possibly truncated. No repeated first-page workaround is used.

This protocol requires a compatible server candidate. It does not deploy one,
change a configured endpoint, or relax HTTPS/device authorization.

## Validation limits

Targeted JVM checks exercise directory paging and HTTP query/authentication wiring
with synthetic responses. They do not establish Android UI execution or deployed
server capability. Existing emulator acceptance of the earlier Android candidate
is separate from this candidate. Complete build, native on-device continuation,
real camera/microphone and two physical devices need separate recorded evidence.

## Exact native continuation candidate

Native Entry CTA and synchronized drawer history can now adopt an existing authoritative
conversation into the ordinary RikkaHub chat Activity. Adoption first verifies a
GET remote-runtime/session with X-P14-Conversation-ID; both exact returned identity
and X-P14-Conversation-Resume: 1 are required. An older endpoint ignoring the header,
a revoked credential or a different endpoint/provider fails closed before Room mutation.
History pages validate owner, nonblank unique IDs and offset progress; all pages are
read before committing, then reversed from newest-first to native chronological order.
The endpoint/provider binding is durably recorded locally. Existing Room data and
native branches remain; no free-chat Entry or replacement server conversation is made.

Subsequent native durable acceptance/outbox uses the adopted real conversation ID,
not a hash of the new local UUID. Generation preflights exact-ID support and passes
X-P14-Conversation-ID through the existing provider generation route. Adopted calls
omit X-Session-ID so a server rollback cannot silently fork into the old hash route.
Legacy local-session chats retain their previous request behavior. A P14 assistant
from the paired provider is required. The private server candidate implements the
backward-compatible public header contract; its source is not included here.

Executed: four targeted JVM transport checks cover exact Entry identity, nullable
free Entry, ignored-header old server and wrong identity/auth/unavailable responses.
Added but unrun: actual Activity fail-closed regression and verified native Activity
history projection plus exact-ID durable Room/outbox acceptance. These do not establish
Android generation execution; server synthetic generation tests are separate evidence.

Remaining: history attachment projection/download and full native remote revision/reply
identity handling are not complete. History uses existing offset paging (repeated IDs
abort adoption without partial Room writes); simultaneous backdated insertion can still
race the read. Preferences and Room/native projections are separate durable stores;
process death between commits requires retry. Previously adopted conversations accept offline turns using their durable endpoint/provider
binding and exact Room identity. Fresh capability proof is required before outbox transmission
and generation; unavailable/revoked/old endpoints leave the accepted turn pending for retry. No Hermes, production endpoint or real sensor was used.

## Native same-conversation continuation

The Entry action and server-only drawer history now offer native continuation.
Adoption requires an authenticated endpoint response with an explicit resume
capability marker and the exact requested conversation ID plus nullable Entry
binding. Unsupported, unauthorized and mismatched responses leave Room untouched.
Complete validated text history is projected in chronological order into the
existing native conversation; existing native branches and local turns remain.
Repeated adoption is serialized and message identity collisions fail closed.

Local acceptance for previously adopted conversations uses an endpoint/provider
scoped durable binding, keeps the true server conversation ID and queues offline
turns. Transmission and generation recheck endpoint capability. Adopted generation
omits the legacy session header so an older endpoint cannot hash the local UUID
into a different conversation. Original local/legacy chat continues its existing
route. Server final responses remain authoritative through the existing stream.

Limits: historical attachment parts are not projected into native message nodes;
reply/edit targeting of historical non-UUID IDs is not mapped. Message history
still uses its existing offset API; duplicate IDs abort adoption rather than
silently returning a partial history. Concurrent history changes, process death
between native/Room/preference writes, full dual-client native generation and
real device acceptance remain open. This candidate is not M2 completion.
