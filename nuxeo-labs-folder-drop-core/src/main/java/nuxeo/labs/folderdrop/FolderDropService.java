/*
 * (C) Copyright 2026 Hyland (http://hyland.com/) and others.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Contributors:
 *     Thibaud Arguillere
 *     (Code initially generated with the help of OpenCode / Claude Opus)
 */
package nuxeo.labs.folderdrop;

import java.util.List;

import org.nuxeo.ecm.core.api.CoreSession;
import org.nuxeo.ecm.core.api.DocumentModel;

/**
 * Service interface for the FolderDrop plugin.
 * <p>
 * Provides the ability to resolve document types for a tree of folders and files
 * being imported via drag-and-drop. When a callback automation chain is configured,
 * it is called for each item in the tree to determine the document type to create.
 * <p>
 * Without a callback chain, folders default to "Folder" and files return null
 * (meaning FileManager.Import should be used).
 * <p>
 * Supports file filtering via MIME type deny patterns (regex) and hidden file filtering.
 *
 * @since 2025.1
 */
public interface FolderDropService {

    /**
     * Context variable name that the callback chain must set with the result JSON.
     * Expected format: {@code {"docType": "SomeType"}}
     */
    String CALLBACK_RESULT_CTX_VAR = "FolderDrop_Result";

    /** Parameter passed to the callback chain: the name of the item. */
    String PARAM_NAME = "name";

    /** Parameter passed to the callback chain: true if the item is a folder. */
    String PARAM_IS_FOLDER = "is_folder";

    /** Parameter passed to the callback chain: the MIME type (for files, empty for folders). */
    String PARAM_MIME_TYPE = "mime_type";

    /** Parameter passed to the callback chain: the file size in bytes (for files, 0 for folders). */
    String PARAM_SIZE = "size";

    /** Parameter passed to the callback chain: the relative path within the dropped tree. */
    String PARAM_RELATIVE_PATH = "relative_path";

    /**
     * Context variable the validation chain sets to reject the import. Expected format:
     * {@code {"rejected": true, "message": "Why"}}. Not set, or {@code rejected} not true: accepted.
     *
     * @since 2025.8
     */
    String VALIDATION_RESULT_CTX_VAR = "FolderDrop_ValidationResult";

    /**
     * Parameter passed to the validation chain: JSON array of every item to import. Each item has the
     * {@link #PARAM_NAME}, {@link #PARAM_RELATIVE_PATH}, {@link #PARAM_IS_FOLDER}, {@link #PARAM_MIME_TYPE},
     * {@link #PARAM_SIZE} and {@link #TREE_ITEM_TITLE} fields, plus {@link #TREE_ITEM_DOC_TYPE} when the type
     * is already known.
     *
     * @since 2025.8
     */
    String PARAM_TREE_JSON = "tree_json";

    /**
     * Parameter passed to the validation chain: the number of files.
     *
     * @since 2025.8
     */
    String PARAM_FILE_COUNT = "file_count";

    /**
     * Parameter passed to the validation chain: the number of folders.
     *
     * @since 2025.8
     */
    String PARAM_FOLDER_COUNT = "folder_count";

    /**
     * Parameter passed to the validation chain: the total size of the files, in bytes.
     *
     * @since 2025.8
     */
    String PARAM_TOTAL_SIZE = "total_size";

    /**
     * Parameter passed to the validation chain: the deepest level, 1 when there are only top-level items.
     *
     * @since 2025.8
     */
    String PARAM_MAX_DEPTH = "max_depth";

    /**
     * Field of a {@link #PARAM_TREE_JSON} item: the title the document will get.
     *
     * @since 2025.8
     */
    String TREE_ITEM_TITLE = "title";

    /**
     * Field of a {@link #PARAM_TREE_JSON} item, present only when the type is already known: chosen by the
     * user for a file, already resolved for a folder. Absent means "automatic".
     *
     * @since 2025.8
     */
    String TREE_ITEM_DOC_TYPE = "doc_type";

