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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.IOException;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import jakarta.inject.Inject;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.nuxeo.ecm.automation.AutomationService;
import org.nuxeo.ecm.automation.OperationContext;
import org.nuxeo.ecm.automation.OperationException;
import org.nuxeo.ecm.core.api.Blob;
import org.nuxeo.ecm.core.api.CoreSession;
import org.nuxeo.ecm.core.api.DocumentModel;
import org.nuxeo.ecm.core.api.NuxeoException;
import org.nuxeo.ecm.platform.test.PlatformFeature;
import org.nuxeo.runtime.test.runner.Deploy;
import org.nuxeo.runtime.test.runner.Features;
import org.nuxeo.runtime.test.runner.FeaturesRunner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;

/**
 * Tests of {@link FolderDropService#getSubtypes}, the {@code FolderDrop.GetSubtypes} operation, and the
 * check of the types against their container done by {@link FolderDropService#resolveTypes}.
 *
 * @since 2025.7
 */
@RunWith(FeaturesRunner.class)
@Features({ PlatformFeature.class })
@Deploy("org.nuxeo.ecm.automation.core")
@Deploy("org.nuxeo.ecm.automation.scripting")
@Deploy("org.nuxeo.ecm.platform.types")
@Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core")
public class TestFolderDropSubtypes {

    protected static final ObjectMapper MAPPER = new ObjectMapper();

    /** A TestTickets container only accepts TestTicket documents. */
    protected static final String TICKETS_TYPES_XML = "nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:"
            + "test-subtype-types.xml";

    @Inject
    protected CoreSession session;

    @Inject
    protected FolderDropService service;

    @Inject
    protected AutomationService automationService;

    protected DocumentModel create(String name, String type) {
        var doc = session.createDocumentModel("/", name, type);
        doc = session.createDocument(doc);
        session.save();
        return doc;
    }

    protected static List<String> toList(JsonNode array) {
        var list = new ArrayList<String>();
        assertNotNull(array);
        array.forEach(node -> list.add(node.asText()));
        return list;
    }

    @Test
    public void testSubtypesOfAFolder() throws IOException {
        var folder = create("folder", "Folder");
        var json = MAPPER.readTree(service.getSubtypes(session, folder));

        assertEquals("Folder", json.get("parentType").asText());
        assertFalse(json.get("hasCallbackChain").asBoolean());

        var parentSubtypes = toList(json.get("parentSubtypes"));
        assertTrue(parentSubtypes.toString(), parentSubtypes.contains("File"));
        assertTrue(parentSubtypes.toString(), parentSubtypes.contains("Folder"));
        assertTrue(parentSubtypes.toString(), parentSubtypes.contains("Note"));
        assertFalse(parentSubtypes.toString(), parentSubtypes.contains("Workspace"));

        // Subtypes of folderish types that may be created below the parent.
        var containers = json.get("containerSubtypes");
        assertTrue(toList(containers.get("Folder")).contains("File"));
        assertTrue(toList(containers.get("Workspace")).contains("Workspace"));
        assertTrue(toList(containers.get("OrderedFolder")).contains("File"));
        // Non-folderish types are never containers.
        assertFalse(containers.has("File"));

        // Every listed type is described.
        var types = json.get("types");
        assertTrue(toList(types.get("File").get("schemas")).contains("file"));
        assertFalse(toList(types.get("File").get("facets")).contains("Folderish"));
        assertTrue(toList(types.get("Folder").get("facets")).contains("Folderish"));
        assertTrue(types.has("Workspace"));
    }

    @Test
    @Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:test-callback-chain.xml")
    public void testSubtypesTellWhenACallbackChainIsConfigured() throws IOException {
        var folder = create("folder-chain", "Folder");
        var json = MAPPER.readTree(service.getSubtypes(session, folder));
        assertTrue(json.get("hasCallbackChain").asBoolean());
    }

