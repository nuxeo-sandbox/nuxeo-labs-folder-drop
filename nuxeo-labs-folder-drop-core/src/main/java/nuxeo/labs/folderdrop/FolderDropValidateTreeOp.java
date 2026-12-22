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

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Runs the configured validation chain on a tree about to be dropped into the parent, before anything is
 * uploaded. Returns {@code {"rejected": boolean, "message": string or null}}. See
 * {@link FolderDropService#validateTree}.
 * <p>
 * Called by the Web UI when the user clicks Upload. Not a security control: a client that never calls it
 * is not subject to it.
 *
 * @since 2025.8
 */
@Operation(id = FolderDropValidateTreeOp.ID, category = "Document", label = "FolderDrop: Validate Tree", description = "Runs the configured validation chain on a tree about to be dropped into the parent, before anything is uploaded. Returns {\"rejected\": boolean, \"message\": string}.")
public class FolderDropValidateTreeOp {

    public static final String ID = "FolderDrop.ValidateTree";

    protected static final ObjectMapper MAPPER = new ObjectMapper();

    @Context
    protected CoreSession session;

    @Param(name = "parentId", required = true, description = "UUID of the target parent document")
    protected String parentId;

    @Param(name = "treeJson", required = true, description = "JSON array describing the tree to import")
    protected String treeJson;

    @OperationMethod
    public Blob run() {
        var parentRef = new IdRef(parentId);
        if (!session.hasPermission(parentRef, SecurityConstants.ADD_CHILDREN)) {
            throw new DocumentSecurityException(
                    "Privilege '" + SecurityConstants.ADD_CHILDREN + "' is not granted to '"
                            + session.getPrincipal().getName() + "' on document " + parentId);
        }
        var service = Framework.getService(FolderDropService.class);
        var result = service.validateTree(session, session.getDocument(parentRef), treeJson);
        var json = MAPPER.createObjectNode();
        json.put("rejected", result.rejected());
        json.put("message", result.message());
        return Blobs.createJSONBlob(json.toString());
    }
}
