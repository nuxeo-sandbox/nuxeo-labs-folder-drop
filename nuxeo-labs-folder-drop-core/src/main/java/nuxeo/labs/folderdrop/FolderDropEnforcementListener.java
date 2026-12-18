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

import org.apache.commons.lang3.StringUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.nuxeo.ecm.core.api.Blob;
import org.nuxeo.ecm.core.api.DocumentModel;
import org.nuxeo.ecm.core.api.NuxeoException;
import org.nuxeo.ecm.core.event.Event;
import org.nuxeo.ecm.core.event.EventListener;
import org.nuxeo.ecm.core.event.impl.DocumentEventContext;
import org.nuxeo.runtime.api.Framework;
import org.nuxeo.runtime.services.config.ConfigurationService;

/**
 * Optional, <strong>opt-in</strong> listener that enforces the FolderDrop file filters at document
 * creation time.
 * <p>
 * The filters applied by the Web UI element and by {@code FolderDrop.ResolveTypes} are a convenience
 * and a guard against accidents: documents are created by the client through the plain REST API, so
 * a client that never calls {@code FolderDrop.ResolveTypes} is not subject to them. This listener is
 * the only place where the rules can be enforced for every client.
 * <p>
 * <b>It is disabled by default and it is deliberately global.</b> Once enabled it applies to
 * <em>every</em> document creation in the repository — Web UI, Drive, CSV import, Automation, your
 * own code — not just to folder drops, because {@code aboutToCreate} carries no information about
 * which feature triggered it. Enable it only if you genuinely want a repository-wide rule:
 *
 * <pre>
 * org.nuxeo.folderDrop.enforceFiltersOnCreate=true
 * </pre>
 *
 * What it rejects, reusing the exact same configuration as the rest of the plugin:
 * <ul>
 *   <li>documents whose {@code dc:title} starts with a dot, when {@code filterHiddenFiles} is on</li>
 *   <li>documents whose main blob has a MIME type matching one of {@code mimeTypeDenyPatterns}</li>
 * </ul>
 *
 * @since 2025.6
 */
public class FolderDropEnforcementListener implements EventListener {

    private static final Logger log = LogManager.getLogger(FolderDropEnforcementListener.class);

    /** Set to {@code true} to enable the repository-wide enforcement. Disabled by default. */
    public static final String PROP_ENFORCE_ON_CREATE = "org.nuxeo.folderDrop.enforceFiltersOnCreate";

    public static final String MAIN_BLOB_XPATH = "file:content";

    @Override
    public void handleEvent(Event event) {
        if (!Framework.getService(ConfigurationService.class).isBooleanTrue(PROP_ENFORCE_ON_CREATE)) {
            return;
        }
        if (!(event.getContext() instanceof DocumentEventContext ctx)) {
            return;
        }
        var doc = ctx.getSourceDocument();
        if (doc == null || doc.isVersion() || doc.isProxy()) {
            return;
        }

        var service = Framework.getService(FolderDropService.class);

        var title = doc.getTitle();
        if (service.isFilterHiddenFiles() && StringUtils.startsWith(title, ".")) {
            reject(event, doc, "hidden file/folder name '%s'".formatted(title));
        }

        var mimeType = getMainBlobMimeType(doc);
        if (StringUtils.isNotBlank(mimeType) && service.isMimeTypeDenied(mimeType)) {
            reject(event, doc, "denied MIME type '%s'".formatted(mimeType));
        }
    }

    protected String getMainBlobMimeType(DocumentModel doc) {
        if (!doc.hasSchema("file")) {
            return null;
        }
        try {
            if (doc.getPropertyValue(MAIN_BLOB_XPATH) instanceof Blob blob) {
                return blob.getMimeType();
            }
        } catch (NuxeoException e) {
            log.debug("Could not read {} on {}", MAIN_BLOB_XPATH, doc, e);
        }
        return null;
    }

    /**
     * Aborts the creation.
     * <p>
     * {@code EventServiceImpl.fireEvent} swallows RuntimeExceptions raised by inline listeners unless
     * the event is explicitly marked, so both {@code markBubbleException()} and {@code markRollBack()}
     * are required for the exception to actually reach the caller.
     */
    protected void reject(Event event, DocumentModel doc, String reason) {
        var message = "Document creation refused by the FolderDrop filters: " + reason + ". See "
                + PROP_ENFORCE_ON_CREATE + ".";
        log.warn("FolderDrop enforcement rejected the creation of '{}': {}", doc.getName(), reason);
        var error = new NuxeoException(message);
        event.markRollBack(message, error);
        event.markBubbleException();
        throw error;
    }
}
