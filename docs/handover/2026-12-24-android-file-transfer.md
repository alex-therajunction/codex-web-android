# Android file upload and download handover

## Scope

The Android client now supports uploading local files into conversations and downloading server files or message attachments without broad storage permissions.

## Upload flow

- The composer paperclip opens Android's `OpenMultipleDocuments` system picker.
- `LocalDocuments.kt` reads the selected document through `ContentResolver`, resolves its display name and MIME type, and enforces 20 MiB per file, 25 MiB total, and 10 attachments per draft.
- Pending attachments are stored by composer draft key so switching threads does not leak files between drafts. Removing a chip removes the file before submission.
- `AppServerRepository.persistAttachments` writes each file through app-server:
  - `fs/createDirectory` with `{ path: "<CODEX_HOME>/attachments/<UUID>", recursive: true }`
  - `fs/writeFile` with `{ path: "<CODEX_HOME>/attachments/<UUID>/<sanitized-name>", dataBase64 }`
- Thread creation, `turn/start`, and `thread/queue/add` receive the official `# Files mentioned by the user:` text envelope. No private file input block is added.
- Message history parses the same envelope back into `FileAttachment` chips and hides the internal envelope from the visible request text. Older inline `image` and `localImage` inputs remain readable.

## Download flow

- **More → Files** opens a native browser over the current thread/project directory using `fs/readDirectory`.
- Folder rows navigate by absolute server path. File rows issue `fs/readFile` with that path.
- Downloading a message attachment uses its server path. Older inline image attachments can be saved directly from their Base64 payload. Relative paths resolve against the selected thread's working directory.
- The app launches `ACTION_CREATE_DOCUMENT` with a sanitized filename and the file MIME type. The returned document URI receives the decoded bytes through `ContentResolver`.
- Both text and binary files use the same path; there is no preview size limit on downloads.

## Protocol and compatibility

- `initialize.codexHome` and `initialize.platformFamily` are captured from the app-server handshake. Upload paths use `/` on Unix and `\` on Windows.
- Filenames are reduced to a basename and invalid filesystem/control characters are replaced before app-server writes or Android save prompts.
- The files-mentioned parser accepts Unix, Windows, absolute, and relative paths while preserving compatibility with queued submissions created by Codex Web.
- All remote file access remains on `fs/*`; no new HTTP file endpoint or WebView file access is introduced.

## Verification

- Unit coverage checks exact envelope formatting, multi-file and Windows-path parsing, history attachment restoration, inline image decoding, filename sanitization, binary Base64 round trips, file-list ordering, composer draft separation, `fs/createDirectory`/`fs/writeFile` ordering, `turn/start`, `thread/queue/add`, relative `fs/readFile`, and codex-home initialization.
- `./gradlew :app:testDebugUnitTest --no-daemon`: 116 tests, 0 failures.
- `./gradlew :app:lintDebug --no-daemon`: passed with no lint errors.
- `./gradlew :app:assembleRelease --no-daemon`: signed-local release APK built successfully.
