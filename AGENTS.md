# AGENTS.md - Nuxeo Labs Folder Drop

## Project Overview

Nuxeo plugin for LTS 2025 that adds drag-and-drop folder import to Nuxeo Web UI, preserving folder hierarchy. Two modules: `nuxeo-labs-folder-drop-core` (Java bundle + Web UI elements) and `nuxeo-labs-folder-drop-package` (Marketplace package assembly).

## Build Commands

```bash
mvn clean install                              # Full build with tests
mvn clean install -DskipTests                  # Build without tests
mvn clean install -pl nuxeo-labs-folder-drop-core  # Core module only
mvn test -pl nuxeo-labs-folder-drop-core       # Run tests only
```

## Architecture

### Two Upload Elements

The plugin ships **two** Web UI elements for file upload, only one active at a time:

1. **`nuxeo-labs-folder-drop`** (default, `display` attribute present) — uploads files sequentially through the Nuxeo server via `this.$.nx.batchUpload()` (JS SDK `Batch` object). Works everywhere.
2. **`nuxeo-labs-folder-drop-s3`** (hidden by default, no `display` attribute) — uses `Nuxeo.UploaderBehavior` so the S3 direct upload provider is used automatically. Shows per-file progress and parallel uploads.

Both elements share all common logic via `FolderDropCommonBehavior` defined in `nuxeo-labs-folder-drop-common.html`. Each element only implements `_uploadFiles()` (returns `Promise<batchId>`) and upload-specific UI/state.

**Switching**: by default the choice is driven by the `org.nuxeo.web.ui.folderDrop.uploadProvider` runtime property (`server` | `s3` | `auto`, default `auto`) — see Runtime Properties below. The rule lives in `FolderDropUtils.useS3Upload()` (`nuxeo-labs-folder-drop-utils.html`), used by the tiny wrapper `nuxeo-labs-folder-drop-button` (declared in the bundle file) and by the inline drop zone, so both always render the same element. `auto` mirrors `Nuxeo.UI.config.s3.useDirectUpload` (the same flag the Web UI S3 addon uses to set its default provider), so the choice always matches the configured upload provider. A developer can still bypass the wrapper by overriding the slot contribution in Studio with a direct reference to `nuxeo-labs-folder-drop` or `nuxeo-labs-folder-drop-s3` (in which case the `display` Polymer boolean attribute — presence = true, absence = false — controls visibility). Without `display`, only the button is missing: the dialog still works, which is what the inline drop zone relies on.

### Shared Behavior Contract

`FolderDropCommonBehavior` provides:
- All shared properties, tree reading, config validation, drag & drop, duplicate check
- Upload orchestration (`_startUpload`): validation chain (`_validateTree`), then `_resolveBeforeUpload()` (`_resolveTypes()`, which includes the server-side subtype check), then `_uploadAndImport(resolvedItems)`: `this._uploadFiles()` → `_withBatchFileIndexes()` → create folders → import files
- Each concrete element must implement `_uploadFiles()` returning `Promise<batchId>`, set `_batchId` as soon as the batch exists (default element: first upload result; S3: `batchStart`) so `_cleanUpBatch()` deletes it after a stop or a failure, and optionally implement `_resetUploader()` for cleanup
- Public API for the inline drop zone: `openDialog()` and `dropEntries(entries)` (reset, config check, open the dialog, then `_processEntries()`). The dialog's own `_onDrop` only extracts the entries (`FolderDropUtils.entriesOf()`) and calls `_processEntries()` too, so both paths share the same checks. The action button calls `openDialog()` too.
- `_readingTree` is a declared property: it drives the "Reading the dropped folders..." indicator (the shared `_busyLabel` spinner, also used while validating and resolving the types) and stays true until the tree preview is built, duplicate check included. `_reset()` increments `_dropSeq`, and `_processEntries()` ignores the result of a read started before (the user can Close during a read and drop again). Upload is disabled and the previous tree hidden while reading.
- Operations are called through `_callOperation(id, params)` (`this.$.nx.operation(id)`), which resolves to the parsed JSON. The templates have no `<nuxeo-operation>` element: do not add one back (it aborts the previous request of the same element; the plugin relies on its own sequence guards).
- `_validateConfig()` reads the limits and filters into one `_config` object. `FolderDropUtils` holds `config(key, default)` (reads `Nuxeo.UI.config`) and the relative path helpers (`isTopLevel`, `parentPath`, `nameOf`, `ancestors`): use them rather than splitting paths by hand.

