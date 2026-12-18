# Possible Improvements

Ideas and strategies for future versions of `nuxeo-labs-folder-drop`.

## Already Implemented

The following ideas were implemented and are no longer "possible improvements":

- **Transaction / rollback on error** — shipped as the Stop flow plus the `FolderDrop.RollbackImport`
  operation (server-side rollback of the top-level created UUIDs, cascaded by Nuxeo).
- **Collapsible tree preview** — shipped: every non-empty folder has a chevron, Alt/Option-click
  applies the state recursively.
- **Server-side enforcement of the filters** — shipped as the opt-in `FolderDropEnforcementListener`
  (`org.nuxeo.folderDrop.enforceFiltersOnCreate`, disabled by default and repository-wide once on).
- **Choose the type and set the properties of files** — shipped as the "Set properties" editor
  (`with-set-properties` attribute, `FolderDrop.GetSubtypes` operation).

## "Set Properties" Editor: Follow-ups

Ideas that were left out of the first version of the editor:

- **Upload while editing** — the Web UI import dialog uploads the files as soon as they are dropped, so
  the user fills the properties while the upload runs. Here the upload starts on **Upload**. Starting it
  when the editor opens would save time on large drops, but the Stop / rollback flow and the batch
  cleanup (the user may still cancel) would have to handle a batch that exists before the import starts.
- **Multi-selection** — Shift/Ctrl-click several files in the tree and edit them at once. "Apply to..."
  covers the common cases (same folder, subtree, same extension, all files).
- **Undo "Apply to..."** — it overwrites the settings of the targets, as "Apply to all" does in Web UI.
- **Note** — files can not be created as `Note`: the blob is always stored in `file:content` and `Note`
  has no `file` schema. Supporting it means storing the text content in `note:note` instead.

## Duplicate Handling Strategies

Currently, when dropped items have the same title as existing children of the target document, the plugin shows a warning but always creates new documents (the "Create" strategy). Future versions could offer additional strategies as a user-facing choice in the dialog (similar to Nuxeo Drive's Direct Transfer):

- **Create** (current) — always create new documents, even if same title exists
- **Reject** — refuse the import if any top-level item already exists
- **Merge** — reuse existing folders by title match, create only missing subfolders, import files into existing or new folders
- **Replace** — delete the existing item and its children, then create the new one (destructive — requires careful UX)

## Enrich `folderDropImportDone` Event with Created Document UUIDs

The `folderDropImportDone` event currently provides counts and the parent document ID. A future version could enrich the event context with the UUIDs of all created documents, allowing listeners to act on the exact documents that were imported (e.g., start a workflow, apply metadata, trigger processing).

This would require the client to collect all document UUIDs during creation (some are already tracked in the `pathToId` map for folders) and pass them back to the `FolderDrop.NotifyDone` operation as an additional parameter.

## Shared Dialog Element

The two upload elements (`nuxeo-labs-folder-drop` and `nuxeo-labs-folder-drop-s3`) duplicate ~60 lines of identical dialog HTML (drop zone, tree preview, warnings, progress phases, messages, buttons). A shared `nuxeo-labs-folder-drop-dialog` element could own this markup and all associated properties, with each outer element reduced to just the action button and its `_uploadFiles()` implementation. This would eliminate the risk of changing the dialog UI in one element and forgetting the other.

However, this adds significant complexity: property forwarding or event wiring between parent and child elements, Polymer 2 slot/binding constraints, and harder debugging. Given the duplication is purely declarative HTML with no logic, the trade-off may not be worthwhile unless a third upload variant is added.

## Validation Callback Chain (Whole-Tree)

The existing per-item callback chain (`callbackChain`) resolves document types one item at a time, with no visibility into the overall tree. A second, optional callback chain could run **after** type resolution but **before** the result is returned to the front-end, receiving the entire resolved tree as input.

**Purpose:** Apply business rules that require whole-tree context — e.g., reject imports exceeding a file count or total size, enforce naming conventions across the tree, require certain file types to be present, or validate folder depth.

**Server-side contract:**
- **Input**: the parent document (DocumentModel)
- **Parameters**: `treeJson` (String) — the full resolved tree JSON (with `docType` already populated)
- **On accept**: return the tree unchanged (or don't set any result variable)
- **On reject**: set context variable `FolderDrop_ValidationResult` = JSON string `{"rejected": true, "message": "Reason for rejection"}`

**Implementation:**
- New optional configuration element in the extension point: `<validationChain>myValidationChainId</validationChain>`
- Called in `FolderDropServiceImpl.resolveTypes()`, after `resolveDefaults()` or `resolveWithCallback()`, before returning
- If rejected, the operation returns the rejection message instead of the resolved tree
- Front-end change: `_resolveTypes` checks for a rejection response and displays the message as an error, aborting the import

**Trade-offs:** Adds a new extension point and contract to document/maintain. The per-item callback chain could partially cover some validation cases (by returning an error-like docType), but cannot handle cross-item rules. Worth implementing only if whole-tree validation is a real requirement.

## Inline Drop Zone Element

Add a lightweight `nuxeo-labs-folder-drop-zone` element that provides a small, always-visible drop target the user can place anywhere in a Folderish document layout. On drop, it delegates to the existing upload element, which opens its dialog with tree preview, progress, and the full import flow.

* **Approach — reuse, not duplication:**

Rather than duplicating upload/dialog logic, the existing elements (`nuxeo-labs-folder-drop` / `nuxeo-labs-folder-drop-s3`) gain two small additions:

1. **`noButton` property** (Boolean, default `false`) — when `true`, hides the action button. The element sits invisible, waiting to be triggered externally.
2. **`dropEntries(entries)` public method** — receives an array of `FileSystemEntry` objects and runs the full flow (tree reading, validation, dialog display, upload, import). The existing `_onDrop` handler is refactored into a thin wrapper: it extracts entries from `e.dataTransfer.items`, then calls `this.dropEntries(entries)`. This refactoring lives in `FolderDropCommonBehavior`, so both elements get it automatically.

* **The zone element itself is minimal (~30-40 lines of template + logic):**

  - A small styled strip/card ("Drop folders here" + icon) with drag-over highlight
  - A `target` property referencing the upload element
  - On drop: extract entries from `e.dataTransfer.items`, call `this.target.dropEntries(entries)`
  - No behavior mixin, no dialog, no upload logic

* **Usage in a custom layout (Studio Designer):**

```html
<nuxeo-labs-folder-drop id="folderDrop" no-button display document="[[document]]">
</nuxeo-labs-folder-drop>
<nuxeo-labs-folder-drop-zone target="[[$.folderDrop]]">
</nuxeo-labs-folder-drop-zone>
```

For S3, the user simply swaps `nuxeo-labs-folder-drop` for `nuxeo-labs-folder-drop-s3`. The zone element stays the same.

* **Backward compatibility:**

noButton` defaults to `false`, and `dropEntries()` is just an unused method if the zone is never loaded. Existing behavior is 100% unchanged.

* **No server-side changes required**
