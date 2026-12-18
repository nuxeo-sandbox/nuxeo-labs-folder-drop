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
 */
package nuxeo.labs.folderdrop;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Calendar;

import org.apache.commons.lang3.StringUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.nuxeo.ecm.automation.core.annotations.Context;
import org.nuxeo.ecm.automation.core.annotations.Operation;
import org.nuxeo.ecm.automation.core.annotations.OperationMethod;
import org.nuxeo.ecm.automation.core.annotations.Param;
import org.nuxeo.ecm.core.api.CoreSession;
import org.nuxeo.ecm.core.api.DocumentModel;
import org.nuxeo.ecm.core.api.DocumentRef;
import org.nuxeo.ecm.core.api.DocumentSecurityException;
import org.nuxeo.ecm.core.api.IdRef;
import org.nuxeo.ecm.core.api.NuxeoException;
import org.nuxeo.ecm.core.api.security.SecurityConstants;
import org.nuxeo.runtime.api.Framework;
import org.nuxeo.runtime.services.config.ConfigurationService;

/**
 * Permanently deletes (NOT trashes) a list of top-level documents that were just created
 * by a folder drop, used to roll back a partial import when the user clicks "Stop and
 * permanently delete imported items".
 * <p>
 * The caller passes only the UUIDs of the <strong>top-level</strong> items (direct children
 * of the drop target). Nuxeo cascades deletion to all descendants, so subfolders and files
 * inside them are removed automatically.
 * <p>
 * Safety guarantees — this operation is reachable by any authenticated user through the Automation
 * endpoint, so it is deliberately narrow:
 * <ul>
 *   <li>The caller must hold {@code AddChildren} on {@code parentId}: rolling back an import is only
 *       meaningful for someone who could have performed it.</li>
 *   <li>Each UUID must reference a document whose direct parent is {@code parentId}.</li>
 *   <li>Each document must have been created by the caller
 *       ({@code dc:creator == session principal}).</li>
 *   <li>Each document must have been created within the last
 *       {@value #PROP_MAX_AGE_SECONDS} seconds (default {@value #DEFAULT_MAX_AGE_SECONDS}). A
 *       rollback happens seconds after the import, so this makes the operation useless as a
 *       general-purpose "permanently delete" tool.</li>
 *   <li>Deletion uses {@link CoreSession#removeDocuments(DocumentRef[])} — documents
 *       are <strong>permanently removed</strong>, not moved to the trash — and the standard Remove
 *       permission is still enforced by the core session.</li>
 *   <li>Deletion is chunked so a large aborted import does not blow the transaction timeout in a
 *       single call.</li>
 * </ul>
 *
 * @since 2025.1
 */
@Operation(id = FolderDropRollbackImportOp.ID, category = "Document", label = "FolderDrop: Rollback Import", description = "Permanently deletes (NOT trashes) the listed top-level documents created by a folder drop. Each document must be a direct child of parentId, created by the caller, and recent. Irreversible.")
public class FolderDropRollbackImportOp {

    private static final Logger log = LogManager.getLogger(FolderDropRollbackImportOp.class);

    public static final String ID = "FolderDrop.RollbackImport";

    /**
     * Maximum age, in seconds, of a document that this operation accepts to delete.
     *
     * @since 2025.6
     */
    public static final String PROP_MAX_AGE_SECONDS = "org.nuxeo.folderDrop.rollbackMaxAgeInSeconds";

    /**
     * Default value of {@link #PROP_MAX_AGE_SECONDS}.
     *
     * @since 2025.6
     */
    public static final long DEFAULT_MAX_AGE_SECONDS = 3600L;

    /** Number of documents removed per {@code removeDocuments} call. */
    protected static final int DELETE_CHUNK_SIZE = 50;

    @Context
    protected CoreSession session;

    @Param(name = "parentId", required = true, description = "UUID of the drop-target parent document. All ids must be direct children of this parent.")
    protected String parentId;

    @Param(name = "ids", required = true, description = "Comma-separated list of top-level document UUIDs to permanently delete.")
    protected String ids;

    @OperationMethod
    public void run() {
        if (StringUtils.isBlank(ids)) {
            return;
        }
        var parentRef = new IdRef(parentId);
        if (!session.exists(parentRef)) {
            throw new NuxeoException("Parent document does not exist: " + parentId);
        }
        if (!session.hasPermission(parentRef, SecurityConstants.ADD_CHILDREN)) {
            throw new DocumentSecurityException(
                    "Privilege '" + SecurityConstants.ADD_CHILDREN + "' is not granted to '"
                            + session.getPrincipal().getName() + "' on document " + parentId);
        }

        var maxAge = Duration.ofSeconds(Framework.getService(ConfigurationService.class)
                                                 .getLong(PROP_MAX_AGE_SECONDS, DEFAULT_MAX_AGE_SECONDS));
        var oldestAccepted = Instant.now().minus(maxAge);
        var principal = session.getPrincipal().getName();

        var refs = new ArrayList<DocumentRef>();
        var collected = new ArrayList<String>();
        for (var raw : ids.split(",")) {
            var trimmed = raw.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            var ref = new IdRef(trimmed);
            if (!session.exists(ref)) {
                // Already gone — skip silently.
                continue;
            }
            var doc = session.getDocument(ref);
            checkDeletable(doc, trimmed, parentRef, principal, oldestAccepted, maxAge);
            refs.add(ref);
            collected.add(trimmed);
        }

        if (refs.isEmpty()) {
            return;
        }

        log.info("FolderDrop.RollbackImport: permanently deleting {} document(s) under parent {}: {}",
                refs.size(), parentId, collected);

        // Hard delete (NOT trash). Cascades to children automatically.
        for (int from = 0; from < refs.size(); from += DELETE_CHUNK_SIZE) {
            var chunk = refs.subList(from, Math.min(from + DELETE_CHUNK_SIZE, refs.size()));
            session.removeDocuments(chunk.toArray(new DocumentRef[0]));
        }
    }

    /**
     * Ensures a document really is one this caller just created under this parent.
     *
     * @since 2025.6
     */
    protected void checkDeletable(DocumentModel doc, String id, DocumentRef parentRef, String principal,
            Instant oldestAccepted, Duration maxAge) {
        var actualParent = doc.getParentRef();
        if (actualParent == null || !actualParent.equals(parentRef)) {
            throw new DocumentSecurityException("Document " + id + " is not a direct child of " + parentId
                    + "; refusing to delete it via FolderDrop.RollbackImport.");
        }

        var creator = (String) doc.getPropertyValue("dc:creator");
        if (!StringUtils.equals(creator, principal)) {
            throw new DocumentSecurityException("Document " + id + " was not created by '" + principal
                    + "'; refusing to delete it via FolderDrop.RollbackImport.");
        }

        var created = doc.getPropertyValue("dc:created");
        if (created instanceof Calendar calendar) {
            if (calendar.toInstant().isBefore(oldestAccepted)) {
                throw new DocumentSecurityException("Document " + id + " is older than " + maxAge.toSeconds()
                        + "s; refusing to delete it via FolderDrop.RollbackImport. This operation only rolls back"
                        + " an import that just happened (see " + PROP_MAX_AGE_SECONDS + ").");
            }
        } else if (created == null) {
            throw new DocumentSecurityException("Document " + id + " has no dc:created;"
                    + " refusing to delete it via FolderDrop.RollbackImport.");
        }
    }
}
