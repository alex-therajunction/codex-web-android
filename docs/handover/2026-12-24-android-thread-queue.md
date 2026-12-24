# Android Thread Queue Handover

## Scope

The Android client now uses `codex app-server`'s persisted thread queue for plain-text follow-up messages submitted while a turn is active. Queue ownership matches Codex Web's `thread/queue/*` contract, so queues survive Android process death and remain consistent across web and Android clients viewing the same thread.

Web reference:

- `codex-web/docs/handover/2026-12-24-thread-queue-persistence.md`
- `codex-web/src/codex-web/thread-queue-adapter.ts`
- `codex-web/src/codex-web/AppServerProvider.tsx`

## Protocol

- `thread/queue/add` accepts `{ threadId, input, clientUserMessageId }` and returns `{ queuedSubmission }`. Android generates one UUID for each plain-text submission and sends the same shape as `turn/start` for its text input.
- `thread/queue/list` accepts `{ threadId, cursor, limit }` and returns `{ data, nextCursor }`. Android follows `nextCursor` until exhausted and stops repeated cursors.
- `thread/queue/delete` accepts `{ threadId, queuedSubmissionId }` and returns `{ deleted }`.
- `thread/queue/changed` carries `{ threadId }` and triggers a new `thread/queue/list` request.

## State and lifecycle

- `AppServerSnapshot.queuedSubmissionsByThreadId` stores validated submissions per thread; `selectedQueuedSubmissions` drives the composer banner.
- Queue rows are hydrated after `thread/resume` in `openThread`, which also covers reconnects because reconnect calls `connect(..., preferredThreadId = selectedThreadId)` and resumes the selected thread.
- Each thread has a monotonic list-request sequence. A response updates state only if no newer list request has started for that thread.
- Active-turn sends call `thread/queue/add`. A failed add leaves the composer draft intact and reports the request error. Android never locally drains a server-backed submission.
- Cancellation calls `thread/queue/delete`; `deleted = false`, transport errors, and RPC errors are surfaced to the user. The row remains until the server confirms removal or a refresh reconciles the queue.
- `parseChatItem` retains `userMessage.clientId`. When a drained turn or item carries the queued submission's `clientUserMessageId`, the matching queue row is removed immediately. Existing item-id upserts prevent repeated `turn/started`, `item/started`, and history hydration from duplicating the transcript message.
- Queue refreshes are diagnostics-only when automatic hydration fails, so an unavailable queue endpoint does not break thread opening. Explicit add and delete operations propagate failures.

## UI

- The existing composer queue banner renders server submissions, including plain text, file-envelope text, local images, images, skills, and mentions.
- Each row exposes a cancel action with a pending spinner and a disabled duplicate-tap target while deletion is in flight.
- Request failures and `deleted = false` are shown through the app's existing error snackbar.

## Boundaries

- Android currently submits only plain-text follow-ups. Queue rows created by web with attachments, skills, or mentions are still parsed and displayed and can be cancelled from Android.
- App-server owns draining. Android does not call `thread/queue/start` or recreate a turn from a listed queue item after reconnect.
- If app-server restarts behind an interrupted turn, the persisted submission remains listed after resume, matching upstream app-server behavior.

## Verification

- Unit coverage checks submission parsing, display-envelope fallbacks, cursor pagination, repeated-cursor protection, queue state upserts/removals, notification parsing, and stale-list rejection.
- Repository integration coverage checks resume hydration, stable `clientUserMessageId`, `thread/queue/add`, `thread/queue/delete`, `deleted = false`, RPC failure, `thread/queue/changed`, stale response ordering, and absence of local `turn/start` draining.
- Reducer coverage checks that a drained `userMessage` clears its queued row by `clientId` without inserting a duplicate transcript item.
- 2026-12-24: `./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleRelease -PversionName=0.1.28 -PversionCode=48 --no-daemon` passed with 108 unit tests, zero failures, lint passing, and a signed-local release APK built.
