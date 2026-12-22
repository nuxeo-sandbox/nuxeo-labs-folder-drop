# nuxeo-labs-folder-drop

## TL;DR

Drag-and-drop folder import for Nuxeo Web UI (LTS 2025):

* Drop folders from your desktop onto any Folderish document to create the full hierarchy in Nuxeo.
* Supports:
  * S3 direct upload
  * Configurable file filtering
  * Custom document type resolution via callback chain
  * Optional validation chain that can reject an import before anything is uploaded
  * Server-side event on completion.
  * Users can optionally choose the document type and set the properties of each file before uploading (**Set properties**, like the Web UI import dialog).
  * Includes a Stop button that pauses the import and lets the user keep or permanently delete what was already created.
  * Optional [inline drop zone](#inline-drop-zone) to place in a document layout, so users can drop folders directly on the page.

> [!IMPORTANT]
> This plugin is not for mass import. See [Scope and Use Cases](#scope-and-use-cases).

> [!IMPORTANT]
> This is a **Nuxeo Presales Sandbox plugin**: it is not part of the Nuxeo Platform and it is **not
> supported**. If you need the feature, **we strongly recommend that a Nuxeo Partner forks the code
> and takes ownership** (tuning, maintenance, support).

## Description

A Nuxeo LTS 2025 plugin that adds **drag-and-drop folder import** to [Nuxeo Web UI](https://doc.nuxeo.com/nxdoc/web-ui/), preserving the folder hierarchy. Users can drop one or more folders from their desktop (Mac, Windows) and the plugin creates the corresponding Nuxeo documents — folders and files — mirroring the original structure.

The plugin adds a **"Drop Folder..."** button on every Folderish document in Nuxeo Web UI (Workspace, Folder, etc.). Clicking it opens a dialog where folders can be dragged and dropped from the desktop. A developer can also place an [inline drop zone](#inline-drop-zone) in a document layout.

## Usage

### 1. Open the Drop Folder Dialog

Navigate to any Folderish document (Workspace, Folder, etc.) and click the **folder icon** button in the document actions toolbar.

### 2. Drop Folders

Drag one or more folders from your desktop into the drop zone...

<img src="README-Images/01-Drop.png" alt="Drop Folder(s)" width="400">

...the plugin reads the full tree recursively and displays:

- A **tree preview** showing the folder/file hierarchy. Each non-empty folder has a chevron to collapse/expand its content. Hold **Alt** (Option on macOS) while clicking the chevron to collapse or expand the folder and all its descendants in one shot.
- A **summary** with the number of folders, files, and total size (e.g., "3 folder(s), 12 file(s), 45.2 MB")

<img src="README-Images/02-CheckAndUpload.png" alt="Check preview" width="400">

> [!NOTE]
> In a Finder list view, expanding a folder and selecting it with its content drops the folder **and** each selected item inside it. The plugin imports these items only once, inside their folder. Browsers do not give the real location of dropped files, so an item dropped at the top level is skipped when it is identical to an item inside another dropped folder: same name, size, modification date and type (and same content for a folder). As a consequence, in the rare case where you drop a folder together with an exact copy of one of its files taken from somewhere else, that copy is only imported inside the folder.

### 3. Set Properties (Optional)

Click **Set properties** to choose the document type and set the properties of the files before uploading, like the **Add properties** step of the Web UI import dialog. The dialog widens and shows two panes:

- **Left, the tree.** Click a file to edit it. Each file shows its type: "Auto" until you choose one, customized files are highlighted. Folders show their type ("Folder", or the type returned by the [callback chain](#callback-chain)) and cannot be edited.
- **Right, the editor:**
  - **Document type**: "Automatic (decided at import)", which is the [default behavior](#default-behavior), or one of the types allowed in the file's folder.
  - The properties, displayed with the type's **import layout** (`nuxeo-<type>-import-layout`), the same layout the Web UI import dialog uses. The title is pre-filled with the file name.
  - **Previous / Next** go through the files in tree order. **Enter** in a text field goes to the next file.
  - **Apply to...** copies the type and the properties of the current file to the files of the same folder, the files of the same folder and its subfolders, all the files with the same extension, or all the files. Each file keeps its own title. Files whose folder does not accept the type are skipped, and a message gives the count.
  - **Reset** returns the file to "Automatic".

<img src="README-Images/09-SetProperties.png" alt="Set properties editor" width="800">

**Apply to...** offers the scopes that make sense for the current file:

<img src="README-Images/10-SetProperties-ApplyTo.png" alt="Apply to" width="800">

As in Web UI, the form is validated when leaving a file (selecting another one, Previous/Next, Apply to..., Back, Upload): required fields must be filled. **Back** returns to the compact view and keeps the settings (customized files still show their type in the tree). **Upload** can be clicked from either view.

<img src="README-Images/11-SetProperties-Back.png" alt="Back to the compact view" width="450">

The types offered for a file are:

- allowed in its folder: the drop target, or the type of the new folder. The UI types [local configuration](https://doc.nuxeo.com/nxdoc/local-configuration/) of the drop target is honored, since new folders inherit it;
- not hidden in creation (`HiddenInCreation` facet), not in the Web UI import blacklist (`window.nuxeo.importBlacklist`), and not folderish;
- having the `file` schema, because the file is stored in `file:content`. So `Note` is not offered.

A ⚠️ is displayed on "Automatic" files whose folder does not accept `File` documents: `FileManager.Import` checks the allowed subtypes and the import could fail. Choose a type for them. When a callback chain is configured, the warning says so: the chain may still set a type the folder accepts.

> [!NOTE]
> Only files can be customized. Folders are always created as `Folder`, or with the type returned by the callback chain.

> [!NOTE]
> Only the title and the properties the user changed are sent when the documents are created. Default values, including those set by an `emptyDocumentModelCreated` listener, are computed again by the server for each document. So a listener using `Fn.getNextId()` gives each document its own value, even after **Apply to...**. The value displayed in the editor is only a preview.

The **Set properties** button is displayed by default. To hide it, override the button contribution without the `with-set-properties` attribute, see [Customizing the Action Button](#customizing-the-action-button).

### 4. Upload

Click **Upload** to start the import. Before anything is uploaded, the import is checked: first by the [validation chain](#validation-chain) if one is configured ("Checking the import..."), then the server resolves the document types and checks that each one is [allowed in its container](#allowed-document-types). If the import is rejected, nothing is uploaded or created, the reason is displayed, and the tree and the **Set properties** settings are kept. The dialog then shows progress through each phase:

1. **Resolving document types** — An indeterminate progress bar is shown while the server resolves the document types, with the [callback chain](#callback-chain) if one is configured
2. **Uploading files** — Files are uploaded to a batch on the server, with a progress bar showing the count (e.g., "Uploading files... (5/12)"). The name and size of the file currently being uploaded are displayed below the progress bar. For large files (> 10 MB), an additional animated progress bar indicates the upload is still in progress.
3. **Creating documents** — Folders and files are created in Nuxeo, with a combined progress bar (e.g., "Creating documents... (8/15)")

Each completed phase shows a checkmark (for the document types, only when the callback chain returned types).

<img src="README-Images/03-UploadRunning.png" alt="Upload Running" width="700">

### 5. Done

Once the import completes, a success message is displayed. Clicking **Close** refreshes the current view to show the newly imported documents.

<img src="README-Images/05-Result.png" alt="Upload Done" width="500">

### Stopping an Upload

While the upload is in progress (during file upload, folder creation or file import) a **Stop upload** button is shown next to Cancel/Close. Clicking it pauses the workflow as soon as the current item finishes (a "Stopping after the current item finishes..." hint is shown), and opens a confirmation dialog with 2-3 choices, depending on the context of the cancel request:

   - **Resume upload** — clears the stop request and the import continues from where it paused.
   - **Cancel upload** *(only shown if no document was created)*
   - **Stop and keep imported items** *(only shown if at least one document was already created)* — aborts the import. Any folder or file already created in Nuxeo **remains in the system**. The temporary upload batch on the server is cleaned up.
   - **Stop and permanently delete imported items** *(only shown if at least one document was already created)* — aborts the import **and** permanently removes (NOT trash) every top-level item that was created so far. Nuxeo cascades the deletion to all children automatically. This is **irreversible**. Implemented by the `FolderDrop.RollbackImport` operation — see [Server-Side API](#server-side-api).

<img src="README-Images/08-StopImport.png" alt="Stop confirmation dialog" width="700">

Notes:

- For the S3 direct upload variant, confirming a stop during the parallel upload phase cancels the in-flight S3 batch immediately (multipart parts left over are cleaned up by the S3 lifecycle rules already required by the Nuxeo S3 addon).
- The `folderDropImportDone` event is still fired with `status = "aborted"` so server-side listeners can react (audit log, cleanup, notification, etc.). The `failedMessage` field carries either `"kept"` or `"rolled-back"`.

### 6. Guardrails

See below: The plugin has configurable guardrails (number of files, total size). If the dropped element(s) reach one of these, the upload cannot be done and a message states the reason:

<img src="README-Images/06-TooBig.png" alt="Too big" width="400">

<img src="README-Images/07-TooManyFiles.png" alt="Too many files" width="400">


### S3 Direct Upload

When the [Nuxeo S3 Direct Upload](https://doc.nuxeo.com/nxdoc/amazon-s3-direct-upload/) addon is installed and configured (`s3.useDirectUpload=true`), the plugin provides an alternative element optimized for S3:

- **Parallel uploads** — Files upload simultaneously directly to S3, bypassing the Nuxeo server for the actual data transfer
- **Real progress tracking** — An aggregate bytes-based progress bar (e.g., "Uploading files... (12.5 MB / 45.2 MB)") replaces the file-count progress bar
- **Per-file progress** — A scrollable list below the aggregate bar shows each in-flight file with its own percentage progress bar

#### Choosing Which Element Is Active

The plugin ships two upload elements. Which one renders is driven by the `org.nuxeo.web.ui.folderDrop.uploadProvider` runtime property:

| Value | Behavior |
|---|---|
| `auto` *(default)* | Renders `nuxeo-labs-folder-drop-s3` when `s3.useDirectUpload=true`, otherwise renders `nuxeo-labs-folder-drop`. The check is synchronous and reuses the same flag the Nuxeo Web UI S3 addon uses to set its default upload provider, so the two always agree. |
| `server` | Always render `nuxeo-labs-folder-drop` (server-side upload), even when S3 direct upload is configured. |
| `s3` | Always render `nuxeo-labs-folder-drop-s3`. Only meaningful when S3 direct upload is actually configured server-side. |

Set it like any other property, e.g. in `nuxeo.conf`:

```
org.nuxeo.web.ui.folderDrop.uploadProvider=auto
```

**Bypassing the wrapper.** If you need full control (for example to force one element on a per-document-type basis), override the slot contribution in your Nuxeo Studio project and reference one element directly:

```html
<nuxeo-slot-content name="folderDropAction" slot="DOCUMENT_ACTIONS" order="40">
  <template>
    <nuxeo-filter document="[[document]]" facet="Folderish" permission="AddChildren">
      <template>
        <nuxeo-labs-folder-drop-s3 document="[[document]]" display with-set-properties></nuxeo-labs-folder-drop-s3>
      </template>
    </nuxeo-filter>
  </template>
</nuxeo-slot-content>
```

> [!IMPORTANT]
> When you bypass the wrapper, the `display` attribute **must** be present on the element you want active, and **absent** on the one you want hidden. Never use `display="false"` — in Polymer 2, attribute presence = true, absence = false. The same goes for `with-set-properties`.

### Duplicate Handling

After dropping items and before uploading, the plugin checks whether any of the **top-level** dropped items (folders or files) have the same title as existing children of the target document. If duplicates are found, an **informational warning** is displayed listing the matching names — for example:

> *The following item(s) already exist at this location: Reports, data.csv. New documents will be created with the same title, which may appear as duplicates.*

This is a **warning only** — the Upload button remains enabled and the user can choose to proceed. Nuxeo allows multiple documents with the same `dc:title` under the same parent; it creates a unique internal name (used in the URL path) for each new document. In the UI, the user will see what appears to be duplicate entries with the same title.

Note: Only top-level items are checked. Sub-items (files and folders inside dropped folders) are created inside newly created folders, so there is no conflict with existing documents.

## Customization

### Overriding the Element

The `nuxeo-labs-folder-drop.html` element can be overridden by placing a modified copy at the same path in your Nuxeo Studio project's custom bundle: `ui/nuxeo-labs-folder-drop/nuxeo-labs-folder-drop.html`. However, given the size and complexity of the shared behavior (~1,500 lines in `nuxeo-labs-folder-drop-common.html`), this is **not recommended** unless you have a specific need and are comfortable maintaining your own fork.

### Customizing the Action Button

What is easy and recommended is to customize the **slot contribution** that controls where and when the button appears. Copy the default contribution:

```html
<nuxeo-slot-content name="folderDropAction" slot="DOCUMENT_ACTIONS" order="40">
  <template>
    <nuxeo-filter document="[[document]]" facet="Folderish" permission="AddChildren">
      <template>
        <nuxeo-labs-folder-drop-button document="[[document]]" with-set-properties></nuxeo-labs-folder-drop-button>
      </template>
    </nuxeo-filter>
  </template>
</nuxeo-slot-content>
```

Paste it into your Studio project's custom bundle and adjust it to your needs.

> [!IMPORTANT]
> Do not change the `name="folderDropAction"` attribute. Nuxeo's slot system merges contributions by name — using the same name ensures your contribution **overrides** the default one. If you use a different name, both contributions will be active and the button will appear twice.

**Examples:**

Hide the **Set properties** button — remove the `with-set-properties` attribute (do not write `with-set-properties="false"`, which Polymer reads as true):

```html
<nuxeo-labs-folder-drop-button document="[[document]]"></nuxeo-labs-folder-drop-button>
```

Make the button appear first in the toolbar — change `order="40"` to `order="1"`:

```html
<nuxeo-slot-content name="folderDropAction" slot="DOCUMENT_ACTIONS" order="1">
```

Restrict to specific document types — replace the `facet` filter with a `type` filter:

```html
<nuxeo-filter document="[[document]]" type="SpecialFolder,SuperContainerDoc" permission="AddChildren">
```

Restrict by permission — change the permission filter:

```html
<nuxeo-filter document="[[document]]" facet="Folderish" permission="Write">
```

You can combine multiple filters as needed. See the [Nuxeo Web UI Slots documentation](https://doc.nuxeo.com/nxdoc/web-ui-slots/) for all available filter options.

### Inline Drop Zone

`nuxeo-labs-folder-drop-zone` is a drop target that a developer places in a layout of a Folderish document, so users can drop folders directly on the page instead of opening the dialog first. Only `document` is required:

```html
<nuxeo-labs-folder-drop-zone document="[[document]]"></nuxeo-labs-folder-drop-zone>
```

The best place is the **view layout**, above the content listing: full width, always visible, next to where users already drop files. For example, in Studio Designer, the view layout of a Folderish type:

```html
<nuxeo-labs-folder-drop-zone document="[[document]]" with-set-properties></nuxeo-labs-folder-drop-zone>
<nuxeo-document-content document="[[document]]"></nuxeo-document-content>
```

It also fits the **metadata layout** with the `compact` attribute, but this layout is displayed in the "Details" card, which the user can collapse.

> [!NOTE]
> The zone is not displayed anywhere by default. For the built-in types (`Folder`, `Workspace`...), either override their view layout in Studio Designer, or put the zone in the action row of the content listing (see below), which needs no layout override.

**In the action row of the content listing**

Above the table of the content listing, the row holding the "40 results" counter, the CSV export button and the grid/table toggles is the `RESULTS_ACTIONS` slot. Contributed there with `flex: 1` and an `order` lower than the built-in buttons (the CSV export button is at `-100`), the zone fills the row up to the first button, on every Folderish type. Paste this into your Studio project's custom bundle:

```html
<nuxeo-slot-content name="folderDropZoneResults" slot="RESULTS_ACTIONS" order="-1000">
  <template>
    <nuxeo-filter document="[[document]]" facet="Folderish" permission="AddChildren">
      <template>
        <nuxeo-labs-folder-drop-zone document="[[document]]" compact with-set-properties handle-files
            style="flex: 1; min-width: 240px; margin-right: 16px;
                   --labs-folder-drop-zone-min-height: 36px;
                   --labs-folder-drop-zone-padding: 4px 12px;">
        </nuxeo-labs-folder-drop-zone>
      </template>
    </nuxeo-filter>
  </template>
</nuxeo-slot-content>
```

- Keep `compact` and a height of about 36px: the height of the table is computed for a 38px row, so a taller zone pushes the bottom of the table out of the screen.
- The zone starts after the "N results" counter, which cannot be moved. In an empty folder, the counter is hidden and the zone starts at the left border.
- When the row is narrower than `min-width` plus the buttons, the zone goes to its own line and the row gets taller.
- `::part()` selectors do not reach the zone in this place (it is inside the shadow DOM of the listing): use the CSS variables, in the `style` attribute.
- Search results, collections, favorites and the trash view do not display it.

This contribution probably needs more filters: `facet="Folderish"` matches every container the user can add children to, including `Root`, `Domain`, `WorkspaceRoot` or `SectionRoot`, where users are usually not expected to import a folder tree. Either list the types where the zone makes sense:

```html
<nuxeo-filter document="[[document]]" type="Folder,OrderedFolder,Workspace" permission="AddChildren">
```

Or exclude some types with an `expression` (`nuxeo-filter` has no "not this type" attribute):

```html
<nuxeo-filter document="[[document]]" facet="Folderish" permission="AddChildren"
    expression="document.type !== 'Root' && document.type !== 'Domain'">
```

**What the user sees**

- A dashed strip with an icon, "Drop folders here" and a hint. It is hidden unless the document is Folderish and the user can add children (same rule as the toolbar button).
- When files are dragged over it, it is highlighted and says "Release to import".
- **Dropping folders** opens the dialog with the tree already read ("Reading the dropped folders..." first, for large trees), then the usual preview, warnings, **Set properties** and **Upload**. The upload never starts by itself: the user still checks the preview and clicks **Upload**.
- **Clicking** the zone, or pressing Enter or Space on it, opens the empty dialog, like the toolbar button.
- **Dropping only files** shows "Please drop at least one folder", unless `handle-files` is set (see below). A mixed drop (folders and loose files) is imported by the folder drop, as in the dialog.

The zone renders the upload element selected by [`org.nuxeo.web.ui.folderDrop.uploadProvider`](#choosing-which-element-is-active), without its button. It is independent from the toolbar button, which stays. To keep only the zone, disable the button contribution in your Studio project:

```html
<nuxeo-slot-content name="folderDropAction" slot="DOCUMENT_ACTIONS" disabled></nuxeo-slot-content>
```

**Attributes**

All attributes but `document` are optional:

| Attribute | Default | Description |
|---|---|---|
| `document` | | The Folderish document receiving the import. Must be loaded with the `permissions` enricher, as the current document of Web UI is. |
| `with-set-properties` | absent | Shows the **Set properties** button in the dialog. |
| `handle-files` | absent | A drop of files only opens the standard Web UI import dialog (see below). The default label becomes "Drop folders or files here". |
| `compact` | absent | A single line, for narrow places. The hint is then shown as a tooltip. |
| `icon` | `icons:cloud-upload` | Any `iron-icon` name, e.g. `icons:create-new-folder`. |
| `label` | "Drop folders here" | An i18n key or plain text. |
| `hint` | "The folder structure is kept" | An i18n key or plain text. |

> [!IMPORTANT]
> `with-set-properties`, `handle-files` and `compact` are Polymer boolean attributes: presence = true, absence = false. Never write `compact="false"`, which Polymer reads as true: remove the attribute instead.

**Dropping files only (`handle-files`)**

With `handle-files`, a drop of files only (no folder) is handed to the standard Web UI import dialog, exactly as when files are dropped on the content listing: the upload starts right away, then the user chooses the type, adds properties and clicks **Create**. Since that dialog always imports into the folder displayed by Web UI, the handoff only happens when the zone's `document` is that folder. Otherwise, the zone shows "Please drop at least one folder".

> [!WARNING]
> Files handed to the Web UI import dialog do not go through the folder drop: the limits (`maxFiles`, `maxTotalSizeInBytes`), the hidden file and MIME type filters, the callback chain, the validation chain and the `folderDropImportDone` event do not apply to them. The rules of the Web UI import apply instead, as for a drop on the content listing.

**Styling**

The look can be changed with CSS variables, directly in the `style` attribute or in a stylesheet:

```html
<nuxeo-labs-folder-drop-zone document="[[document]]" icon="icons:create-new-folder"
    label="myproject.folderDropZone.label"
    style="--labs-folder-drop-zone-min-height: 120px; --labs-folder-drop-zone-border: 2px dashed var(--nuxeo-primary-color);">
</nuxeo-labs-folder-drop-zone>
```

| Variable | Default |
|---|---|
| `--labs-folder-drop-zone-min-height` | `64px` (`40px` when compact) |
| `--labs-folder-drop-zone-padding` | `12px 16px` (`6px 12px` when compact) |
| `--labs-folder-drop-zone-border` | `2px dashed var(--nuxeo-border)` |
| `--labs-folder-drop-zone-border-radius` | `8px` |
| `--labs-folder-drop-zone-background` | `var(--nuxeo-page-background)` |
| `--labs-folder-drop-zone-color` | `var(--nuxeo-text-light)` |
| `--labs-folder-drop-zone-icon-size` | `32px` (`20px` when compact) |
| `--labs-folder-drop-zone-icon-color` | the text color |
| `--labs-folder-drop-zone-dragover-border-color` | `var(--nuxeo-primary-color)` |
| `--labs-folder-drop-zone-dragover-background` | `var(--nuxeo-light-background)` |

The element itself (spacing, width) is styled like any element, e.g. `style="margin-bottom: 16px;"`. For full control, the parts `zone`, `icon`, `label` and `hint` can be styled from a stylesheet (not from the `style` attribute):

```css
nuxeo-labs-folder-drop-zone::part(label) {
  font-weight: bold;
}
```

## Configuration

The plugin enforces limits on the number of files and total size that can be uploaded in a single drop. These limits can be tuned in `nuxeo.conf` to match your deployment constraints (network speed, server capacity, Nuxeo cluster setup, etc.):

| Property | Default | Description |
|---|---|---|
| `org.nuxeo.web.ui.folderDrop.maxFiles` | `500` | Maximum number of files allowed per drop (enforced client-side **and** server-side) |
| `org.nuxeo.web.ui.folderDrop.maxTotalSizeInBytes` | `2147483648` (2 GB) | Maximum total size in bytes allowed per drop (enforced client-side **and** server-side) |
| `org.nuxeo.web.ui.folderDrop.filterHiddenFiles` | `true` | Filter files/folders whose name starts with `.` (e.g., `.DS_Store`, `.git`) |
| `org.nuxeo.web.ui.folderDrop.mimeTypeDenyPatterns` | *(empty)* | Comma-separated list of regex patterns to deny files by MIME type |
| `org.nuxeo.web.ui.folderDrop.uploadProvider` | `auto` | `auto` \| `server` \| `s3`. Which upload element to display. `auto` reads `Nuxeo.UI.config.s3.useDirectUpload` and picks the matching element. See [Choosing Which Element Is Active](#choosing-which-element-is-active). |

Whatever `maxFiles` allows, a single drop is additionally capped at **5 000 items** (folders + files): with a callback chain, one automation chain run happens per item inside a single transaction.

Two more properties are server-side only and are never exposed to the browser:

| Property | Default | Description |
|---|---|---|
| `org.nuxeo.folderDrop.rollbackMaxAgeInSeconds` | `3600` | Maximum age of a document that `FolderDrop.RollbackImport` accepts to permanently delete. Keeps the operation from being usable as a general-purpose "delete without trash" tool. |
| `org.nuxeo.folderDrop.enforceFiltersOnCreate` | `false` | Enables the repository-wide enforcement listener. See [Enforcement](#enforcement) — read the warning first. |

Example `nuxeo.conf`:

```
org.nuxeo.web.ui.folderDrop.maxFiles=1000
org.nuxeo.web.ui.folderDrop.maxTotalSizeInBytes=5368709120
org.nuxeo.web.ui.folderDrop.filterHiddenFiles=true
org.nuxeo.web.ui.folderDrop.mimeTypeDenyPatterns=video/.*,application/x-executable
org.nuxeo.web.ui.folderDrop.uploadProvider=auto
```

These properties can also be overridden via an XML contribution to `org.nuxeo.runtime.ConfigurationService`. Both the Web UI client and the server read them from there, so the two always agree.

### Server Resource Considerations (Non-S3 Mode)

When the **default** (non-S3) upload element is in use, every dropped file transits through the Nuxeo server: the browser uploads each blob to a server-side **TransientStore** (disk-backed by default), and the import phase reads from there to create the documents. Concurrent drops by multiple users can therefore consume noticeable disk space and I/O on the Nuxeo node hosting the upload, until the transient entries are consumed or expire.

If you expect concurrent folder drops or large total volumes, prefer the **S3 direct upload** variant (see [Choosing Which Element Is Active](#choosing-which-element-is-active)): blobs go straight from the browser to S3, leaving the Nuxeo server out of the data path. The standard guardrails (`maxFiles`, `maxTotalSizeInBytes`) still apply per drop in both modes.

## Localization

The plugin ships with **English** (`messages.json`) and **French** (`messages-fr.json`) translations covering every label of the dialog (action button, drop zone, progress phases, errors, stop/confirm/rollback flow, etc.) and of the inline drop zone.

To add another language:

1. Open your **Nuxeo Studio** project in **Designer**.
2. Go to UI > Translations and add a new `messages-XX.json` (where `XX` is the target locale code, e.g. `de`, `es`, `it`, `ja`, …).
3. Copy the full content of this plugin's `messages.json` (or `messages-fr.json`) as a starting point and translate every value. All keys are prefixed with `folderDrop.` so they are easy to spot. Careful: copy only the keys, not the opening and closing braces.
4. Deploy your Studio project. Web UI picks up the new file automatically based on the user's browser locale.

> [!IMPORTANT]
> Web UI loads **exactly one** locale file, `messages-<locale>.json`, and only falls back to `messages.json` when that file returns HTTP 404. There is **no per-key fallback**: a key missing from the file that was loaded is displayed as the raw key itself (e.g. `folderDrop.dialog.title`). So every key you add must be present in the file matching the user's locale.

Mind the region-qualified locales. A browser reporting `fr-FR` requests `messages-fr-FR.json`, not `messages-fr.json`. Web UI creates `messages-fr-FR.json` and `messages-fr-CA.json` by copying `messages-fr.json` at install time, which is why this plugin appends its French translations to **both** `messages-fr.json` and `messages-fr-FR.json`. If you add a language that has region-qualified variants in your user base, check which files Web UI actually serves before assuming the two-letter file is enough.

## Scope and Use Cases

This plugin is designed for **end-user convenience**, not for bulk or mass import. For large-scale data migration or automated ingestion, refer to the Nuxeo documentation on [choosing how to import data](https://doc.nuxeo.com/nxdoc/choosing-how-to-import-data-in-the-nuxeo-platform/).

The typical use case is a user dropping a folder containing some dozens of files, with or without a folder hierarchy. The plugin implements guardrails to prevent overloading the server — see [Configuration](#configuration) for the maximum file count and total size settings.

When users upload large files (more than a few dozen MB each), Nuxeo timeout configuration parameters may need to be tuned (e.g., transaction timeout, reverse proxy timeouts) to avoid interruptions during the upload or document creation phases.

## Default Behavior

Without any additional configuration:

- **Folders** are created as `Folder` document type
- **Files** are imported using the Nuxeo `FileManager.Import` operation, which auto-detects the document type from the MIME type (e.g., a `.pdf` becomes a `File`, a `.png` becomes a `Picture`, etc.), unless the user chose a type in the [Set properties](#3-set-properties-optional) editor

## Allowed Document Types

Each document type only accepts some types as children (its _subtypes_), and the UI types [local configuration](https://doc.nuxeo.com/nxdoc/local-configuration/) of a container can restrict them further. When the user clicks **Upload**, before anything is uploaded, the server checks that every folder, and every file whose type is known (chosen in **Set properties** or set by the [callback chain](#callback-chain)), is allowed in its container: the drop target for a top-level item, otherwise the type of its parent folder. New folders inherit the local configuration of the drop target.

If an item is not allowed, nothing is uploaded or created and the dialog lists the problems, for example "The import cannot start: Folder is not allowed in Tickets: Invoices, Archives". The tree and the **Set properties** settings are kept. So dropping folders into a container that only accepts `Ticket` documents is always rejected, unless a callback chain gives the folders a type this container accepts.

Files left on "Automatic" are not checked: as with the standard Web UI import, `FileManager.Import` checks the type it picks when the document is created. If their folder does not accept this type, the import of the file fails, after the folders were created. The **Set properties** editor shows a ⚠️ for these files: choose a type the folder accepts.

> [!NOTE]
> Like the other checks of this plugin, this is not a security control. By default, Nuxeo does not check the subtypes when a document is created through the REST API. To enforce them for every creation, whatever the client, set `nuxeo.subtype.restriction.enabled=true` in `nuxeo.conf` (available since Nuxeo LTS 2025.7).

## File Filtering

The plugin supports two types of file filtering to control which files are accepted during import.

### Hidden Files

By default, files and folders whose name starts with `.` are filtered out (e.g., `.DS_Store`, `.git`, `.thumbs`). On macOS and Windows, hidden files start with `.`. This behavior is controlled by `org.nuxeo.web.ui.folderDrop.filterHiddenFiles` (default: `true`).

### MIME Type Deny Patterns

You can configure a comma-separated list of **regex patterns** to deny files by MIME type. Each pattern is a standard Java/JavaScript regular expression matched against the full MIME type string.

Examples:

| Pattern | Effect |
|---|---|
| `video/.*` | Deny all video files |
| `application/x-executable` | Deny executable files (exact match) |
| `application/x-msdownload` | Deny Windows executables |
| `video/.*,application/x-executable` | Deny videos and executables |
| `.*\/.*` | Deny all files (not recommended) |

### Enforcement

Filtering and limits are applied at **two levels**:

1. **Client-side**: Files matching deny patterns or hidden file rules are silently excluded during the folder scan, before upload. They do not appear in the tree preview and are not uploaded. The `maxFiles` / `maxTotalSizeInBytes` limits disable the Upload button.
2. **Server-side**: `FolderDrop.ResolveTypes`, called before anything is uploaded, re-checks the same rules — hidden files, MIME deny patterns, `maxFiles` and `maxTotalSizeInBytes` — and rejects the whole import if any of them is violated.

> [!IMPORTANT]
> These checks are a **convenience and a guard against accidents, not a security control**. All document creation is performed by the browser through the standard Nuxeo REST API, so a client that simply never calls `FolderDrop.ResolveTypes` is not subject to them.

If you need filtering that genuinely cannot be bypassed, the plugin ships an optional **repository-wide enforcement listener**, disabled by default:

```
org.nuxeo.folderDrop.enforceFiltersOnCreate=true
```

Once enabled, `FolderDropEnforcementListener` runs on `aboutToCreate` and refuses any document whose title starts with `.` (when `filterHiddenFiles` is on) or whose main blob matches one of the `mimeTypeDenyPatterns`.

> [!WARNING]
> This listener is **global**. `aboutToCreate` carries no information about which feature triggered the creation, so once enabled the rules apply to *every* document creation in the repository — Web UI, Nuxeo Drive, CSV import, Automation, your own code — not only to folder drops. Enable it only if you want a repository-wide rule.

Client and server read the filter settings from the **same** source (the `org.nuxeo.web.ui.folderDrop.*` properties), so they can never disagree — unless you explicitly override a value through the `configuration` extension point below, which takes precedence server-side only.

### XML Configuration

The filtering settings can also be set through an XML contribution, which then takes precedence over the corresponding properties:

```xml
<extension target="nuxeo.labs.folderdrop.FolderDropService" point="configuration">
  <configuration>
    <mimeTypeDenyPatterns>video/.*,application/x-executable</mimeTypeDenyPatterns>
    <filterHiddenFiles>true</filterHiddenFiles>
  </configuration>
</extension>
```

> [!NOTE]
> Because the client reads the `org.nuxeo.web.ui.folderDrop.*` properties and not this contribution, overriding a filter here makes the server stricter (or laxer) than the browser. Prefer `nuxeo.conf` / a `ConfigurationService` contribution unless you specifically need a server-only rule.

Contributions to this extension point are **merged in registration order**: an element you omit keeps the value contributed before it. Setting only a `callbackChain` therefore leaves `mimeTypeDenyPatterns` and `filterHiddenFiles` untouched. To explicitly reset a value, contribute it empty (e.g. `<mimeTypeDenyPatterns></mimeTypeDenyPatterns>`).

## Callback Chain

The plugin supports an optional **callback automation chain** that allows you to customize the document type created for each item (folder or file) in the tree.

### Configuration

Contribute an XML extension to set the callback chain:

```xml
<extension target="nuxeo.labs.folderdrop.FolderDropService" point="configuration">
  <configuration>
    <callbackChain>myCallbackChain</callbackChain>
  </configuration>
</extension>
```

> [!IMPORTANT]
> Remember JS Automation script are prefixed with `javascript.`:
> ```xml
> <extension target="nuxeo.labs.folderdrop.FolderDropService" point="configuration">
>   <configuration>
>     <callbackChain>javascript.myJSCallbackChain</callbackChain>
>   </configuration>
> </extension>
> ```


### Chain Syntax

The callback chain is called **once per item** in the tree. It receives:

| | Type | Description |
|---|------|-------------|
| **Input** | `document` | The parent container document |
| **`name`** | `String` | Name of the item (e.g., `"report.pdf"`) |
| **`is_folder`** | `boolean` | `true` if the item is a folder |
| **`mime_type`** | `String` | MIME type of the file (empty string for folders) |
| **`size`** | `long` | File size in bytes (0 for folders) |
| **`relative_path`** | `String` | Relative path within the dropped tree (e.g., `"folder1/subfolder/report.pdf"`) |

The chain **must set** the context variable `FolderDrop_Result` to a JSON string:

```json
{"docType": "MyCustomType"}
```

### Example Chain (Automation Scripting)

> [!IMPORTANT]
> When using JavaScript Automation, parameters **must be explicitly declared** in the chain definition (in Studio or XML). If they are not declared, `params.name`, `params.is_folder`, etc. will be `undefined`.

```javascript
// input is the main parent (where the user is currently drag-dropping)
function run(input, params) {
  var result = {};
  var isDroppingInCustomDocType = input.type === "MyCustomWorkspace";
  var mime = params.mime_type || "";
  var isImage = mime.indexOf("image/") === 0;

  if (params.is_folder) {
    if(isDroppingInCustomDocType) {
      result.docType = "MyCustomFolder";
    } else {
      result.docType = "Workspace";
    }
  } else {
    
    if(isDroppingInCustomDocType) {
      if (isImage) {
        result.docType = "MyCustomPictureDoc";
      } else {
        result.docType = "MyCustomFileDoc";
      }
    } else {
      if (isImage) {
        result.docType = "Picture";
      } else {
        result.docType = "File";
      }
    }
  }

  ctx.FolderDrop_Result = JSON.stringify(result);
  return input;
}
```

### Behavior With Callback Chain

When a callback chain is configured, **all documents are created explicitly** with the resolved types:

- Folders are created with the type returned by the chain (instead of the default `Folder`)
- Files are created with the type returned by the chain, with the blob attached to `file:content` (instead of using `FileManager.Import`)

If the chain does not set `FolderDrop_Result` for a specific item, the default applies: `Folder` for folders, `FileManager.Import` for files.

The chain runs when the user clicks **Upload**, before anything is uploaded (after the [validation chain](#validation-chain), if any). The types it returns must be [allowed in their container](#allowed-document-types). If the chain fails, or a type is not allowed, the dialog displays "The import cannot start: _error_": nothing is uploaded or created, and no `folderDropImportDone` event is fired.

### Callback Chain and "Set properties"

The type the user chooses in the [Set properties](#3-set-properties-optional) editor **wins**: such files are not passed to the chain. The chain still decides for the files left on "Automatic" and for all the folders.

The types offered for a file depend on the type of its folder, so the folder types are resolved as soon as the user opens the editor: the chain runs for the folders at that moment, with only folders in the tree. They are not resolved again at upload time, so the chain runs exactly once per item.

## Validation Chain

An optional **validation chain** sees the whole tree when the user clicks **Upload**, before any file is uploaded, and can reject the import with a message. Use it for business rules that need the whole tree and its context (target container, user): maximum depth, naming conventions, accepted file types in a given place, types chosen in **Set properties**, etc. For global limits on the number of files or the total size, use the `maxFiles` / `maxTotalSizeInBytes` [properties](#configuration) instead.

> [!IMPORTANT]
> Like the other checks of this plugin, this is **not a security control**: the Web UI calls it, but a client that never calls `FolderDrop.ValidateTree` is not subject to it. For real enforcement, use a listener on document creation.

### Configuration

```xml
<extension target="nuxeo.labs.folderdrop.FolderDropService" point="configuration">
  <configuration>
    <validationChain>javascript.myValidationChain</validationChain>
  </configuration>
</extension>
```

### Validation Chain Syntax

The chain is called **once per Upload click**, for the whole tree. Parameter names follow the same convention as the [callback chain](#chain-syntax):

| | Type | Description |
|---|------|-------------|
| **Input** | `document` | The container the tree is dropped into |
| **`tree_json`** | `String` | JSON array of every item to import, files and folders (see below) |
| **`file_count`** | `long` | Number of files |
| **`folder_count`** | `long` | Number of folders |
| **`total_size`** | `long` | Total size of the files, in bytes |
| **`max_depth`** | `long` | Deepest level: 1 when there are only top-level items |

Each item of `tree_json` has the same names as the callback chain parameters, plus `title` and `doc_type`:

| Field | Description |
|---|---|
| `name`, `relative_path`, `is_folder`, `mime_type`, `size` | As for the [callback chain](#chain-syntax) |
| `title` | The title the document will get: the one set in **Set properties**, or the name |
| `doc_type` | Present **only when the type is already known**: chosen by the user for a file, already resolved for a folder (when the user opened **Set properties**). Absent means "automatic": decided later by the callback chain or by `FileManager.Import`. |

To reject the import, the chain sets the context variable `FolderDrop_ValidationResult` to a JSON string:

```json
{"rejected": true, "message": "Why the import is rejected"}
```

If the variable is not set, or `rejected` is not `true`, the upload starts. `message` is displayed as is, or translated when it is an i18n key of the Web UI.

### Example Validation Chain (Automation Scripting)

Declare the `tree_json` (string), `file_count`, `folder_count`, `total_size` and `max_depth` (long) parameters in the chain definition: like for the callback chain, undeclared parameters are `undefined`.

```javascript
// input is the container the tree is dropped into
function run(input, params) {
  var items = JSON.parse(params.tree_json);
  var message = null;

  if (params.max_depth > 3) {
    message = "At most 3 levels of folders, please.";
  } else if (input.type === "ContractRoom") {
    var notPdf = items.filter(function(item) {
      return !item.is_folder && item.mime_type !== "application/pdf";
    });
    if (notPdf.length > 0) {
      message = "Only PDF files are accepted here: " + notPdf[0].relative_path + " is not a PDF.";
    }
  }

  if (message) {
    ctx.FolderDrop_ValidationResult = JSON.stringify({ rejected: true, message: message });
  }
  return input;
}
```

### Behavior With a Validation Chain

- When the user clicks **Upload** (after the **Set properties** form of the current file is checked), the dialog displays "Checking the import..." while the chain runs.
- **Rejected**: the dialog displays "Import rejected: _message_". Nothing was uploaded; the tree and the **Set properties** settings are kept, so the user can change them and click **Upload** again.
- **The chain fails** (exception, unknown chain, invalid `FolderDrop_ValidationResult`): the dialog displays "Could not check the import: _error_" and the upload does not start.
- No `folderDropImportDone` event is fired in either case: nothing was uploaded or created.
- `FolderDrop.ResolveTypes`, and so the **Set properties** editor, never runs the validation chain.

## Server-Side API

### Automation Operation: `FolderDrop.ResolveTypes`

> [!NOTE]
> This operation is used internally by the plugin, you likely don't need to call it explicitly. It is documented for transparency.
> Of course, it is possible to override it if you want to change the behavior: Just write an operation with the exact same ID (`FolderDrop.ResolveTypes`), and make sure to keep the same behavior.

| | |
|---|---|
| **ID** | `FolderDrop.ResolveTypes` |
| **Input** | None |
| **Parameters** | `parentPath` (String, required) — path of the parent container |
| | `treeJson` (String, required) — JSON array describing the tree |
| **Output** | `Blob` — same JSON array with `docType` populated |

An item received with a non-blank `docType` keeps it: it is neither defaulted nor passed to the callback chain. This is how the Web UI sends the types chosen in the **Set properties** editor, and the folder types it already resolved. The type must exist, and be folderish for a folder.

Once the types are resolved, every folder and every file with a `docType` must be [allowed in its container](#allowed-document-types), otherwise the operation fails with a message listing them. Files left with a null `docType` are not checked. The Web UI calls this operation when the user clicks **Upload**, before uploading the files.

### Automation Operation: `FolderDrop.GetSubtypes`

> [!NOTE]
> Called internally by the **Set properties** editor. Documented for transparency.

| | |
|---|---|
| **ID** | `FolderDrop.GetSubtypes` |
| **Input** | None |
| **Parameters** | `parentId` (String, required) — UUID of the drop-target parent. The caller must hold `AddChildren` on it. |
| **Output** | `Blob` — JSON description of the types that can be created at every level of the dropped tree |

```json
{
  "parentType": "Workspace",
  "hasCallbackChain": false,
  "parentSubtypes": ["File", "Folder", "Note", "OrderedFolder", "Workspace"],
  "containerSubtypes": {"Folder": ["File", "Folder", "Note", "OrderedFolder"], "OrderedFolder": ["..."]},
  "types": {"File": {"facets": ["..."], "schemas": ["common", "dublincore", "file", "..."]}}
}
```

`parentSubtypes` lists the types allowed in the parent. `containerSubtypes` lists, for each folderish type, the types allowed in a new document of that type: the dropped folders do not exist yet, so the `subtypes` enricher of an existing document cannot be used. Both honor the UI types local configuration of the parent, which new descendants inherit. Types are not filtered on their facets: the caller decides, using `types`. `hasCallbackChain` tells whether a callback chain may set the type of the files left on "Automatic".

### Automation Operation: `FolderDrop.ValidateTree`

> [!NOTE]
> Called internally when the user clicks **Upload**, see [Validation Chain](#validation-chain). Documented for transparency.

| | |
|---|---|
| **ID** | `FolderDrop.ValidateTree` |
| **Input** | None |
| **Parameters** | `parentId` (String, required) — UUID of the drop-target parent. The caller must hold `AddChildren` on it. |
| | `treeJson` (String, required) — JSON array describing the tree, same items as `FolderDrop.ResolveTypes`, plus an optional `title`. A non-blank `docType` is a type already known. |
| **Output** | `Blob` — `{"rejected": true\|false, "message": "..."}` (`message` is `null` when accepted) |

Without a validation chain, it accepts right away. When the chain fails or sets an invalid result, the operation fails: the import must not start.

### Extension Point: `configuration`

| Target | `nuxeo.labs.folderdrop.FolderDropService` |
|--------|------------------------------------------|
| Point | `configuration` |
| Descriptor | `<callbackChain>chainId</callbackChain>` |
| | `<validationChain>chainId</validationChain>` |
| | `<mimeTypeDenyPatterns>regex1,regex2</mimeTypeDenyPatterns>` |
| | `<filterHiddenFiles>true\|false</filterHiddenFiles>` |

All elements are optional and contributions are **merged**: an omitted element keeps the previously contributed value, and the two filter elements fall back to the matching `org.nuxeo.web.ui.folderDrop.*` property when no contribution provides them.

### Automation Operation: `FolderDrop.NotifyDone`

> [!NOTE]
> This operation is called internally by the plugin after all documents have been created (or after a failure). It is documented here for transparency and to describe the event it fires.

| | |
|---|---|
| **ID** | `FolderDrop.NotifyDone` |
| **Input** | None |
| **Parameters** | `parentId` (String, required) — UUID of the target parent document. The caller must hold `AddChildren` on it. |
| | `status` (String, required) — `"success"`, `"partial"`, `"failure"`, or `"aborted"`. Any other value is rejected. |
| | `droppedFolderCount` (int, required) — number of folders in the dropped tree |
| | `droppedFileCount` (int, required) — number of files in the dropped tree |
| | `createdCount` (int, required) — number of documents actually created (0 if rolled back) |
| | `failedItem` (String, optional) — relative path of the item that failed |
| | `failedMessage` (String, optional) — server error message; for `aborted`: `"kept"` or `"rolled-back"` |
| **Output** | void |

This operation fires the `folderDropImportDone` event (see below).

### Automation Operation: `FolderDrop.RollbackImport`

> [!NOTE]
> Called internally by the plugin when the user picks **Stop and permanently delete imported items**. Documented for transparency.

| | |
|---|---|
| **ID** | `FolderDrop.RollbackImport` |
| **Input** | None |
| **Parameters** | `parentId` (String, required) — UUID of the drop-target parent. Every id must be a direct child of this parent. |
| | `ids` (String, required) — comma-separated list of top-level UUIDs to delete |
| **Output** | void |

The operation **permanently removes** the listed documents (using `CoreSession.removeDocuments`) — they are **NOT moved to the trash**. Nuxeo cascades the deletion to all descendants.

Because this is a destructive primitive reachable by any authenticated user through the Automation endpoint, it is deliberately narrow. Every UUID must satisfy **all** of the following, on top of the standard `Remove` permission:

- be a direct child of `parentId`;
- have been created by the caller (`dc:creator`);
- have been created less than `org.nuxeo.folderDrop.rollbackMaxAgeInSeconds` ago (default 1 hour).

The caller must also hold `AddChildren` on `parentId`. Deletion is chunked so a large aborted import does not exhaust the transaction timeout.

### Event: `folderDropImportDone`

After a folder drop import completes — whether successfully or with an error — the plugin fires a `folderDropImportDone` event. It is not fired when the import does not start (rejected by the validation chain, types not allowed in their container, failing callback chain): nothing was uploaded or created. This is a `DocumentEventContext` on the parent document, with the following context properties:

| Property | Type | Description |
|----------|------|-------------|
| `status` | String | `"success"` — all items created; `"partial"` — some items created before failure; `"failure"` — no items created; `"aborted"` — user clicked Stop |
| `parentId` | String | UUID of the target parent document |
| `droppedFolderCount` | int | Number of folders in the dropped tree |
| `droppedFileCount` | int | Number of files in the dropped tree |
| `createdCount` | int | Number of documents actually created (folders + files). For `aborted` + rollback this is `0`. |
| `failedItem` | String | Relative path of the item that caused the failure (null on success/aborted) |
| `failedMessage` | String | Server error message; for `aborted`: `"kept"` or `"rolled-back"` |

> [!IMPORTANT]
> Listeners for this event should be registered with `async="true"`. A synchronous listener would block the `FolderDrop.NotifyDone` operation and the client until it completes, degrading the user experience.

**Example listener registration:**

```xml
<extension target="org.nuxeo.ecm.core.event.EventServiceComponent" point="listener">
  <listener name="myFolderDropListener"
            class="com.example.MyFolderDropListener"
            async="true">
    <event>folderDropImportDone</event>
  </listener>
</extension>
```

The event name is also available as the constant `FolderDropService.EVENT_IMPORT_DONE` for use in Java code.

## Deploy / Build and Deploy

### Build and Deploy Locally

```bash
git clone https://github.com/nuxeo-sandbox/nuxeo-labs-folder-drop
cd nuxeo-labs-folder-drop
mvn clean install
```

To skip unit testing, add `-DskipTests`.

The Marketplace package is generated at:
```
nuxeo-labs-folder-drop-package/target/nuxeo-labs-folder-drop-package-*.zip
```

Install it via `nuxeoctl`:
```bash
nuxeoctl mp-install nuxeo-labs-folder-drop-package-2025.6.0-SNAPSHOT.zip
```

### Deploy from Nuxeo Marketplace

This plugin will be available as a package on the [Nuxeo Marketplace](https://connect.nuxeo.com/nuxeo/site/marketplace), you can just:
```bash
nuxeoctl mp-install nuxeo-labs-folder-drop
```


## Support

**These features are not part of the Nuxeo Production platform.**

These solutions are provided for inspiration and we encourage customers to use them as code samples and learning resources.

This is a moving project (no API maintenance, no deprecation process, etc.) If any of these solutions are found to be useful for the Nuxeo Platform in general, they will be integrated directly into the platform, not maintained here.

## License

[Apache License, Version 2.0](http://www.apache.org/licenses/LICENSE-2.0.html)

## About Nuxeo

Nuxeo Platform is an open source highly scalable, cloud-native, enterprise content management product with rich multimedia support, written in Java. Data can be stored in both SQL & NoSQL databases.

The development of the Nuxeo Platform is mostly done by Nuxeo employees with an open development model.

The source code, documentation, roadmap, issue tracker, testing, benchmarks are all public.

More information is available at [Hyland/Nuxeo](https://www.hyland.com/en/solutions/products/nuxeo-platform).
