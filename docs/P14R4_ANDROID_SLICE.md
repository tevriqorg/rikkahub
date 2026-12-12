# R4 Android Entry editing slice

Status: implementation candidate; R4 core JVM harness passes, complete Android build and emulator acceptance remain blocked.

Authority readback: P14-Entry #62; design PR #60 at
ab15b087e83f9d185e6fd6a58acaaeabc1d31351: PROJECT, HANDOFF,
P14R4 requirements sections 2, 3.1–3.3, 6 and 8; architecture sections 2, 5 and 7;
unified contract sections 1.1–1.4, 2.1–2.3, 3.1; Profile sections 3, 8 and 9.
M1 contract reviewed at 1e90cb653a7a345f82e48dd2c4d828ac6a33ea7c.
Historical compatibility: #51, recovery rows below; R3 requirements sections 4–5,
Architecture Addendum sections 2–3, Remote Channel sections 1–3,
Server/Android Architecture sections 6.4 and 7. These historical sources do not
restore the superseded R3 fixed-column, notification or explicit-save UX.

The selected starting point is Android PR #13 at
0d2e5e7fa61e501ba6d777e143358c2c78508e0f. No 3.1.1 upgrade is included.

## Product entry point and persistence

`P14EntryActivity` keeps the existing inbox for an unknown endpoint. A paired
connection alone is insufficient: an authenticated, structurally complete R4
GET /entries response must provide positive evidence before `P14R4Inbox` opens.
The evidence cache is scoped to endpoint, provider and credential fingerprint.
401/403, temporary failure and offline do not grant support; previously confirmed
profiles retain their offline cache. Explicit 404/405/410 or invalid transport/schema
revokes capability. HTTPS remains mandatory outside loopback.
It reads R4 Entries directly, including Entries without a conversation. Tapping a
row opens title/body editing without creating or requiring a Message.

`P14R4EntryStore` uses an atomic private file scoped to the configured provider and
endpoint. It preserves the exact server timestamp as an opaque string. Local
edits are durably written before network I/O. An immutable pending request is
written before send; retries preserve operation ID, payload and timestamp.
An acknowledgement advances the base timestamp while preserving newer edits.
A 409 keeps the local draft and pending operation, stops automatic retries and
never sends a forced overwrite. Other failures leave the queue retryable.
`P14ProductRepository.syncAndFlushActive` first completes existing replay/outbox
work, then attempts R4 delivery only for previously confirmed profiles. Optional
R4 failure cannot block/fail that completed legacy work; coroutine cancellation
still propagates.

All list-file reads and writes in the new UI run on IO. Keystrokes update local
Compose/saveable state and submit FIFO process-owned IO writes. The write queue
survives composition disposal. Navigation disables editing and waits for the last
write acknowledgement; failure retains the visible/saveable text and blocks exit.
The UI does not claim durability while `正在保存本机草稿…` is displayed. Abrupt
process death before an IO acknowledgement remains an unverified acceptance gap;
acknowledged edits can be recovered from the atomic file. No claim of full
force-kill acceptance is made.

Existing Room tables, pairing credentials, capture drafts, package identity and
signing remain unchanged. The inbox's `本机记录与草稿` link reaches the existing
local workspace so legacy material remains reachable while offline.

## Validation and limits

Added JVM regression tests for capability detection, old endpoint/auth/offline behavior, legacy-work failure isolation, FIFO IO and failure barriers, in addition to the original tests covering transport/timestamp identity, TLS, persisted restart
retry, conflict freeze, concurrent editing during request and storage failure.
Added Android instrumentation tests for paired old/auth/failing endpoints and a previously confirmed offline profile, in addition to the test launching the actual P14EntryActivity with
a synthetic loopback HTTP fixture. It exercises unbound Entry reading, editing,
a 409 and Activity recreation. This fixture contains no private server code and
never calls an AI. Activity recreation alone is not a force-kill acceptance test.

The dedicated workflow `p14r4-android-slice.yml` runs Android JVM tests, builds and
runs that emulator test class. It does not fetch any private backend repository.
No workflow uses the new slice as release/signing authority.

CI is blocked: dispatching the existing P14 Debug APK workflow on the feature
branch returns HTTP 422, `Actions has been disabled for this repository`.
The new workflow is not discoverable for dispatch before GitHub registers it.
Cloud verification was attempted under the user’s explicit exception for this development candidate; no formal CI pass is claimed. The historical governance
check also fails on baseline ancestor 2fcf4d8cb095, which lacks a P14-Row trailer;
new slice commits carry trailers and baseline history is preserved.

