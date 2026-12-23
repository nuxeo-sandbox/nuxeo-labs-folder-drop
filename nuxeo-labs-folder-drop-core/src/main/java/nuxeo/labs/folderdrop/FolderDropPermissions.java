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

import org.nuxeo.ecm.core.api.CoreSession;
import org.nuxeo.ecm.core.api.DocumentRef;
import org.nuxeo.ecm.core.api.DocumentSecurityException;
import org.nuxeo.ecm.core.api.security.SecurityConstants;

/**
 * Permission check shared by the FolderDrop operations.
 *
 * @since 2025.10
 */
final class FolderDropPermissions {

    private FolderDropPermissions() {
        // utility class
    }

    /**
     * Every FolderDrop operation works on a tree dropped into {@code parentRef}: only a user who can import
     * there may call them.
     *
     * @throws DocumentSecurityException when the current user cannot add children to {@code parentRef}
     */
    static void checkAddChildren(CoreSession session, DocumentRef parentRef) {
        if (!session.hasPermission(parentRef, SecurityConstants.ADD_CHILDREN)) {
            throw new DocumentSecurityException("Privilege '" + SecurityConstants.ADD_CHILDREN + "' is not granted to '"
                    + session.getPrincipal().getName() + "' on document " + parentRef);
        }
    }
}