    /**
     * Outcome of {@link #validateTree}.
     *
     * @param rejected true when the validation chain rejected the import
     * @param message why, as set by the chain (may be an i18n key); null when accepted or not given
     * @since 2025.8
     */
    record ValidationResult(boolean rejected, String message) {

        public static final ValidationResult ACCEPTED = new ValidationResult(false, null);
    }

    /**
     * Event name fired after a folder drop import completes (success, partial, or failure).
     * <p>
     * The event is a {@code DocumentEventContext} on the parent document, with the following
     * context properties:
     * <ul>
     *   <li>{@code status} — "success", "partial", "failure", or "aborted"</li>
     *   <li>{@code parentId} — UUID of the parent document</li>
     *   <li>{@code droppedFolderCount} — number of folders in the dropped tree</li>
     *   <li>{@code droppedFileCount} — number of files in the dropped tree</li>
     *   <li>{@code createdCount} — number of documents actually created (0 when rolled back)</li>
     *   <li>{@code failedItem} — relative path of the item that failed (null on success/aborted)</li>
     *   <li>{@code failedMessage} — server error message; for "aborted", "kept" or "rolled-back"</li>
     * </ul>
     *
     * @since 2025.1
     */
    String EVENT_IMPORT_DONE = "folderDropImportDone";

    /**
     * Returns true if a callback chain is configured.
     */
    boolean hasCallbackChain();

    /**
     * Returns the configured callback chain ID, or null if none.
     */
    String getCallbackChain();

    /**
     * Returns true if a validation chain is configured.
     *
     * @since 2025.8
     */
    boolean hasValidationChain();

    /**
     * Returns the configured validation chain ID, or null if none.
     *
     * @since 2025.8
     */
    String getValidationChain();

    /**
     * Returns true if hidden files (names starting with '.') should be filtered.
     * <p>
     * Resolution order: the {@code filterHiddenFiles} element of the {@code configuration} extension
     * point when contributed, otherwise the {@code org.nuxeo.web.ui.folderDrop.filterHiddenFiles}
     * configuration property (which is also what the Web UI client reads). Default is true.
     */
    boolean isFilterHiddenFiles();

    /**
     * Returns the list of MIME type deny patterns (regex strings).
     * <p>
     * Resolution order: the {@code mimeTypeDenyPatterns} element of the {@code configuration}
     * extension point when contributed, otherwise the
     * {@code org.nuxeo.web.ui.folderDrop.mimeTypeDenyPatterns} configuration property. Returns an
     * empty list if none are configured.
     */
    List<String> getMimeTypeDenyPatterns();

    /**
     * Checks if a given MIME type matches any of the configured deny patterns.
     *
     * @param mimeType the MIME type to check
     * @return true if the MIME type is denied
     */
    boolean isMimeTypeDenied(String mimeType);

    /**
     * Returns the maximum number of files accepted in a single drop, read from
     * {@code org.nuxeo.web.ui.folderDrop.maxFiles}. A value &lt;= 0 disables the check.
     *
     * @since 2025.6
     */
    int getMaxFiles();

    /**
     * Returns the maximum cumulated size, in bytes, accepted in a single drop, read from
     * {@code org.nuxeo.web.ui.folderDrop.maxTotalSizeInBytes}. A value &lt;= 0 disables the check.
     *
     * @since 2025.6
     */
    long getMaxTotalSizeInBytes();