Remaining M2 work: native drawer/server inventory acceptance, settings status completeness and
TickTick interaction design, full tag editing/filter UI, archive/trash/subtasks,
photo/scan/file/voice controls in detail, safe conflict resolution UX, R4 replay/WS
reducers, complete Quick Add convergence, force-kill and multi-device acceptance.
Current R4 list refresh uses REST polling and retains cached rows; removed or
archived remote rows need explicit reconciliation in the synchronization slice.
The chat binding button is connected but native chat integration is not accepted.

P14-Recovery-Rows: S0-LOCAL, S0-RECOVERY, SYNC-REPLAY, RCG3-MUTATIONS, DUR-REMOTE-DB, CAPTURE-001, DELIVERY-001
P14-Scope-Change: no
P14-Acceptance-Evidence: 14 core JVM harness tests passed; full Android compile/app JVM/instrumented and formal CI remain unverified. Isolated M1 contract evidence is not Android acceptance.

## Compatibility review follow-up

Unknown paired endpoints retain the old inbox. The current connection is reread
on lifecycle start, so returning from native pairing/settings does not keep an old
connection captured by `remember`. Endpoint/provider/credential-specific evidence
is required; valid cached evidence preserves the R4 offline path. Device bearer
HTTPS requirements remain unchanged. Optional R4 delivery runs after the complete
legacy replay/outbox pass, and retryable R4 work participates in the existing
WorkManager pending-work check so failure isolation does not lose retry scheduling.

Cloud verification was explicitly authorized for this development candidate only.
A separate local JVM harness compiled the actual R4 data files from
this branch, plus a minimal connection carrier, against the branch's Kotlin,
serialization, coroutine and OkHttp versions and an Android platform jar. All
14 tests in P14R4EntryApiTest, P14R4EntryStoreTest and P14R4CompatibilityTest passed.
This verifies those core components only: it does not compile P14EntryActivity,
Compose integration, the full app or the Android test APK.

Full app Gradle tasks attempted: :app:compileDebugKotlin and
:app:testDebugUnitTest --tests me.rerere.rikkahub.data.remote.p14.*.
The Cloud initially had only a Java runtime. User-owned JDK/SDK/Gradle tools,
existing system proxy/trust store, isolated caches, pnpm dependencies and the
pinned public submodule were prepared without changing project build rules.
The NDK prerequisite was installed. Full online build did not complete; JitPack
is denied by the environment proxy (CONNECT 403). The follow-up offline build
failed resolving uncached debug runtime dependencies. No dependency versions were
changed or access restrictions bypassed. No full Android compile/JVM pass is
claimed. No emulator is installed and /dev/kvm is absent; instrumented tests have
not run. Read-only Actions permissions query returned HTTP 403 (resource not
accessible by integration); no quota diagnosis or setting change is claimed.

Additional limits: IO uses a FIFO queue and still rewrites the full atomic file on
the IO dispatcher. A persistently slow disk can build a backlog. Navigation waits
for persistence; visible/saveable text is retained on write failure. Abrupt death
before acknowledgement and end-to-end forced process death remain unverified.

## Native workspace navigation candidate

Confirmed R4 profiles now share `P14WorkspaceTabs` in the real R4 inbox and the
original ChatPage bottom bar. The inbox's conversation control requests the
existing RouteActivity / ChatDrawerContent, retaining native conversation paging,
assistant selection, folders, pinning and settings. Native settings stays native;
its R4 group is `收集箱（P14）`, using existing provider/pairing configuration,
existing Profile editor, and the existing WorkManager retry entry point. R4 hides
the notification row; unknown/legacy profiles retain the original rows and tabs.

Native R4 first-message acceptance now queues
`CREATE_FREE_CONVERSATION_WITH_MESSAGE`, inserts no Entry, and durably records the
message/outbox in the existing Room transaction. Deliberate Capture still queues
Entry creation. Before native OpenAI completion (including regenerate), a free
conversation must exist with the deterministic conversation identity; the response
must have `entry_id=null`. The same barrier is used by outbox delivery. Missing
local acceptance fails closed, rather than allowing the facade to implicitly create
an Entry. These changes were checked against the pinned M1 candidate contract;
no AI, message-send or Hermes endpoint was invoked during development validation.

Compatibility adapter: existing Room conversation/outbox `entry_id` columns remain
non-null, so free conversations store an empty *reference* locally. There is no
empty Entry row, and the empty reference is never serialized as an Entry ID.
Native inbox joins exclude unbound conversations naturally. A future explicit
nullable-schema migration remains preferable to this compatibility representation.
Cold Entry bootstrap now accepts a null conversation ID; replay parsing accepts a
null Entry reference without inventing an Entry.

