# Android routines

## Scope

The native client now exposes the Codex Web bridge's scheduled routines from **More → Routines**. Routine state and execution remain server-owned; Android never runs a local timer or stores routine definitions in preferences.

## Product behavior

- The dialog lists each routine with its schedule, project, enabled state, next run, and latest run status.
- The editor creates and updates one-time, anchored interval, and weekly schedules. Weekly schedules use the device's current IANA time zone for new routines and retain an existing routine's stored time zone when edited.
- Model choices come from the connected app-server's model catalog. An empty selection sends `model: null` so the bridge uses the app-server default.
- A routine can be paused or resumed, run immediately, deleted after confirmation, and opened in its persistent Codex thread.
- The list refreshes every ten seconds while the dialog is open and immediately after a successful mutation. The bridge's revision value is sent on edits, toggle, and delete, so concurrent changes fail rather than overwriting another client's update.

## Protocol boundary

- `Routines.kt` defines the bridge contract for `bridge/routine/list`, `create`, `update`, `delete`, and `runNow`.
- Create and update requests match Codex Web's schedule objects, including `anchorAt` for intervals and `days`, `time`, and `timezone` for weekly schedules.
- Responses preserve the server's run order and pair each routine with its newest run record.
- Schedule and field validation happens before RPC requests, while the bridge remains authoritative for ownership, persistence, execution, and cross-client conflicts.
- A mutation is reported as accepted once its RPC succeeds, even if the subsequent list refresh fails. This prevents a completed create from being retried and duplicated while the refreshed list is unavailable.

## Lifecycle integration

- The polling job starts when the dialog opens and stops on close, sign-out, session expiry, reconnection, and ViewModel cleanup.
- Mutations are serialized, and the UI rejects a second action while one is in progress.
- Opening a routine thread closes the dialog and uses the existing `thread/resume` flow with its normal project selection and history hydration.

## Verification

- `./gradlew :app:testDebugUnitTest --no-daemon`: 120 tests, 0 failures.
- `./gradlew :app:lintDebug --no-daemon`: passed with no lint errors.
- `./gradlew :app:assembleRelease --no-daemon`: release APK built successfully.
