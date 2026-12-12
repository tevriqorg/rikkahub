# Native generation acceptance candidate

This test-only branch starts at `c7f3a24292765953812d784a51459e3114444f9b`.
It does not modify the active Android acceptance branch, production code, signing,
CI workflows or the independently maintained history/media candidate.
Authority: R4 requirement §3.2–3.3 and unified conversation completion contract;
recovery rows S0-LOCAL, S0-RECOVERY, RCG3-MUTATIONS. No scope change.

## What the Android test exercises

`P14NativeGenerationInstrumentedTest` uses the real Koin ChatService, native
ConversationRepository, Room product repository, encrypted runtime credentials,
message queue, provider serializer/HTTP/SSE decoder and generation loop. It adopts
existing Entry-bound and free conversation IDs, then calls `ChatService.sendMessage`.
It does not inject assistant text, mock ChatService, or call completion HTTP directly.
The existing durable sync path is drained alongside generation.

A separate deterministic, protocol-only Python fixture supplies initial synthetic
history, explicit resume proof, strict REST acceptance and incrementally flushed SSE frames.
It rejects a local session fallback, new Entry/conversation routes, unknown identities
and unexpected routes. It records stable message/operation IDs and both arrival
orders: A commits completion first; B commits REST first, loses its first REST ACK,
and requires the same operation to retry. Replay emits original message identities.
Android asserts native/Room text once, outbox drain, original IDs/bindings, no errors,
no substitute Entry/conversation and stable retry evidence.

## Running in isolated Android installations

Keep the host fixture running throughout both passes:

```sh
python app/src/androidTest/fixtures/p14_native_generation_stub.py --port 18514
```

Use two fresh synthetic AVD installations, or restore a blank synthetic AVD snapshot
between passes. Each pass requires an empty P14 database and no active credentials;
the test fails instead of clearing an existing installation. Install the normally
built temporary test APKs using the existing authorized build path. Do not upload
APKs or use a physical/real-account installation for this test.

For device A (replace the serial with the isolated emulator's serial):

```sh
adb -s emulator-5554 reverse tcp:18514 tcp:18514
adb -s emulator-5554 shell am instrument -w -r \
  -e class me.rerere.rikkahub.data.remote.p14.P14NativeGenerationInstrumentedTest \
  -e p14SyntheticDevice A -e p14SyntheticPort 18514 \
  me.rerere.rikkahub.debug.test/androidx.test.runner.AndroidJUnitRunner
```

Repeat on the fresh B installation with `p14SyntheticDevice B`, keeping the same
fixture process and port. Require one successful test and zero skipped/failed tests
per pass. Missing device arguments deliberately fail rather than silently skip.
The fixture accepts only loopback binding; Android accepts only a numeric port,
never a server URL. ADB reverse forwards loopback, including when guest egress is
restricted to loopback. No private server code, service URL or credential is needed.

## Evidence and limits

Host fixture checks actually executed: **5 passed** using real loopback HTTP and
threaded REST/completion requests. They validate the fixture only. Android Kotlin
compilation and instrumented execution of this new class have not run. Current
Cloud has no KVM/emulator and the existing full build dependency blockage remains.
The existing central workflow pins a different source/class/count and has no inputs;
it cannot run this class without changing that workflow, which this task forbids.
No active workflow was changed or dispatched.

This is not two physical devices, hardware capture, actual model generation, or
Android-to-private-server integration. A completed A/B emulator run would prove the
native Android paths against the strict loopback fixture. The separate private
PostgreSQL/server evidence does not replace that run or prove the combined real
server/Android chain. Real camera, microphone/AAC playback, dual physical devices,
process-death acquisition and final deployment acceptance remain outstanding.

## Canonical delivery check

The parent M2 candidate contains the two tabs, implicit Entry editing, tag semantics,
organizing operations, four capture entries, native drawer/settings and durable
replay/outboxes. Their current acceptance remains owned by the active workers.
This branch addresses only the previously uncovered native generated-turn path.
Historical attachments/non-UUID mutations remain owned by the separate worker;
Mac/Web, notifications, priorities, fixed categories, versions and explicit Save
are not added. Nothing here establishes M2 completion or production cutover.