The local core harness now passes 17 tests, including free-vs-capture planning and
rejecting a bound/mismatched free-conversation response. Added real-Activity
navigation/settings and Room free-acceptance instrumentation regressions have NOT
run. Full Android/Compose compilation remains unverified under the previously
reported dependency restriction. No CI was triggered in this navigation step.

Remaining navigation limits: the drawer uses native local conversation paging;
R4 server-only conversation inventory is not integrated. Record/free chips filter
the existing native paging stream using the local binding or Entry context marker. Bound Entry chat restoration and complete multi-device conversation
projection remain unaccepted. Native AI-client scoped-token administration is not
implemented; the group opens existing provider/device pairing configuration only.
The sync row schedules retry but is not a complete live outbox status dashboard.
UI layout and system-back/task reuse need actual device/emulator verification.

The R4 settings Profile link reuses the existing editor but limits that surface to
Profile content; legacy list/view and explicit location-capture controls are not
reintroduced through that link. Old profile behavior is retained.

## Entry media / R4 Quick Add candidate

Confirmed R4 Quick Add now uses a persistent text/material draft and an immutable
create queue. It creates an unbound Entry through the pinned M1 device-authorized
`POST /v1/corpus/entries`, not the legacy capture route that creates a conversation.
The exact create payload/operation ID survives retry. Pending local Entries remain
visible and can accept further media; a server timestamp is never fabricated.

Both Quick Add and unbound detail use the same photo/scan/file/voice controls.
Photo/file use real system OpenDocument contracts. Scan uses system camera capture,
explicitly described as a camera scan without automatic edge cropping. Voice uses
MediaRecorder MPEG_4 + AAC, audio/mp4 and .m4a metadata; stop/background/disposal
finalizes the source before durable import. Compiled Profile capability flags and
OS permissions still apply; disabled capabilities remain visible and are explained.
Permission/picker targets retain their original owner, including a late result
arriving after its draft has been accepted.

The existing Capture importer is reused with a separate managed-source directory
so old draft cleanup cannot delete new detail sources. Imports and media-state
writes run on the process-owned FIFO IO queue. The native resumable uploader and
the existing encrypted durable uploader share the same bounded file-slice body;
the legacy encrypted route, provider URLs, credentials and signing remain unchanged.
R4 media goes only to the configured M1 REST endpoint over the existing strict
HTTPS/loopback transport.

R4 upload uses stable client attachment IDs, size/SHA-256/kind/MIME metadata,
resumes from server received_bytes and binds READY media with stable operation IDs:
POST /attachments; PUT /attachments/{id}/content?offset=...;
POST /entries/{entry_id}/attachments/{id}. Removal queues the idempotent DELETE
Entry-binding route; it does not physically erase source bytes. No conversation
or message API is used by this path. MediaStore participates in foreground sync
and the existing WorkManager pending/retry check. Local image preview and AAC audio
playback are provided; other files use an explicit read-granted system viewer.

Core JVM harness: 24 tests passed, including interrupted upload with a lost reply,
resumed exact bytes, stable ID reuse, offline Quick Add/reopen, four material kinds,
correct Entry ownership, late picker ownership, delete and full-length ID operation
limits. The importer also compiles in that harness. The harness does not compile
Compose, ProductRepository integration, MediaRecorder or ActivityResult wiring.
Isolated M1 media contract: 1 test passed using device credentials, temporary SQLite,
synthetic photo/scan/file payloads and an actual generated 0.3-second AAC/m4a silence
sample. It verified repeat upload/bind/detach, wrong-Entry rejection, MIME/kind/ID
preservation and zero conversations. This is not Android hardware acceptance.

Added real Activity regression checks for four entry points and Quick Add draft
recreation remain unrun. Complete Android compilation, picker/camera/microphone
permissions, device recording/playback, rotation during acquisition and force-kill
remain unverified. The root build remains pinned to the previous navigation commit;
this step did not dispatch CI, change versions or modify any other repository.

Limits: no automatic document cropping/OCR; user files require a system viewer;
source copies are retained after unlink and need later storage management; disk
failure before import acknowledgement and death during active acquisition remain
unaccepted. Concurrent own media binding and text changes can yield a safe 409;
there is no silent forced timestamp rebase. Cross-device media replay/WS convergence
and conflict-resolution UX are still separate unfinished M2 acceptance work.
