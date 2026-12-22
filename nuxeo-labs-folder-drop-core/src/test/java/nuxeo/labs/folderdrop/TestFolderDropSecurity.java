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

import static nuxeo.labs.folderdrop.FolderDropTestUtils.getRootMessage;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.HashMap;
import java.util.Map;

import jakarta.inject.Inject;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.nuxeo.ecm.automation.AutomationService;
import org.nuxeo.ecm.automation.OperationContext;
import org.nuxeo.ecm.automation.OperationException;
import org.nuxeo.ecm.core.api.CoreSession;
import org.nuxeo.ecm.core.api.DocumentModel;
import org.nuxeo.ecm.core.api.IdRef;
import org.nuxeo.ecm.core.api.NuxeoException;
import org.nuxeo.ecm.core.api.security.ACE;
import org.nuxeo.ecm.core.api.security.SecurityConstants;
import org.nuxeo.ecm.core.api.security.impl.ACLImpl;
import org.nuxeo.ecm.core.api.security.impl.ACPImpl;
import org.nuxeo.ecm.core.test.CoreFeature;
import org.nuxeo.ecm.platform.test.PlatformFeature;
import org.nuxeo.runtime.test.runner.Deploy;
import org.nuxeo.runtime.test.runner.Features;
import org.nuxeo.runtime.test.runner.FeaturesRunner;
import org.nuxeo.runtime.test.runner.TransactionalFeature;

/**
 * Permission checks of the FolderDrop operations, exercised with a non-privileged user.
 * <p>
 * Every other test class runs as Administrator, which grants everything and therefore proves nothing
 * about the {@code ADD_CHILDREN} guards. This class is the one that does.
 *
 * @since 2025.6
 */
@RunWith(FeaturesRunner.class)
@Features({ PlatformFeature.class })
@Deploy("org.nuxeo.ecm.automation.core")
@Deploy("org.nuxeo.ecm.platform.types")
@Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core")
public class TestFolderDropSecurity {

    protected static final String USER = "jdoe";

    protected static final String TREE_JSON = """
            [
              {"name": "folder1", "relativePath": "folder1", "isFolder": true, "mimeType": "", "size": 0}
            ]
            """;

    @Inject
    protected CoreSession session;

    @Inject
    protected CoreFeature coreFeature;

    @Inject
    protected TransactionalFeature txFeature;

    @Inject
    protected AutomationService automationService;

    protected DocumentModel testFolder;

    @Before
    public void init() {
        testFolder = session.createDocumentModel("/", "test-security", "Folder");
        testFolder = session.createDocument(testFolder);
        session.save();
    }

    /** Grants {@code permission} to {@link #USER} on the test folder and commits. */
    protected void grant(String permission) {
        var acp = new ACPImpl();
        var acl = new ACLImpl();
        acl.add(new ACE(USER, permission, true));
        acp.addACL(acl);
        testFolder.setACP(acp, true);
        session.save();
        txFeature.nextTransaction();
    }

    protected CoreSession userSession() {
        return coreFeature.getCoreSession(USER);
    }

    /** Runs an operation as {@link #USER} and returns its result. */
    protected Object runAsUser(String operationId, Map<String, Object> params) throws OperationException {
        try (var ctx = new OperationContext(userSession())) {
            return automationService.run(ctx, operationId, params);
        }
    }

    protected Map<String, Object> resolveTypesParams() {
        var params = new HashMap<String, Object>();
        params.put("parentPath", testFolder.getPathAsString());
        params.put("treeJson", TREE_JSON);
        return params;
    }

    protected Map<String, Object> notifyDoneParams() {
        var params = new HashMap<String, Object>();
        params.put("parentId", testFolder.getId());
        params.put("status", "success");
        params.put("droppedFolderCount", 1);
        params.put("droppedFileCount", 0);
        params.put("createdCount", 1);
        return params;
    }

    // ==================== FolderDrop.ResolveTypes ====================

    @Test
    public void testResolveTypesIsDeniedWithoutAddChildren() {
        grant(SecurityConstants.READ);
        try {
            runAsUser(FolderDropResolveTypesOp.ID, resolveTypesParams());
            fail("Expected a DocumentSecurityException: the user only has Read");
        } catch (OperationException | NuxeoException e) {
            var message = getRootMessage(e);
            assertTrue(message, message.contains(SecurityConstants.ADD_CHILDREN));
            assertTrue(message, message.contains(USER));
        }
    }

    @Test
    public void testResolveTypesIsAllowedWithAddChildren() throws OperationException {
        grant(SecurityConstants.READ_WRITE);
        assertNotNull(runAsUser(FolderDropResolveTypesOp.ID, resolveTypesParams()));
    }

    // ==================== FolderDrop.NotifyDone ====================

    @Test
    public void testNotifyDoneIsDeniedWithoutAddChildren() {
        grant(SecurityConstants.READ);
        try {
            runAsUser(FolderDropNotifyDoneOp.ID, notifyDoneParams());
            fail("Expected a DocumentSecurityException: the user only has Read");
        } catch (OperationException | NuxeoException e) {
            var message = getRootMessage(e);
            assertTrue(message, message.contains(SecurityConstants.ADD_CHILDREN));
            assertTrue(message, message.contains(USER));
        }
    }

