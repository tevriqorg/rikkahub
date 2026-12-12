# P14R4 Android interaction check

Baseline: Android `d21da38d`; canonical R4 requirement sections 3.1–3.3.
This is a source audit, not Android runtime acceptance.

| Requirement | Baseline implementation | Remaining acceptance |
| --- | --- | --- |
| Right swipe pin / left swipe tag, archive, trash | Added right-swipe pin and left-swipe quick menu using existing durable detail mutations | New Activity regression unrun |
| Long press multi-select | Added long press selection + batch complete/archive/soft trash | New Activity regression unrun; batch items persist independently |
| FAB short Quick Add / long voice | Added lower-right add surface short Quick Add / long press existing AAC recording flow | Profile-disabled entry regression unrun; physical microphone unverified |
| Detail due date and quiet save | Title/body durable quiet save; date absent from Android DTO/store | Date model, outbox and editor missing |
| Image lightbox / audio playback / remove | `P14R4Inbox.openMedia`, image Dialog and durable media removal | Device/runtime media acceptance still required |
| Native drawer all / Entry / free filters | Native drawer exposes R4 scope filters | Remote continuation handled separately; local pin and assistant picker retained |
| Native P14 settings body preview | Added in this change; persisted local presentation preference, default on; actual R4 list observes it | New Activity regression must execute |
| Native P14 settings archive/trash | Added native settings direct archive/trash links with explicit bucket intent | Main must consume cold/warm bucket intent; new Activity regression unrun |
| Native P14 settings Outbox status | Added IO snapshot of actual R4 pending entries/creates/attachments, conflicts, blocked tags and unsubmitted Quick Add | Compose compilation and Activity regression unrun |

The preview setting stores only a Boolean, never content or credentials. Writes run on IO and report failure; only the R4 list consumes it. Hiding the preview does not change the detail's source or any entry/outbox field. Legacy profiles keep their existing list.

Regression extends the actual paired inbox → native drawer → native settings → inbox Activity test. It toggles preview off, verifies hidden list body after Activity recreation, and then opens the detail to verify the source body remains available. This new test has not been run or compiled locally; previous baseline results do not validate it.

Drift check: no priority, fixed classification, view selector, explicit detail save, version controls, summaries or notifications added. No server routes, Room schema, credentials, signing or publication changes. This slice stops for integrated review before another major interaction task.

Follow-up interaction slice adds a neutral completion checkbox to actual list rows. Swipes reset instead of deleting the row; left swipe opens explicit tag/archive/trash choices. Trash/conflicted rows disable organizing gestures. Batch persistence is per Entry through the existing FIFO writer; partial failure keeps selection with a warning, and each network operation retains its original optimistic-lock and idempotency behavior. The long press voice request is consumed once, uses Profile/Android permission gates and the existing AAC/m4a source importer, and never creates a conversation. Stopping an active recording remains possible if the editor becomes disabled. Trash disables attachment mutations as well as text edits.

Executed: isolated JVM harness compiled actual R4 data sources and ran `P14R4EntrySelectionTest`: **3 passed**, zero skips/failures. Evidence on Cloud: `/workspace/p14r4-evidence/interactions-core.log` and `interactions-core/build/test-results/test/TEST-me.rerere.rikkahub.data.remote.p14.P14R4EntrySelectionTest.xml`. This harness excludes Compose/Activity code. Added but unrun Activity tests cover right/left swipes, long press batch actions, Profile-disabled long press voice, and native date selection/clear (date control integration belongs to the parallel date slice). No full Android compile, emulator or physical microphone acceptance is claimed for these new interactions.

Settings follow-up adds direct archive/trash links to the existing inbox Activity with `EXTRA_ENTRY_BUCKET` (`archive` / `trash`). The integrated Activity/Inbox must consume this extra on cold and warm opens; that wiring is owned by the main integration line, not this commit. Outbox status snapshots actual endpoint-isolated R4 entry/media stores on IO while Settings is STARTED, refreshes every two seconds, hides no failures behind a false zero, and explicitly excludes legacy chat queues. It displays no credential, endpoint or content. Two additional pure summary tests passed in the isolated harness (`interactions-outbox.log`); they distinguish acknowledged work, pending edits/uploads/removals, conflicts, blocked tag protection and unsubmitted drafts. Actual settings/scopes tests were added but not executed.