### Inline Drop Zone (`nuxeo-labs-folder-drop-zone`)

`nuxeo-labs-folder-drop-zone.html`, imported by the bundle. A developer places it in a layout (typically the view layout of a Folderish type, above `nuxeo-document-content`): `<nuxeo-labs-folder-drop-zone document="[[document]]">`. Nothing is contributed by default (Web UI has no slot above the listing).

- It stamps the upload element chosen by `FolderDropUtils.useS3Upload()`, **without** `display`, and calls its `openDialog()` (click, Enter/Space) or `dropEntries()` (drop). No upload or dialog logic in the zone: keep it that way.
- Hidden unless the document is Folderish and has `AddChildren` (same rule as the toolbar button's `nuxeo-filter`).
- The host is `display: flex; flex-direction: column` on purpose: the stamped upload element is `inline-block` and would otherwise add an empty line box.
- The entries and files are read **during** the drop event (the browser empties `dataTransfer` afterwards); the entries stay readable later.
- `handle-files` (off by default): a drop of files only fires `create-document` with `{files}`, which `nuxeo-app` turns into its import dialog, as the content listing does. That dialog imports into `nuxeo-app.currentParent`, NOT into the zone's document, so `_isDisplayedFolder()` compares the two uids and falls back to the "Please drop at least one folder" error otherwise. `currentParent` is not a public Web UI API. Those files bypass all the folder drop rules (limits, filters, chains, event): documented in the README.
- Optional attributes: `with-set-properties`, `handle-files`, `compact` (reflected, drives `:host([compact])`), `icon`, `label`, `hint` (i18n key or text). Styling: `--labs-folder-drop-zone-*` variables and the parts `zone`, `icon`, `label`, `hint`. Any new variable or attribute must be added to the README tables.
- The dialog now lives inside the page content instead of the toolbar. Dialogs in the view layout work in Web UI (e.g. `nuxeo-replace-blob-button`); if one ever shows behind its backdrop, `nuxeo-dialog` has a `reparent` attribute.

### "Set Properties" Editor

`nuxeo-labs-folder-drop-properties.html` holds the optional editor that lets the user choose the document type and set the properties of each **file** before uploading (the Web UI import dialog "Add properties" step, adapted to a tree). Both upload elements mix in `FolderDropPropertiesBehavior` and stamp its right pane, `nuxeo-labs-folder-drop-item-editor`.

- Shown only with the `with-set-properties` Polymer boolean attribute (`withSetProperties`). The default slot contribution in the bundle **sets it**; the wrapper `nuxeo-labs-folder-drop-button` forwards it.
- **Folders are NOT editable**, by design: they stay `Folder` or the callback chain type. Do not add folder editing back.
- Opening the editor calls, in parallel, `FolderDrop.GetSubtypes` (allowed types per container type, see below) and `FolderDrop.ResolveTypes` with **folders only** (`_fetchFolderTypes`), because the types a file can have depend on its folder's type and that folder does not exist yet.
- Allowed file types (`_allowedFileTypes`): allowed in the folder, not `HiddenInCreation`, not in `window.nuxeo.importBlacklist`, not `Folderish`, and having the `file` schema (the blob goes to `file:content`, so `Note` is excluded on purpose).
- The layout is `nuxeo-document-layout layout="import"` bound to an empty document from `GET /id/{target}/@emptyWithDefault?type=X` (same call as Web UI, cached per type in `_emptyDocCache`). `href-base` is resolved to `ui/document/` because this element lives in `ui/nuxeo-labs-folder-drop/`.
- Settings live in `_customizations` (relativePath -> `{type, properties}`), **never on `_items`** (rebuilt by `_resolveTypes`). Always reassign the object, never mutate it, or the tree bindings will not refresh.
- `_customizations[path].properties` holds **only the title and the values the user changed** (`_editedProperties()`, diff against the cached empty document), never the defaults. The REST creation (`JSONDocumentObject.doPost`) fires `emptyDocumentModelCreated` again, then applies the sent properties on top: sending the defaults overwrites per-document values (e.g. a listener calling `Fn.getNextId()` would give every file the same id, since the empty document is fetched once per type). Do not go back to storing the whole `_editorDocument.properties`.
- At upload, `_resolveTypes` sends a `docType` for customized files and for folders (`_presetDocType`); the server keeps them and skips the chain for them, so **the user's choice wins** and the chain runs once per item. `_importFiles` adds the stored properties through `_customPropertiesFor`.
- Async guards: `_syncingSelection` (programmatic `_selectedDocType` changes must not trigger the "user changed the type" observer), `_docLoadSeq` / `_typesRequestSeq` (ignore stale responses), `_navigating` (one store/validate transition at a time). The form is validated (async) when leaving a file, as in Web UI.

### Two Modes of Operation (server-side)

1. **Default (no callback chain)**: Folders become "Folder" documents. Files use FileManager.Import.
2. **With callback chain**: `FolderDrop.ResolveTypes` operation calls the chain per item. Chain sets context variable `FolderDrop_Result` = `{"docType": "..."}`. All documents are then created explicitly. If the chain returns `null` / no `docType`, the server falls back to its default (`FolderDropServiceImpl.resolveDocTypes()`): "Folder" for folders, FileManager.Import for files.

`parseTree()` reads each item once into a `TreeItem` record (defaults applied there: `relativePath` falls back to `name`, a folder has no MIME type and a size of 0). Every check works on that list, and `resolveTypes()` returns the received JSON nodes with their `docType` set. Both chains run through `runChain()`, with a new `OperationContext` per run on purpose: a run must never see the variables set by the previous one.

### Server-Side Filters & Limits

`FolderDropServiceImpl` enforces:
- `MAX_ITEMS = 5000` — hard cap on items per drop (folders + files combined), plus `MAX_TREE_JSON_LENGTH` (4 MB) checked before parsing.
- `validateLimits()` re-checks `maxFiles` / `maxTotalSizeInBytes` server-side.
- `validateFilters()` re-checks hidden files and `mimeTypeDenyPatterns` server-side.
- **These checks are NOT a security control.** Documents are created by the client through the plain REST API, so a client that never calls `FolderDrop.ResolveTypes` bypasses all of them. Never describe them as anti-tampering. Real enforcement needs an `aboutToCreate` listener.
- `validateSubtypes()` (since 2025.9) runs at the end of `resolveTypes()`, once every type is known, see Subtype Check below.

Service exposes `isFilterHiddenFiles()`, `getMimeTypeDenyPatterns()`, `isMimeTypeDenied(String)` for reuse.

### Import Done Event

After every drop (success, partial, or aborted), the server fires the `folderDropImportDone` event (constant `FolderDropService.EVENT_IMPORT_DONE`) via the `FolderDrop.NotifyDone` operation. Event context properties:
- `status` — `"success"`, `"partial"`, `"failure"`, or `"aborted"`
- `parentId` — UUID of the destination container
- `droppedFolderCount`, `droppedFileCount` — what the user dropped
- `createdCount` — what was actually created
- `failedItem`, `failedMessage` — populated when status != success

A test listener (`TestFolderDropListener`) is registered through `test-listener.xml` to verify the contract.

### Stop / Rollback Flow (client + server)

While uploading, a **Stop upload** button is shown. It is implemented as a pause-then-confirm flow on top of the existing per-item promise chain:

- `FolderDropCommonBehavior._onStopClicked()` sets `_stopRequested = true` and opens a confirmation modal.
- Each per-item step in `_uploadFiles()` (default element only), `_createFolders()` and `_importFiles()` runs through `_runStoppable(items, step)`, which calls `_awaitResume()` before each item. That helper resolves immediately if no stop was requested, otherwise returns a Promise that the modal handlers resolve (Resume) or reject with the `_STOP_SENTINEL` (`__FOLDER_DROP_STOP__`).
- `_uploadAndImport()`'s `.catch()` detects the sentinel: it skips the error UI, calls `_rollbackImport()` when `_stopDecision === 'rollback'`, then `_cleanUpBatch()` and `_notifyDone('aborted', null, 'kept'|'rolled-back')`.
- **Top-level UUIDs** (folders and files whose `relativePath` has no `/`) are accumulated in `_topLevelCreatedIds` by `_onDocumentCreated()`, called by `_createFolders` and `_importFiles`. Only those are sent to the server for rollback — Nuxeo cascades the deletion to children.
- **`_stopDecision` (`null` | `'keep'` | `'rollback'`) is the key to correctness.** The user can confirm the modal while an item is still in flight, i.e. when NO `_awaitResume()` promise is pending and there is therefore nothing to reject. `_confirmStop()` records the decision so the next `_awaitResume()` rejects immediately. Without it the dialog hangs forever (modal, ESC disabled, Close disabled). Never make `_onConfirmStop*` rely solely on `_stopReject` being set.
- **S3 element implements `_abortInFlightUpload()`** (called by `_confirmStop()`), which calls `Nuxeo.UploaderBehavior.cancelBatch()` and rejects `_uploadReject` with the sentinel. It no longer overrides `_onConfirmStopKeep` / `_onConfirmStopDelete`.

Server side, `FolderDrop.RollbackImport` performs a **hard delete** (`CoreSession.removeDocuments`, NOT trash). It validates that every passed UUID is a direct child of `parentId` so a tampered client can't ask the server to delete unrelated documents the user can otherwise remove.

### Import Flow (Client-Side)

1. Drop folder(s) onto the drop zone in the dialog, or onto the inline drop zone (which opens the dialog)
2. JS reads tree recursively via `webkitGetAsEntry()` + `readEntries()`
3. On Upload: `FolderDrop.ValidateTree` (validation chain, if any) — rejected or failed means nothing is uploaded
4. `FolderDrop.ResolveTypes` called with the tree JSON, **before the upload** (since 2025.9): callback chain, limits, filters and subtype check. A failure means nothing is uploaded (`_onUploadNotStarted()`, "The import cannot start", no event)
5. Files uploaded to a single batch (method depends on which element is active), then `_withBatchFileIndexes()` copies each `batchFileIndex` from `_items` to the resolved items
6. Folders created top-down via REST API
7. Files imported via FileManager.Import (default) or explicit creation (with callback)

### Callback Chain Contract

- **Input**: parent document (DocumentModel)
- **Parameters** (snake_case — these are the actual constants in `FolderDropService.java`): `name` (String), `is_folder` (boolean), `mime_type` (String), `size` (long), `relative_path` (String)
- **Must set**: context variable `FolderDrop_Result` = JSON string `{"docType": "MyType"}`
- If the chain does not set `FolderDrop_Result`, or sets it without a `docType`, the server falls back to its built-in defaults ("Folder" / FileManager.Import).
- Items received with a non-blank `docType` are **not** passed to the chain and keep their type (`TreeItem.docType()` in `FolderDropServiceImpl`); `validatePresetDocTypes()` checks the type exists and is folderish for a folder.

### Validation Chain Contract (`FolderDrop.ValidateTree`)

- Optional `<validationChain>`, run **once per Upload click, before anything is uploaded**: step 0 of `_startUpload()` (`_validateTree()`), then the types are resolved (`_resolveBeforeUpload()`) and the upload and the rest live in `_uploadAndImport()`. Deliberately NOT inside `ResolveTypes`: the editor calls it with folders only (`_fetchFolderTypes()`), and the validation chain must be able to reject before the callback chain runs.
- **Input**: target container. **Parameters** (snake_case, like the callback chain): `tree_json`, `file_count`, `folder_count`, `total_size`, `max_depth` (1 = top-level only).
- `tree_json` items use the callback chain names (`name`, `relative_path`, `is_folder`, `mime_type`, `size`) plus `title` (effective title) and `doc_type`, present **only when the type is known**: user's choice for a file, `_folderTypes` for a folder (only when the editor was opened). Absent = automatic. The client sends camelCase (`docType`, `title`...), the server converts.
- **Result**: `FolderDrop_ValidationResult` = JSON string `{"rejected": true, "message": "..."}`; not set or `rejected` not true = accepted. `message` goes through `i18n()`, which returns the text itself when it is not a key.
- **Fail closed** (maintainer's decision): chain exception, unknown chain, non-string / invalid JSON result → `NuxeoException`, the client shows "Could not check the import" and does not upload.
- Rejected or failed: `_onUploadNotStarted()` keeps the tree and the "Set properties" settings, re-enables Upload, refreshes the duplicates if a title changed. **No `folderDropImportDone` event** (maintainer's decision: nothing uploaded or created). Stop is hidden during the check and during the type resolution (`_showStopButton`).
- Without a validation chain the server accepts right away (one cheap call per upload). Not a security control.

### Subtypes (`FolderDrop.GetSubtypes`)

`FolderDropService.getSubtypes()` returns `parentType`, `hasCallbackChain`, `parentSubtypes` (via `UITypesConfigurationConstants.computeSubtypes`), `containerSubtypes` (allowed subtypes of every folderish type, filtered by the UI types local configuration found from the drop target, which new descendants inherit) and `types` (facets and schemas of every listed type). It does not filter on facets: the client does. Requires `ADD_CHILDREN`; needs the `nuxeo-platform-types` dependency.

### Subtype Check (`FolderDropServiceImpl.validateSubtypes()`)

- Runs at the end of `resolveTypes()`, once every type is known (default, callback chain, presets). Same rules as `getSubtypes()`, through the shared `getUITypesConfiguration()` / `computeCreatedContainerSubtypes()`: keep them shared so the editor and the check never disagree.
- Checks every folder and every file **with a `docType`** against its container: the drop target for a top-level item, otherwise the type given to its parent folder. A single `NuxeoException` lists all the problems, grouped per rule, `MAX_REJECTED_PATHS_SHOWN` paths each (the client shows the first line, cut at 200 characters): `Folder is not allowed in Tickets: a, b (+2); ...`.
- Files with a null `docType` (FileManager.Import) are **NOT checked**, by design (maintainer's decision, same as the Web UI import): FileManager checks the type it picks itself. Do not add a prediction of the FileManager type: custom importers would make it wrong.
- Also applies to the folders-only call of the editor (`_fetchFolderTypes()`): "Set properties" then fails to open with the message.
- Nuxeo itself only checks subtypes on REST creation when `nuxeo.subtype.restriction.enabled=true` (off by default). Like the other checks, this one is not a security control.

### Extension Point

```xml
<extension target="nuxeo.labs.folderdrop.FolderDropService" point="configuration">
  <configuration>
    <callbackChain>myChainId</callbackChain>
    <validationChain>myValidationChainId</validationChain>
    <filterHiddenFiles>true</filterHiddenFiles>
    <mimeTypeDenyPatterns>application/x-msdownload,application/x-executable</mimeTypeDenyPatterns>
  </configuration>
</extension>
```

All sub-elements are optional and **contributions are merged in registration order** (`FolderDropDescriptor.merge()`): an omitted element keeps the previously contributed value. A contribution that only sets `<callbackChain>` must NOT reset the filters — that regression is covered by `testCallbackChainContributionKeepsDenyPatterns`.

`FolderDropDescriptor` is a Nuxeo `Descriptor` with a single id (`UNIQUE_DESCRIPTOR_ID`): `DefaultComponent` registers every contribution, and `getConfiguration()` (`getDescriptor()`) merges them through `merge()`, which must return a new instance and never modify `this`. Do not add back a hand-made contribution list.

When no contribution provides `filterHiddenFiles` / `mimeTypeDenyPatterns`, the service reads the matching `org.nuxeo.web.ui.folderDrop.*` property from `ConfigurationService` — the exact same source the client reads. There is deliberately no default contribution in `folderdrop-service.xml`, and no `${...}` substitution (that resolves against nuxeo.conf only, which desynchronises client and server).

### Runtime Properties (`folderdrop-properties.xml`)

Four `nuxeo.conf`-overridable properties drive client-side guardrails:

| Property | Default | Purpose |
|---|---|---|
| `org.nuxeo.web.ui.folderDrop.maxFiles` | `500` | Reject the drop if it contains more files |
| `org.nuxeo.web.ui.folderDrop.maxTotalSizeInBytes` | `2147483648` (2 GB) | Reject the drop if total bytes exceed |
| `org.nuxeo.web.ui.folderDrop.mimeTypeDenyPatterns` | (empty) | Comma-separated regex patterns, mirrors the service config |
| `org.nuxeo.web.ui.folderDrop.filterHiddenFiles` | `true` | Silently drop dotfiles client-side |
| `org.nuxeo.web.ui.folderDrop.uploadProvider` | `auto` | `server` \| `s3` \| `auto`. `auto` reads `Nuxeo.UI.config.s3.useDirectUpload` synchronously (same flag the Web UI S3 addon uses) and picks the matching element. |
| `org.nuxeo.folderDrop.rollbackMaxAgeInSeconds` | `3600` | Server-side only. Max age of a doc `FolderDrop.RollbackImport` will hard-delete |
| `org.nuxeo.folderDrop.enforceFiltersOnCreate` | `false` | Server-side only. Enables the global `aboutToCreate` enforcement listener |

Client reads them via `nuxeo-web-ui` config; the server reads the SAME `ConfigurationService` properties, so the two can never disagree. `validateLimits()` / `validateFilters()` re-check them in `FolderDrop.ResolveTypes`.

## OSGI-INF Registration

The `MANIFEST.MF` `Nuxeo-Component` line must list all XML files. Per Nuxeo convention (and the JAR spec), use the multi-line form with a **single leading space** on each continuation line, and ensure the file ends with a **trailing newline** (otherwise the last header is silently ignored):

```
Nuxeo-Component: OSGI-INF/folderdrop-service.xml,
 OSGI-INF/folderdrop-operations.xml,
 OSGI-INF/folderdrop-contrib.xml,
 OSGI-INF/folderdrop-properties.xml
```
If you add a new XML contribution, you **must** add it to both `MANIFEST.MF` and the corresponding OSGI-INF directory.

If you add a new automation operation Java class, register it in `OSGI-INF/folderdrop-operations.xml`. Currently registered: `FolderDropResolveTypesOp`, `FolderDropNotifyDoneOp`, `FolderDropRollbackImportOp`, `FolderDropGetSubtypesOp`, `FolderDropValidateTreeOp`.

## Security Model

Every operation checks `ADD_CHILDREN` on the parent through `FolderDropPermissions.checkAddChildren()`: use it in any new operation.

- `FolderDrop.ResolveTypes` requires `ADD_CHILDREN` on the parent.
- `FolderDrop.ValidateTree` requires `ADD_CHILDREN` on the parent. Like the filters and limits, the validation chain is NOT a security control: a client that never calls it bypasses it.
- `FolderDrop.GetSubtypes` requires `ADD_CHILDREN` on the parent.
- `FolderDrop.NotifyDone` requires `ADD_CHILDREN` on the parent and validates `status` against `FolderDropNotifyDoneOp.VALID_STATUSES`.
- `FolderDrop.RollbackImport` hard-deletes (no trash). Every id must be a direct child of `parentId`, created by the caller, and younger than `org.nuxeo.folderDrop.rollbackMaxAgeInSeconds` (default 3600). Deletion is chunked (`DELETE_CHUNK_SIZE`).
- `FolderDropEnforcementListener` (`OSGI-INF/folderdrop-listeners.xml`) is the ONLY real enforcement point. It is registered but inert unless `org.nuxeo.folderDrop.enforceFiltersOnCreate=true`, and it is **global** once enabled (aboutToCreate says nothing about which feature triggered the creation). To abort a creation from an inline listener you MUST call `event.markRollBack(msg, error)` **and** `event.markBubbleException()` before throwing — `EventServiceImpl.fireEvent` swallows RuntimeExceptions otherwise.

## Code Style

- Java: All dependencies `<scope>provided</scope>` except test deps.
- Web UI: Polymer 2 hybrid syntax (Nuxeo Web UI LTS 2025).
- Web UI JS comments: Use `/* ... */` only for chapter/topic separators. For comments of 3 lines or less, use `//` on each line. For 4+ lines, use `/* ... */`.
- i18n: Always provide both `messages.json` and `messages-fr.json`. `deployment-fragment.xml` appends `messages.json` and `messages-fr.json` to the Web UI files of the same name, **and additionally appends `messages-fr.json` into `messages-fr-FR.json`** — that third line is deliberate, see Key Pitfalls.

## Key Pitfalls

- `deployment-fragment.xml` must APPEND i18n files, never overwrite — and it **must keep appending to `messages-fr-FR.json`**. Do not "simplify" that line away; removing it is a regression that has already been made once.
  - Web UI's own `deployment-fragment.xml` (in `nuxeo-web-ui-<version>.jar`) copies `messages-fr.json` to `messages-fr-FR.json` and `messages-fr-CA.json` — a fallback for region-qualified locales — and that copy runs **before** our appends (ordering guaranteed by `<require>org.nuxeo.web.ui</require>`). So a plugin that only appends to `messages-fr.json` leaves `fr-FR` browsers, the default in France, showing its own labels as raw i18n keys.
  - `AppendCommand` JSON-merges when the destination exists and is non-empty, which is always the case here. It only does a raw byte append (and creates the file) when the destination is missing — that is what makes appending to a locale Web UI does *not* ship dangerous. `fr-FR` is shipped, so appending to it is safe.
  - `XHRLocaleResolver` loads exactly ONE locale file and falls back to `messages.json` only on HTTP 404. There is **no per-key fallback**: a key absent from the loaded file renders as the key itself.
  - `messages-fr-CA.json` is deliberately not covered (decision taken 2026-09; only `en` and `fr` are maintained).
- `webkitGetAsEntry()` API requires calling `readEntries()` in a loop until it returns an empty array (batched reading).
- **Nested selections are dropped twice**: a Finder list view with an expanded folder drops one entry per selected line, i.e. the folder AND each selected item inside it, read again at the top level (`fullPath` is `/name`, the real path is never exposed). `_skipNestedDuplicates()` (called by `_readEntriesRecursively()`) skips a top-level item identical to an item inside another dropped folder (`_dropSignature()`: name, size, `lastModified`, type; for a folder, its whole content), then rebuilds `files` and `fileIndex`. It is a heuristic by design (agreed with the maintainer): an exact copy dropped next to its folder is skipped too, documented in the README, and **no message is shown to the user**. `getAsFileSystemHandle()` + `isSameEntry()` would be exact but is Chromium-only: deliberately not used.
- Use `X-Batch-No-Drop: true` header when importing multiple files from the same batch (default element only — the S3 element doesn't need it because the upload is already complete before import).
- Folders must be created top-down (parent before child) sequentially.
- **Default element (`nuxeo-labs-folder-drop`)**: uses `this.$.nx.batchUpload()` directly (JS SDK Batch). `result.blob.fileIdx` maps 1:1 to position in `_fileObjects`. Sequential upload, proven and reliable.
- **S3 element (`nuxeo-labs-folder-drop-s3`)**: uses `Nuxeo.UploaderBehavior` mixed in via `behaviors`. Requires `this.connection = this.$.nx` in `attached()`. Overrides `_uploadStarted`, `_uploadFinished`, `_uploadProgressUpdated` from UploaderBehavior to track progress and map `fileIdx` → `_items[].batchFileIndex`; each override first calls the original (`Nuxeo.UploaderBehavior._uploadStarted.call(this, file)`, `Nuxeo.UploaderBehavior` being the plain behavior object): never copy its body. The S3 provider assigns `file.index` sequentially, matching `_fileObjects` order.
- **S3 empty mime type workaround**: The `webkitGetAsEntry()` API may not populate `file.type` for uncommon extensions (`.psd`, `.ai`, `.indd`, etc.). An empty `ContentType` causes a server-side NPE in `S3DirectBatchHandler.completeUpload()` (`getMimeType()` calls `Objects.requireNonNull`). The S3 element uses `Object.defineProperty(file, 'type', { value: 'application/octet-stream' })` to shadow the read-only `File.type` before uploading. This is safe because `FileManager.Import` selects the importer based on the **filename extension**, not the blob mime type, and Nuxeo's `MimetypeRegistry` re-detects the correct mime type when persisting.
- **S3 upload failure handling**: on `uploadInterrupted` the matching `_items` entry is flagged `uploadFailed = true`, and **`_withBatchFileIndexes()` drops those files after the upload**, before `_createFolders()`. The types are resolved before the upload, so `resolvedItems` (rebuilt from the server response) carry neither `batchFileIndex` nor `uploadFailed`: both are read from `_items`, matched by `relativePath`. A filter applied in `_importFiles` alone would be dead code.
- **Never default `batchFileIndex`**: `_importFiles` throws when it is missing. Defaulting to `'0'` silently attaches another file's blob to the document.
- **`fileIdx` type differs per provider**: the S3 provider passes a `number` (`file.index`), `DefaultUploadProvider` passes a `string` (`BatchBlob.fileIdx`, e.g. `'0'`). Always go through `_normalizeFileIdx()` before comparing with the numeric `item.fileIndex` or indexing `_fileObjects`; send the provider's raw value to the server.
- **Polymer boolean attributes**: `display` is controlled by attribute presence. `<element display>` = true, `<element>` = false. Never use `display="false"` — that sets it to the string `"false"` which is truthy.
- **Stop / Rollback**: Both element templates must declare the stop confirmation modal markup. A new per-item async step in `FolderDropCommonBehavior` (e.g. another phase between upload and creation) must run through `_runStoppable()` so Stop keeps working in that phase. The `_rollingBack` flag drives the spinner shown while server-side rollback is in flight (set by `_confirmStop('rollback')`, cleared by `_finishStopAndClose()`); `_stopDecision` carries the user's modal choice (keep vs delete) into `_uploadAndImport`'s catch handler. `_clearStop()` is the one place that forgets a stop request (Resume, new run, success), and `_showStoppingHint` is computed from `_stopRequested && _uploading`: never set it. All i18n keys must stay in sync between `messages.json` and `messages-fr.json` (69 keys today; check with a diff of the key sets, not by eye).
- **Duplicated templates**: the tree, the editor pane and the buttons are duplicated in `nuxeo-labs-folder-drop.html` and `nuxeo-labs-folder-drop-s3.html`. Change both, then diff the two dialog sections.

## Version Info

- Nuxeo parent: 2025.24
- Plugin version: 2025.10.0-SNAPSHOT
- Target platform: Nuxeo LTS 2025

## Release Process

Run the `nuxeo-release-plugin` command