    @Test
    @Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:test-listener.xml")
    public void testNotifyDoneIsAllowedWithAddChildren() throws OperationException {
        TestFolderDropListener.reset();
        grant(SecurityConstants.READ_WRITE);
        runAsUser(FolderDropNotifyDoneOp.ID, notifyDoneParams());
        assertEquals(1, TestFolderDropListener.getReceivedEvents().size());
    }

    // ==================== FolderDrop.GetSubtypes ====================

    protected Map<String, Object> getSubtypesParams() {
        var params = new HashMap<String, Object>();
        params.put("parentId", testFolder.getId());
        return params;
    }

    @Test
    public void testGetSubtypesIsDeniedWithoutAddChildren() {
        grant(SecurityConstants.READ);
        try {
            runAsUser(FolderDropGetSubtypesOp.ID, getSubtypesParams());
            fail("Expected a DocumentSecurityException: the user only has Read");
        } catch (OperationException | NuxeoException e) {
            var message = getRootMessage(e);
            assertTrue(message, message.contains(SecurityConstants.ADD_CHILDREN));
            assertTrue(message, message.contains(USER));
        }
    }

    @Test
    public void testGetSubtypesIsAllowedWithAddChildren() throws OperationException {
        grant(SecurityConstants.READ_WRITE);
        assertNotNull(runAsUser(FolderDropGetSubtypesOp.ID, getSubtypesParams()));
    }

    // ==================== FolderDrop.ValidateTree ====================

    protected Map<String, Object> validateTreeParams() {
        var params = new HashMap<String, Object>();
        params.put("parentId", testFolder.getId());
        params.put("treeJson", TREE_JSON);
        return params;
    }

    @Test
    public void testValidateTreeIsDeniedWithoutAddChildren() {
        grant(SecurityConstants.READ);
        try {
            runAsUser(FolderDropValidateTreeOp.ID, validateTreeParams());
            fail("Expected a DocumentSecurityException: the user only has Read");
        } catch (OperationException | NuxeoException e) {
            var message = getRootMessage(e);
            assertTrue(message, message.contains(SecurityConstants.ADD_CHILDREN));
            assertTrue(message, message.contains(USER));
        }
    }

    @Test
    public void testValidateTreeIsAllowedWithAddChildren() throws OperationException {
        grant(SecurityConstants.READ_WRITE);
        assertNotNull(runAsUser(FolderDropValidateTreeOp.ID, validateTreeParams()));
    }

    // ==================== FolderDrop.RollbackImport ====================

    /** Creates a child of the test folder using {@code creatorSession} and returns its id. */
    protected String createChild(CoreSession creatorSession, String name) {
        var doc = creatorSession.createDocumentModel(testFolder.getPathAsString(), name, "Folder");
        doc = creatorSession.createDocument(doc);
        creatorSession.save();
        txFeature.nextTransaction();
        return doc.getId();
    }

    @Test
    public void testRollbackImportIsDeniedWithoutAddChildren() {
        var id = createChild(session, "created-by-admin");
        grant(SecurityConstants.READ);

        var params = new HashMap<String, Object>();
        params.put("parentId", testFolder.getId());
        params.put("ids", id);
        try {
            runAsUser(FolderDropRollbackImportOp.ID, params);
            fail("Expected a DocumentSecurityException: the user only has Read");
        } catch (OperationException | NuxeoException e) {
            var message = getRootMessage(e);
            assertTrue(message, message.contains(SecurityConstants.ADD_CHILDREN));
        }
        assertTrue("The document must not have been deleted", session.exists(new IdRef(id)));
    }

    /**
     * The core check that makes this operation safe: holding AddChildren is not enough, the caller
     * must also be the one who created the document. Otherwise any contributor could use the
     * operation to permanently delete (bypassing the trash) someone else's documents.
     */
    @Test
    public void testRollbackImportRefusesDocumentsCreatedBySomeoneElse() {
        var id = createChild(session, "created-by-admin");
        grant(SecurityConstants.READ_WRITE);

        var params = new HashMap<String, Object>();
        params.put("parentId", testFolder.getId());
        params.put("ids", id);
        try {
            runAsUser(FolderDropRollbackImportOp.ID, params);
            fail("Expected a DocumentSecurityException: the document was created by Administrator");
        } catch (OperationException | NuxeoException e) {
            var message = getRootMessage(e);
            assertTrue(message, message.contains("was not created by"));
            assertTrue(message, message.contains(USER));
        }
        assertTrue("The document must not have been deleted", session.exists(new IdRef(id)));
    }

    @Test
    public void testRollbackImportAcceptsOwnRecentDocuments() throws OperationException {
        grant(SecurityConstants.READ_WRITE);
        var id = createChild(userSession(), "created-by-jdoe");

        var params = new HashMap<String, Object>();
        params.put("parentId", testFolder.getId());
        params.put("ids", id);
        runAsUser(FolderDropRollbackImportOp.ID, params);

        txFeature.nextTransaction();
        assertFalse("The document should have been hard-deleted", session.exists(new IdRef(id)));
    }
}
