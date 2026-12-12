# P14R4 Android interaction check

Baseline: Android `d21da38d`; canonical R4 requirement sections 3.1–3.3.
This is a source audit, not Android runtime acceptance.

| Requirement | Baseline implementation | Remaining acceptance |
| --- | --- | --- |
| Right swipe pin / left swipe tag, archive, trash | Detail menu supports these mutations; list rows only click | List gestures missing |
| Long press multi-select | No list selection state | Missing |
| FAB short Quick Add / long voice | Text Quick Add entry; four media controls in editor | FAB and long press voice missing |
| Detail due date and quiet save | Title/body durable quiet save; date absent from Android DTO/store | Date model, outbox and editor missing |
| Image lightbox / audio playback / remove | `P14R4Inbox.openMedia`, image Dialog and durable media removal | Device/runtime media acceptance still required |
| Native drawer all / Entry / free filters | Native drawer exposes R4 scope filters | Remote continuation handled separately; local pin and assistant picker retained |
| Native P14 settings body preview | Added in this change; persisted local presentation preference, default on; actual R4 list observes it | New Activity regression must execute |
| Native P14 settings archive/trash | Entry list has archive/trash menu; settings only management link | Direct settings links missing |
| Native P14 settings Outbox status | Enqueue/retry text only | Actual counts/conflicts/status missing |

The preview setting stores only a Boolean, never content or credentials. Writes run on IO and report failure; only the R4 list consumes it. Hiding the preview does not change the detail's source or any entry/outbox field. Legacy profiles keep their existing list.

Regression extends the actual paired inbox → native drawer → native settings → inbox Activity test. It toggles preview off, verifies hidden list body after Activity recreation, and then opens the detail to verify the source body remains available. This new test has not been run or compiled locally; previous baseline results do not validate it.

Drift check: no priority, fixed classification, view selector, explicit detail save, version controls, summaries or notifications added. No server routes, Room schema, credentials, signing or publication changes. This slice stops for integrated review before another major interaction task.
