# Detail deadline candidate

Readback: canonical P14R4 §3.2 includes optional `due_at` and implicit quiet
saving. This change adds that field to the existing device Entry DTO, local durable
draft and version-guarded PATCH. Removing a deadline sends `clear_due_at: true`;
leaving it unchanged sends neither field. No server timestamp is invented.

`P14R4DueDateControl` opens the Android date picker and emits the chosen day's
start in the device's current time zone, including its actual UTC offset. It has a
clear action and no Save button. Its owner must call the existing FIFO Entry
writer, schedule durable delivery and disable changes for trashed/conflicted rows.
The control does not alter title, body, attachment ownership or conversation IDs.

The core tests cover offline/restart identity, exact `expected_updated_at`, explicit
clearing, frozen 409 drafts and edits made while an ACK/tag request is in flight.
They also check request serialization and reject local date strings lacking an
offset. They do not compile or run the Android date picker; Activity integration
and device locale/time-zone UX require Android acceptance.
