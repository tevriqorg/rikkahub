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