    @Test
    public void testSubtypesHonorTheLocalConfiguration() throws IOException {
        var workspace = session.createDocumentModel("/", "ws", "Workspace");
        workspace.addFacet("UITypesLocalConfiguration");
        workspace.setPropertyValue("uitypesconf:deniedTypes", (Serializable) List.of("Note"));
        workspace = session.createDocument(workspace);
        session.save();

        var json = MAPPER.readTree(service.getSubtypes(session, workspace));

        var parentSubtypes = toList(json.get("parentSubtypes"));
        assertTrue(parentSubtypes.toString(), parentSubtypes.contains("File"));
        assertFalse(parentSubtypes.toString(), parentSubtypes.contains("Note"));

        // New descendants inherit the configuration of the drop target.
        var folderSubtypes = toList(json.get("containerSubtypes").get("Folder"));
        assertTrue(folderSubtypes.toString(), folderSubtypes.contains("File"));
        assertFalse(folderSubtypes.toString(), folderSubtypes.contains("Note"));
    }

    @Test
    public void testGetSubtypesOperation() throws OperationException, IOException {
        var folder = create("folder-op", "Folder");
        try (var ctx = new OperationContext(session)) {
            var params = new HashMap<String, Object>();
            params.put("parentId", folder.getId());
            var result = (Blob) automationService.run(ctx, FolderDropGetSubtypesOp.ID, params);
            assertNotNull(result);
            var json = MAPPER.readTree(result.getString());
            assertEquals("Folder", json.get("parentType").asText());
            assertTrue(toList(json.get("parentSubtypes")).contains("File"));
        }
    }

    // ==================== Types checked against their container ====================

    /** Resolves the tree dropped into parent, expecting a rejection, and returns its message. */
    protected String resolveRejected(String treeJson, DocumentModel parent) {
        try {
            service.resolveTypes(session, treeJson, parent.getPathAsString());
            fail("Expected a NuxeoException: a type is not allowed in its container");
            return null;
        } catch (NuxeoException e) {
            return e.getMessage();
        }
    }

    protected ArrayNode resolve(String treeJson, DocumentModel parent) throws IOException {
        return (ArrayNode) MAPPER.readTree(service.resolveTypes(session, treeJson, parent.getPathAsString()));
    }

    @Test
    @Deploy(TICKETS_TYPES_XML)
    public void testFolderNotAllowedInTheDropTargetIsRejected() {
        var tickets = create("tickets", "TestTickets");
        var tree = """
                [
                  {"name": "folder1", "relativePath": "folder1", "isFolder": true},
                  {"name": "a.pdf", "relativePath": "folder1/a.pdf", "isFolder": false,
                   "mimeType": "application/pdf", "size": 10},
                  {"name": "folder2", "relativePath": "folder2", "isFolder": true},
                  {"name": "b.pdf", "relativePath": "b.pdf", "isFolder": false,
                   "mimeType": "application/pdf", "size": 10}
                ]
                """;
        // b.pdf has no type: left to FileManager.Import, not listed.
        assertEquals("Folder is not allowed in TestTickets: folder1, folder2", resolveRejected(tree, tickets));
    }

    @Test
    @Deploy(TICKETS_TYPES_XML)
    public void testFilesWithoutTypeAreLeftToTheFileManager() throws IOException {
        var tickets = create("tickets-auto", "TestTickets");
        var tree = """
                [{"name": "a.pdf", "relativePath": "a.pdf", "isFolder": false, "mimeType": "application/pdf",
                  "size": 10}]
                """;
        assertTrue(resolve(tree, tickets).get(0).get("docType").isNull());
    }

    @Test
    @Deploy(TICKETS_TYPES_XML)
    public void testFileTypeIsCheckedAgainstTheDropTarget() throws IOException {
        var tickets = create("tickets-typed", "TestTickets");
        var rejected = """
                [{"name": "a.pdf", "relativePath": "a.pdf", "isFolder": false, "mimeType": "application/pdf",
                  "size": 10, "docType": "File"}]
                """;
        assertEquals("File is not allowed in TestTickets: a.pdf", resolveRejected(rejected, tickets));

        var accepted = """
                [{"name": "a.pdf", "relativePath": "a.pdf", "isFolder": false, "mimeType": "application/pdf",
                  "size": 10, "docType": "TestTicket"}]
                """;
        assertEquals("TestTicket", resolve(accepted, tickets).get(0).get("docType").asText());
    }

