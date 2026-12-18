/*
 * (C) Copyright 2025 Hyland (http://hyland.com/) and others.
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

import org.nuxeo.ecm.automation.core.annotations.Context;
import org.nuxeo.ecm.automation.core.annotations.Operation;
import org.nuxeo.ecm.automation.core.annotations.OperationMethod;
import org.nuxeo.ecm.automation.core.annotations.Param;
import org.nuxeo.ecm.core.api.Blob;
import org.nuxeo.ecm.core.api.Blobs;
import org.nuxeo.ecm.core.api.CoreSession;
import org.nuxeo.ecm.core.api.DocumentSecurityException;
import org.nuxeo.ecm.core.api.IdRef;
import org.nuxeo.ecm.core.api.security.SecurityConstants;
import org.nuxeo.runtime.api.Framework;

/**
 * Returns, as JSON, the document types that can be created at every level of a tree dropped into the
 * parent. See {@link FolderDropService#getSubtypes} for the format.
 * <p>
 * Used by the Web UI "Set properties" editor: the allowed types of a file depend on the type of its
 * folder, which does not exist yet, so the {@code subtypes} enricher of an existing document cannot
 * tell.
 *
 * @since 2025.7
 */
@Operation(id = FolderDropGetSubtypesOp.ID, category = "Document", label = "FolderDrop: Get Subtypes", description = "Returns, as JSON, the document types that can be created at every level of a tree dropped into the parent.")
public class FolderDropGetSubtypesOp {

    public static final String ID = "FolderDrop.GetSubtypes";

    @Context
    protected CoreSession session;

    @Param(name = "parentId", required = true, description = "UUID of the target parent document")
    protected String parentId;

    @OperationMethod
    public Blob run() {
        var parentRef = new IdRef(parentId);
        if (!session.hasPermission(parentRef, SecurityConstants.ADD_CHILDREN)) {
            throw new DocumentSecurityException(
                    "Privilege '" + SecurityConstants.ADD_CHILDREN + "' is not granted to '"
                            + session.getPrincipal().getName() + "' on document " + parentId);
        }
        var service = Framework.getService(FolderDropService.class);
        return Blobs.createJSONBlob(service.getSubtypes(session, session.getDocument(parentRef)));
    }
}