    /**
     * Resolves document types for a tree of items.
     * <p>
     * Input JSON is an array of items:
     * <pre>
     * [
     *   {"name": "folder1", "relativePath": "folder1", "isFolder": true},
     *   {"name": "file1.pdf", "relativePath": "folder1/file1.pdf", "isFolder": false,
     *    "mimeType": "application/pdf", "size": 12345, "batchFileIndex": 0}
     * ]
     * </pre>
     * <p>
     * Returns the same array with a "docType" field added to each item.
     * For default behavior (no callback): folders get "Folder", files get null.
     * With a callback chain: the chain determines the docType for each item.
     * <p>
     * An item received with a non-blank "docType" keeps it: it is neither defaulted nor passed to the
     * callback chain (since 2025.7). This is how the Web UI sends the types the user chose in the
     * "Set properties" editor, and the folder types it already resolved before the upload. The type
     * must exist, and must be folderish for a folder.
     * <p>
     * Before resolving types, the method enforces the {@code maxFiles} /
     * {@code maxTotalSizeInBytes} limits and validates items against the configured
     * file filters (hidden files, MIME type deny patterns). Any violation raises a
     * {@link org.nuxeo.ecm.core.api.NuxeoException}.
     * <p>
     * Once the types are resolved, every item with a type (folders, and files with a docType) must be
     * allowed in its container: the parent for a top-level item, otherwise the type of its parent folder,
     * with the rules of {@link #getSubtypes}. Otherwise a {@link org.nuxeo.ecm.core.api.NuxeoException}
     * lists them (since 2025.9). Files left with a null docType are not checked: FileManager.Import
     * checks the type it picks itself.
     * <p>
     * These checks are a convenience and a guard against accidents, <b>not</b> a security
     * control: document creation itself is performed by the client through the standard
     * REST API, so a client that never calls this operation is not subject to them. Real
     * enforcement requires a core event listener on document creation.
     *
     * @param session the core session
     * @param treeJson the JSON array of items to resolve
     * @param parentPath the path of the parent container document
     * @return JSON array with docType populated
     */
    String resolveTypes(CoreSession session, String treeJson, String parentPath);

    /**
     * Returns, as a JSON string, the document types that can be created at every level of a tree dropped
     * into {@code parent}:
     * <pre>
     * {
     *   "parentType": "Workspace",
     *   "hasCallbackChain": false,
     *   "parentSubtypes": ["File", "Folder", "Note", ...],
     *   "containerSubtypes": {"Folder": ["File", "Folder", ...], "OrderedFolder": [...], ...},
     *   "types": {"File": {"facets": [...], "schemas": [...]}, ...}
     * }
     * </pre>
     * {@code parentSubtypes} lists the types allowed in {@code parent} itself. {@code containerSubtypes}
     * lists, for every folderish type allowing at least one subtype, the types allowed in a new document
     * of that type created below {@code parent}. Both honor the UI types local configuration in effect at
     * {@code parent}, which new descendants inherit. {@code types} describes every type listed in either.
     * {@code hasCallbackChain} tells whether a callback chain may set the type of the items left on
     * "Automatic".
     * <p>
     * Types are not filtered on their facets ({@code HiddenInCreation}, {@code Folderish}...): the caller
     * decides, using {@code types}.
     *
     * @param session the core session
     * @param parent the container the tree is dropped into
     * @return the JSON description
     * @since 2025.7
     */
    String getSubtypes(CoreSession session, DocumentModel parent);

    /**
     * Runs the validation chain on a tree about to be dropped into {@code parent}, before anything is
     * uploaded. Accepts right away when no validation chain is configured.
     * <p>
     * Input JSON is the same array of items as {@link #resolveTypes}, plus an optional {@code title}; a
     * non-blank {@code docType} is the type already known for the item. The chain receives the
     * {@link #PARAM_TREE_JSON}, {@link #PARAM_FILE_COUNT}, {@link #PARAM_FOLDER_COUNT},
     * {@link #PARAM_TOTAL_SIZE} and {@link #PARAM_MAX_DEPTH} parameters, with {@code parent} as input, and
     * rejects the import by setting {@link #VALIDATION_RESULT_CTX_VAR}.
     * <p>
     * Like the other checks, this is <b>not</b> a security control: a client that never calls it is not
     * subject to it.
     *
     * @param session the core session
     * @param parent the container the tree is dropped into
     * @param treeJson the JSON array of items
     * @return the outcome
     * @throws org.nuxeo.ecm.core.api.NuxeoException when the tree is invalid, the chain fails, or the chain
     *             sets an invalid result: the import must not start
     * @since 2025.8
     */
    ValidationResult validateTree(CoreSession session, DocumentModel parent, String treeJson);
}
