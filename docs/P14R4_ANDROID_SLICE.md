# R4 Android Entry editing slice

Status: implementation candidate; Android build and emulator acceptance have not run.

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

`P14EntryActivity` opens `P14R4Inbox` when a paired device connection exists.
It reads R4 Entries directly, including Entries without a conversation. Tapping a
row opens title/body editing without creating or requiring a Message.

`P14R4EntryStore` uses an atomic private file scoped to the configured provider and
endpoint. It preserves the exact server timestamp as an opaque string. Local
edits are durably written before network I/O. An immutable pending request is
written before send; retries preserve operation ID, payload and timestamp.
An acknowledgement advances the base timestamp while preserving newer edits.
A 409 keeps the local draft and pending operation, stops automatic retries and
never sends a forced overwrite. Other failures leave the queue retryable.
`P14ProductRepository.syncAndFlushActive` drains this queue through the existing
WorkManager path; the foreground detail debounces delivery and queues on exit.

Existing Room tables, pairing credentials, capture drafts, package identity and
signing remain unchanged. The inbox's `本机记录与草稿` link reaches the existing
local workspace so legacy material remains reachable while offline.

## Validation and limits

Added six JVM tests covering transport/timestamp identity, TLS, persisted restart
retry, conflict freeze, concurrent editing during request and storage failure.
Added an Android instrumentation test launching the actual P14EntryActivity with
a synthetic loopback HTTP fixture. It exercises unbound Entry reading, editing,
a 409 and Activity recreation. This fixture contains no private server code and
never calls an AI. Activity recreation alone is not a force-kill acceptance test.

The dedicated workflow `p14r4-android-slice.yml` runs Android JVM tests, builds and
runs that single emulator test. It does not fetch any private backend repository.
No workflow uses the new slice as release/signing authority.

CI is blocked: dispatching the existing P14 Debug APK workflow on the feature
branch returns HTTP 422, `Actions has been disabled for this repository`.
The new workflow is not discoverable for dispatch before GitHub registers it.
No Android compile or JVM/emulator pass is claimed. The historical governance
check also fails on baseline ancestor 2fcf4d8cb095, which lacks a P14-Row trailer;
new slice commits carry trailers and baseline history is preserved.

Remaining M2 work: native drawer/settings integration, complete two-tab and
TickTick interaction design, full tag editing/filter UI, archive/trash/subtasks,
photo/scan/file/voice controls in detail, safe conflict resolution UX, R4 replay/WS
reducers, complete Quick Add convergence, force-kill and multi-device acceptance.
Current R4 list refresh uses REST polling and retains cached rows; removed or
archived remote rows need explicit reconciliation in the synchronization slice.
The chat binding button is connected but native chat integration is not accepted.

P14-Recovery-Rows: S0-LOCAL, S0-RECOVERY, SYNC-REPLAY, RCG3-MUTATIONS, DUR-REMOTE-DB, CAPTURE-001, DELIVERY-001
P14-Scope-Change: no
P14-Acceptance-Evidence: Android CI blocked; local isolated M1 contract evidence is reported separately, and does not establish Android acceptance.