    @Test
    public void testNestedItemsAreCheckedAgainstTheTypeOfTheirFolder() {
        var folder = create("folder-nested", "Folder");
        var tree = """
                [
                  {"name": "folder1", "relativePath": "folder1", "isFolder": true, "docType": "OrderedFolder"},
                  {"name": "sub", "relativePath": "folder1/sub", "isFolder": true, "docType": "Workspace"},
                  {"name": "a.txt", "relativePath": "folder1/sub/a.txt", "isFolder": false,
                   "mimeType": "text/plain", "size": 10, "docType": "Note"}
                ]
                """;
        // A Folder accepts an OrderedFolder and a Workspace accepts a Note, but an OrderedFolder refuses a Workspace.
        assertEquals("Workspace is not allowed in OrderedFolder: folder1/sub", resolveRejected(tree, folder));
    }

    @Test
    @Deploy(TICKETS_TYPES_XML)
    public void testRejectionListsEveryRule() {
        var tickets = create("tickets-rules", "TestTickets");
        var tree = """
                [
                  {"name": "f1", "relativePath": "f1", "isFolder": true},
                  {"name": "f2", "relativePath": "f2", "isFolder": true},
                  {"name": "f3", "relativePath": "f3", "isFolder": true},
                  {"name": "f4", "relativePath": "f4", "isFolder": true},
                  {"name": "f5", "relativePath": "f5", "isFolder": true},
                  {"name": "a.txt", "relativePath": "a.txt", "isFolder": false, "mimeType": "text/plain",
                   "size": 10, "docType": "Note"}
                ]
                """;
        assertEquals("Folder is not allowed in TestTickets: f1, f2, f3 (+2); "
                + "Note is not allowed in TestTickets: a.txt", resolveRejected(tree, tickets));
    }

    @Test
    @Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:test-callback-chain.xml")
    public void testTypesGivenByTheCallbackChainAreChecked() throws IOException {
        // Folders only, as sent when the "Set properties" editor opens. The test chain types folders as
        // Workspace: accepted in a Workspace, not in a Folder.
        var tree = """
                [
                  {"name": "folder1", "relativePath": "folder1", "isFolder": true},
                  {"name": "sub", "relativePath": "folder1/sub", "isFolder": true}
                ]
                """;
        var folder = create("folder-chain", "Folder");
        assertEquals("Workspace is not allowed in Folder: folder1", resolveRejected(tree, folder));

        var workspace = create("ws-chain", "Workspace");
        assertEquals("Workspace", resolve(tree, workspace).get(1).get("docType").asText());
    }

    @Test
    public void testTypeCheckHonorsTheLocalConfiguration() {
        var workspace = session.createDocumentModel("/", "ws-denied", "Workspace");
        workspace.addFacet("UITypesLocalConfiguration");
        workspace.setPropertyValue("uitypesconf:deniedTypes", (Serializable) List.of("Note"));
        workspace = session.createDocument(workspace);
        session.save();

        var tree = """
                [
                  {"name": "folder1", "relativePath": "folder1", "isFolder": true},
                  {"name": "a.txt", "relativePath": "folder1/a.txt", "isFolder": false, "mimeType": "text/plain",
                   "size": 10, "docType": "Note"}
                ]
                """;
        // A Folder accepts a Note, but the folders created below the workspace inherit its configuration.
        assertEquals("Note is not allowed in Folder: folder1/a.txt", resolveRejected(tree, workspace));
    }

    @Test
    @Deploy(TICKETS_TYPES_XML)
    public void testResolveTypesOperationReportsTheRejection() {
        var tickets = create("tickets-op", "TestTickets");
        try (var ctx = new OperationContext(session)) {
            var params = new HashMap<String, Object>();
            params.put("parentPath", tickets.getPathAsString());
            params.put("treeJson", "[{\"name\": \"folder1\", \"relativePath\": \"folder1\", \"isFolder\": true}]");
            automationService.run(ctx, FolderDropResolveTypesOp.ID, params);
            fail("Expected the operation to fail: Folder is not allowed in TestTickets");
        } catch (OperationException | NuxeoException e) {
            var message = FolderDropTestUtils.getRootMessage(e);
            assertTrue(message, message.contains("Folder is not allowed in TestTickets: folder1"));
        }
    }
}
