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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;

import jakarta.inject.Inject;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.nuxeo.ecm.automation.AutomationService;
import org.nuxeo.ecm.automation.OperationContext;
import org.nuxeo.ecm.automation.OperationException;
import org.nuxeo.ecm.core.api.Blob;
import org.nuxeo.ecm.core.api.CoreSession;
import org.nuxeo.ecm.core.api.DocumentModel;
import org.nuxeo.ecm.core.api.IdRef;
import org.nuxeo.ecm.core.api.NuxeoException;
import org.nuxeo.ecm.platform.test.PlatformFeature;
import org.nuxeo.runtime.test.runner.Deploy;
import org.nuxeo.runtime.test.runner.Features;
import org.nuxeo.runtime.test.runner.FeaturesRunner;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;

@RunWith(FeaturesRunner.class)
@Features({ PlatformFeature.class })
@Deploy("org.nuxeo.ecm.automation.core")
@Deploy("org.nuxeo.ecm.automation.scripting")
@Deploy("org.nuxeo.ecm.platform.types")
@Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core")
public class TestFolderDropService {

    protected static final ObjectMapper MAPPER = new ObjectMapper();

    protected static final String TREE_JSON = """
            [
              {"name": "folder1", "relativePath": "folder1", "isFolder": true, "mimeType": "", "size": 0},
              {"name": "file1.pdf", "relativePath": "folder1/file1.pdf", "isFolder": false,
               "mimeType": "application/pdf", "size": 12345, "batchFileIndex": 0},
              {"name": "image.png", "relativePath": "folder1/image.png", "isFolder": false,
               "mimeType": "image/png", "size": 67890, "batchFileIndex": 1},
              {"name": "subfolder", "relativePath": "folder1/subfolder", "isFolder": true, "mimeType": "", "size": 0},
              {"name": "doc.txt", "relativePath": "folder1/subfolder/doc.txt", "isFolder": false,
               "mimeType": "text/plain", "size": 100, "batchFileIndex": 2},
              {"name": "folder2", "relativePath": "folder2", "isFolder": true, "mimeType": "", "size": 0}
            ]
            """;

    /** Tree containing a video file (denied by test-deny-patterns.xml). */
    protected static final String TREE_WITH_VIDEO = """
            [
              {"name": "folder1", "relativePath": "folder1", "isFolder": true, "mimeType": "", "size": 0},
              {"name": "movie.mp4", "relativePath": "folder1/movie.mp4", "isFolder": false,
               "mimeType": "video/mp4", "size": 99999, "batchFileIndex": 0}
            ]
            """;

    /** Tree containing a hidden file. */
    protected static final String TREE_WITH_HIDDEN = """
            [
              {"name": "folder1", "relativePath": "folder1", "isFolder": true, "mimeType": "", "size": 0},
              {"name": ".DS_Store", "relativePath": "folder1/.DS_Store", "isFolder": false,
               "mimeType": "application/octet-stream", "size": 100, "batchFileIndex": 0},
              {"name": "file1.pdf", "relativePath": "folder1/file1.pdf", "isFolder": false,
               "mimeType": "application/pdf", "size": 12345, "batchFileIndex": 1}
            ]
            """;

    /** Tree with only clean files (no denied content). */
    protected static final String TREE_CLEAN = """
            [
              {"name": "folder1", "relativePath": "folder1", "isFolder": true, "mimeType": "", "size": 0},
              {"name": "file1.pdf", "relativePath": "folder1/file1.pdf", "isFolder": false,
               "mimeType": "application/pdf", "size": 12345, "batchFileIndex": 0}
            ]
            """;

    /** Tree with a type already set on folder1 and on image.png, and an explicit null on folder2. */
    protected static final String TREE_WITH_PRESETS = """
            [
              {"name": "folder1", "relativePath": "folder1", "isFolder": true, "mimeType": "", "size": 0,
               "docType": "OrderedFolder"},
              {"name": "file1.pdf", "relativePath": "folder1/file1.pdf", "isFolder": false,
               "mimeType": "application/pdf", "size": 12345, "batchFileIndex": 0},
              {"name": "image.png", "relativePath": "folder1/image.png", "isFolder": false,
               "mimeType": "image/png", "size": 67890, "batchFileIndex": 1, "docType": "Note"},
              {"name": "folder2", "relativePath": "folder2", "isFolder": true, "mimeType": "", "size": 0,
               "docType": null}
            ]
            """;

    @Inject
    protected CoreSession session;

    @Inject
    protected FolderDropService service;

    @Inject
    protected AutomationService automationService;

    protected DocumentModel testFolder;

    @Before
    public void init() {
        // A Workspace: the test callback chain types folders as Workspace, which a Folder does not accept.
        testFolder = session.createDocumentModel("/", "test", "Workspace");
        testFolder = session.createDocument(testFolder);
        session.save();
    }

    /** @see FolderDropTestUtils#getRootMessage(Throwable) */
    protected static String getRootMessage(Throwable t) {
        return FolderDropTestUtils.getRootMessage(t);
    }

    @Test
    public void testServiceIsDeployed() {
        assertNotNull(service);
    }

    @Test
    public void testNoCallbackChainByDefault() {
        assertFalse(service.hasCallbackChain());
    }

    @Test
    public void testResolveTypesNoCallback() throws IOException {
        var result = service.resolveTypes(session, TREE_JSON, testFolder.getPathAsString());
        assertNotNull(result);

        var items = (ArrayNode) MAPPER.readTree(result);
        assertEquals(6, items.size());

        // folder1 -> "Folder"
        assertEquals("Folder", items.get(0).get("docType").asText());

        // file1.pdf -> null (FileManager.Import)
        assertTrue(items.get(1).get("docType").isNull());

        // image.png -> null
        assertTrue(items.get(2).get("docType").isNull());

        // subfolder -> "Folder"
        assertEquals("Folder", items.get(3).get("docType").asText());

        // doc.txt -> null
        assertTrue(items.get(4).get("docType").isNull());

        // folder2 -> "Folder"
        assertEquals("Folder", items.get(5).get("docType").asText());
    }

    @Test
    @Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:test-callback-chain.xml")
    public void testResolveTypesWithCallback() throws IOException {
        assertTrue(service.hasCallbackChain());
        assertEquals("javascript.testFolderDropCallback", service.getCallbackChain());

        var result = service.resolveTypes(session, TREE_JSON, testFolder.getPathAsString());
        assertNotNull(result);

        var items = (ArrayNode) MAPPER.readTree(result);
        assertEquals(6, items.size());

        // folder1 -> "Workspace" (the test chain returns Workspace for folders)
        assertEquals("Workspace", items.get(0).get("docType").asText());

        // file1.pdf -> "File" (the test chain returns File for application/*)
        assertEquals("File", items.get(1).get("docType").asText());

        // image.png -> "File" (the test chain returns File for anything but text/*)
        assertEquals("File", items.get(2).get("docType").asText());

        // subfolder -> "Workspace"
        assertEquals("Workspace", items.get(3).get("docType").asText());

        // doc.txt -> "Note" (the test chain returns Note for text/*)
        assertEquals("Note", items.get(4).get("docType").asText());

        // folder2 -> "Workspace"
        assertEquals("Workspace", items.get(5).get("docType").asText());
    }

    @Test
    @Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:test-callback-chain.xml")
    public void testResolveTypesOperation() throws OperationException, IOException {
        try (var ctx = new OperationContext(session)) {
            var params = new HashMap<String, Object>();
            params.put("parentPath", testFolder.getPathAsString());
            params.put("treeJson", TREE_JSON);

            var result = (Blob) automationService.run(ctx, FolderDropResolveTypesOp.ID, params);
            assertNotNull(result);

            var items = (ArrayNode) MAPPER.readTree(result.getString());
            assertEquals(6, items.size());
            assertEquals("Workspace", items.get(0).get("docType").asText());
            assertEquals("Note", items.get(4).get("docType").asText());
        }
    }

    @Test
    @Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:test-callback-partial.xml")
    public void testResolveTypesCallbackReturnsPartial() throws IOException {
        // This chain only sets docType for folders, leaves files with no result -> defaults
        var result = service.resolveTypes(session, TREE_JSON, testFolder.getPathAsString());
        assertNotNull(result);

        var items = (ArrayNode) MAPPER.readTree(result);

        // folder1 -> "OrderedFolder" (set by chain)
        assertEquals("OrderedFolder", items.get(0).get("docType").asText());

        // file1.pdf -> default "Folder" fallback won't apply; isFolder=false -> null
        assertTrue(items.get(1).get("docType").isNull());

        // subfolder -> "OrderedFolder"
        assertEquals("OrderedFolder", items.get(3).get("docType").asText());
    }

    // ==================== File Filtering Tests ====================

    @Test
    @Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:test-deny-patterns.xml")
    public void testDenyPatternRejectsVideo() {
        // video/mp4 should be denied by the pattern video/.*
        try {
            service.resolveTypes(session, TREE_WITH_VIDEO, testFolder.getPathAsString());
            fail("Expected NuxeoException for denied MIME type");
        } catch (NuxeoException e) {
            assertTrue(e.getMessage().contains("movie.mp4"));
            assertTrue(e.getMessage().contains("video/mp4"));
            assertTrue(e.getMessage().contains("server-side FolderDrop filters"));
        }
    }

    @Test
    @Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:test-deny-patterns.xml")
    public void testDenyPatternAllowsCleanFiles() throws IOException {
        // application/pdf should not be denied by video/.* or application/x-executable
        var result = service.resolveTypes(session, TREE_CLEAN, testFolder.getPathAsString());
        assertNotNull(result);
        var items = (ArrayNode) MAPPER.readTree(result);
        assertEquals(2, items.size());
    }

    @Test
    public void testHiddenFileRejectedByDefault() {
        // Default config has filterHiddenFiles=true
        try {
            service.resolveTypes(session, TREE_WITH_HIDDEN, testFolder.getPathAsString());
            fail("Expected NuxeoException for hidden file");
        } catch (NuxeoException e) {
            assertTrue(e.getMessage().contains(".DS_Store"));
            assertTrue(e.getMessage().contains("hidden file/folder"));
            assertTrue(e.getMessage().contains("server-side FolderDrop filters"));
        }
    }

    @Test
    @Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:test-no-hidden-filter.xml")
    public void testHiddenFileAllowedWhenDisabled() throws IOException {
        assertFalse(service.isFilterHiddenFiles());
        // With filterHiddenFiles=false, hidden files should pass through
        var result = service.resolveTypes(session, TREE_WITH_HIDDEN, testFolder.getPathAsString());
        assertNotNull(result);
        var items = (ArrayNode) MAPPER.readTree(result);
        assertEquals(3, items.size());
    }

    @Test
    @Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:test-deny-patterns.xml")
    public void testIsMimeTypeDenied() {
        assertTrue(service.isMimeTypeDenied("video/mp4"));
        assertTrue(service.isMimeTypeDenied("video/avi"));
        assertTrue(service.isMimeTypeDenied("application/x-executable"));
        assertFalse(service.isMimeTypeDenied("application/pdf"));
        assertFalse(service.isMimeTypeDenied("image/png"));
        assertFalse(service.isMimeTypeDenied("text/plain"));
    }

    @Test
    public void testFilterHiddenFilesDefaultIsTrue() {
        assertTrue(service.isFilterHiddenFiles());
    }

    @Test
    public void testNoDenyPatternsByDefault() {
        assertTrue(service.getMimeTypeDenyPatterns().isEmpty());
    }

    // ==================== NotifyDone / Event Tests ====================

    @Test
    @Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:test-listener.xml")
    public void testNotifyDoneFiresEvent() throws OperationException {
        TestFolderDropListener.reset();

        try (var ctx = new OperationContext(session)) {
            var params = new HashMap<String, Object>();
            params.put("parentId", testFolder.getId());
            params.put("status", "success");
            params.put("droppedFolderCount", 3);
            params.put("droppedFileCount", 10);
            params.put("createdCount", 13);

            automationService.run(ctx, FolderDropNotifyDoneOp.ID, params);
        }

        var events = TestFolderDropListener.getReceivedEvents();
        assertEquals(1, events.size());

        var event = events.get(0);
        assertEquals("success", event.get("status"));
        assertEquals(testFolder.getId(), event.get("parentId"));
        assertEquals(3, event.get("droppedFolderCount"));
        assertEquals(10, event.get("droppedFileCount"));
        assertEquals(13, event.get("createdCount"));
    }

    @Test
    @Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:test-listener.xml")
    public void testNotifyDonePartialFailure() throws OperationException {
        TestFolderDropListener.reset();

        try (var ctx = new OperationContext(session)) {
            var params = new HashMap<String, Object>();
            params.put("parentId", testFolder.getId());
            params.put("status", "partial");
            params.put("droppedFolderCount", 3);
            params.put("droppedFileCount", 10);
            params.put("createdCount", 5);
            params.put("failedItem", "folder1/subfolder/doc.txt");
            params.put("failedMessage", "Permission denied");

            automationService.run(ctx, FolderDropNotifyDoneOp.ID, params);
        }

        var events = TestFolderDropListener.getReceivedEvents();
        assertEquals(1, events.size());

        var event = events.get(0);
        assertEquals("partial", event.get("status"));
        assertEquals(5, event.get("createdCount"));
        assertEquals("folder1/subfolder/doc.txt", event.get("failedItem"));
        assertEquals("Permission denied", event.get("failedMessage"));
    }

    @Test
    @Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:test-listener.xml")
    public void testNotifyDoneAborted() throws OperationException {
        TestFolderDropListener.reset();

        try (var ctx = new OperationContext(session)) {
            var params = new HashMap<String, Object>();
            params.put("parentId", testFolder.getId());
            params.put("status", "aborted");
            params.put("droppedFolderCount", 1);
            params.put("droppedFileCount", 4);
            params.put("createdCount", 0);
            params.put("failedMessage", "rolled-back");

            automationService.run(ctx, FolderDropNotifyDoneOp.ID, params);
        }

        var events = TestFolderDropListener.getReceivedEvents();
        assertEquals(1, events.size());
        var event = events.get(0);
        assertEquals("aborted", event.get("status"));
        assertEquals("rolled-back", event.get("failedMessage"));
        // failedItem is not set for an abort; the listener must cope with the null
        assertNull(event.get("failedItem"));
    }

    @Test
    public void testNotifyDoneRejectsUnknownStatus() {
        try (var ctx = new OperationContext(session)) {
            var params = new HashMap<String, Object>();
            params.put("parentId", testFolder.getId());
            params.put("status", "whatever");
            params.put("droppedFolderCount", 1);
            params.put("droppedFileCount", 1);
            params.put("createdCount", 1);

            automationService.run(ctx, FolderDropNotifyDoneOp.ID, params);
            fail("Expected an exception for an invalid status");
        } catch (OperationException | NuxeoException e) {
            assertTrue(getRootMessage(e).contains("Invalid status"));
        }
    }

    // ==================== RollbackImport Tests ====================

    /** Creates {@code count} folders directly under {@link #testFolder} and returns their ids. */
    protected List<String> createChildFolders(int count) {
        var ids = new ArrayList<String>(count);
        for (int i = 0; i < count; i++) {
            var doc = session.createDocumentModel(testFolder.getPathAsString(), "child" + i, "Folder");
            doc = session.createDocument(doc);
            ids.add(doc.getId());
        }
        session.save();
        return ids;
    }

    @Test
    public void testRollbackImportDeletesRecentChildren() throws OperationException {
        var ids = createChildFolders(3);
        // A nested document must be removed by cascade, not listed explicitly
        var nested = session.createDocumentModel(testFolder.getPathAsString() + "/child0", "nested", "Folder");
        nested = session.createDocument(nested);
        session.save();
        var nestedId = nested.getId();

        try (var ctx = new OperationContext(session)) {
            var params = new HashMap<String, Object>();
            params.put("parentId", testFolder.getId());
            params.put("ids", String.join(",", ids));
            automationService.run(ctx, FolderDropRollbackImportOp.ID, params);
        }
        session.save();

        for (var id : ids) {
            assertFalse("Document should have been hard-deleted: " + id, session.exists(new IdRef(id)));
        }
        assertFalse("Nested document should have been cascade-deleted", session.exists(new IdRef(nestedId)));
    }

    @Test
    public void testRollbackImportRefusesNonChild() {
        // A document that is NOT a child of testFolder
        var outside = session.createDocumentModel("/", "outside", "Folder");
        outside = session.createDocument(outside);
        session.save();
        var outsideId = outside.getId();

        try (var ctx = new OperationContext(session)) {
            var params = new HashMap<String, Object>();
            params.put("parentId", testFolder.getId());
            params.put("ids", outsideId);
            automationService.run(ctx, FolderDropRollbackImportOp.ID, params);
            fail("Expected a DocumentSecurityException for a document outside the parent");
        } catch (OperationException | NuxeoException e) {
            assertTrue(getRootMessage(e).contains("is not a direct child of"));
        }
        assertTrue("The document must not have been deleted", session.exists(new IdRef(outsideId)));
    }

    @Test
    @Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:test-rollback-max-age.xml")
    public void testRollbackImportRefusesOldDocuments() {
        var ids = createChildFolders(1);
        var id = ids.get(0);

        try (var ctx = new OperationContext(session)) {
            var params = new HashMap<String, Object>();
            params.put("parentId", testFolder.getId());
            params.put("ids", id);
            automationService.run(ctx, FolderDropRollbackImportOp.ID, params);
            fail("Expected a DocumentSecurityException: the max age is configured to 0s");
        } catch (OperationException | NuxeoException e) {
            assertTrue(getRootMessage(e).contains("is older than"));
        }
        assertTrue("The document must not have been deleted", session.exists(new IdRef(id)));
    }

    /**
     * A grand-child is not a direct child: it must be refused even though it lives under the parent.
     * Only top-level ids are meant to be passed, Nuxeo cascades the rest.
     */
    @Test
    public void testRollbackImportRefusesNonDirectChild() {
        var ids = createChildFolders(1);
        var nested = session.createDocumentModel(testFolder.getPathAsString() + "/child0", "nested", "Folder");
        nested = session.createDocument(nested);
        session.save();
        var nestedId = nested.getId();

        try (var ctx = new OperationContext(session)) {
            var params = new HashMap<String, Object>();
            params.put("parentId", testFolder.getId());
            params.put("ids", nestedId);
            automationService.run(ctx, FolderDropRollbackImportOp.ID, params);
            fail("Expected a DocumentSecurityException for a grand-child");
        } catch (OperationException | NuxeoException e) {
            assertTrue(getRootMessage(e).contains("is not a direct child of"));
        }
        assertTrue(session.exists(new IdRef(nestedId)));
        assertTrue(session.exists(new IdRef(ids.get(0))));
    }

    @Test
    public void testRollbackImportIgnoresUnknownIds() throws OperationException {
        /*
          Unknown ids are skipped silently; the operation must not fail. Use a random UUID: the
          all-zeroes one is the repository root id on a real instance, which makes the test pass
          for the wrong reason (the root is rejected as "not a direct child", not skipped).
        */
        var unknownId = UUID.randomUUID().toString();
        assertFalse(session.exists(new IdRef(unknownId)));
        try (var ctx = new OperationContext(session)) {
            var params = new HashMap<String, Object>();
            params.put("parentId", testFolder.getId());
            params.put("ids", unknownId + ", , ");
            automationService.run(ctx, FolderDropRollbackImportOp.ID, params);
        }
    }

    // ==================== Contribution Merge Tests ====================

    /**
     * A contribution that only sets a callbackChain must not reset the deny patterns contributed
     * before it. This used to silently drop the whole filter configuration.
     */
    @Test
    @Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:test-deny-patterns.xml")
    @Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:test-callback-chain.xml")
    public void testCallbackChainContributionKeepsDenyPatterns() {
        assertTrue(service.hasCallbackChain());
        assertEquals("javascript.testFolderDropCallback", service.getCallbackChain());
        // The deny patterns contributed by test-deny-patterns.xml must still be active
        assertEquals(2, service.getMimeTypeDenyPatterns().size());
        assertTrue(service.isMimeTypeDenied("video/mp4"));
        assertTrue(service.isFilterHiddenFiles());
    }

    /**
     * Symmetrically, a contribution that only disables the hidden-file filter must not reset a
     * callback chain contributed before it.
     */
    @Test
    @Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:test-callback-chain.xml")
    @Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:test-no-hidden-filter.xml")
    public void testFilterContributionKeepsCallbackChain() {
        assertFalse(service.isFilterHiddenFiles());
        assertTrue(service.hasCallbackChain());
        assertEquals("javascript.testFolderDropCallback", service.getCallbackChain());
    }

    // ==================== Drop Limits Tests ====================

    @Test
    public void testMaxFilesDefaultComesFromConfigurationService() {
        assertEquals(FolderDropServiceImpl.DEFAULT_MAX_FILES, service.getMaxFiles());
        assertEquals(FolderDropServiceImpl.DEFAULT_MAX_TOTAL_SIZE, service.getMaxTotalSizeInBytes());
    }

    @Test
    @Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:test-small-limits.xml")
    public void testTooManyFilesIsRejected() {
        assertEquals(2, service.getMaxFiles());
        // TREE_JSON holds 3 files
        try {
            service.resolveTypes(session, TREE_JSON, testFolder.getPathAsString());
            fail("Expected NuxeoException for too many files");
        } catch (NuxeoException e) {
            assertTrue(e.getMessage().contains("Too many files"));
            assertTrue(e.getMessage().contains(FolderDropServiceImpl.PROP_MAX_FILES));
        }
    }

    @Test
    @Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:test-small-limits.xml")
    public void testTotalSizeTooLargeIsRejected() {
        assertEquals(1000L, service.getMaxTotalSizeInBytes());
        // TREE_CLEAN holds a single 12345-byte file
        try {
            service.resolveTypes(session, TREE_CLEAN, testFolder.getPathAsString());
            fail("Expected NuxeoException for a too large total size");
        } catch (NuxeoException e) {
            assertTrue(e.getMessage().contains("Total size of the drop"));
            assertTrue(e.getMessage().contains(FolderDropServiceImpl.PROP_MAX_TOTAL_SIZE));
        }
    }

    @Test
    public void testTooManyItemsIsRejected() {
        var sb = new StringBuilder("[");
        for (int i = 0; i < FolderDropServiceImpl.MAX_ITEMS + 1; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"name\":\"f").append(i).append("\",\"relativePath\":\"f").append(i).append(
                    "\",\"isFolder\":true,\"mimeType\":\"\",\"size\":0}");
        }
        sb.append(']');
        try {
            service.resolveTypes(session, sb.toString(), testFolder.getPathAsString());
            fail("Expected NuxeoException for too many items");
        } catch (NuxeoException e) {
            assertTrue(e.getMessage().contains("Too many items in tree"));
        }
    }

    // ==================== Callback Chain Error Propagation Tests ====================

    @Test
    @Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:test-callback-error.xml")
    public void testCallbackChainErrorPropagates() {
        assertTrue(service.hasCallbackChain());
        try {
            service.resolveTypes(session, TREE_JSON, testFolder.getPathAsString());
            fail("Expected NuxeoException from failing callback chain");
        } catch (NuxeoException e) {
            assertTrue(e.getMessage().contains("Callback chain"));
            assertTrue(e.getMessage().contains("failed for item"));
            assertTrue(e.getMessage().contains("Custom validation error"));
        }
    }

    // ==================== Preset docType Tests ====================

    @Test
    public void testPresetDocTypesAreKeptWithoutCallback() throws IOException {
        var items = (ArrayNode) MAPPER.readTree(
                service.resolveTypes(session, TREE_WITH_PRESETS, testFolder.getPathAsString()));
        assertEquals(4, items.size());
        assertEquals("OrderedFolder", items.get(0).get("docType").asText());
        assertTrue(items.get(1).get("docType").isNull());
        assertEquals("Note", items.get(2).get("docType").asText());
        // An explicit null is not a preset: the default applies.
        assertEquals("Folder", items.get(3).get("docType").asText());
    }

    @Test
    @Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:test-callback-chain.xml")
    public void testPresetDocTypesSkipTheCallbackChain() throws IOException {
        var items = (ArrayNode) MAPPER.readTree(
                service.resolveTypes(session, TREE_WITH_PRESETS, testFolder.getPathAsString()));
        // The test chain would return Workspace for folders and File for image/*.
        assertEquals("OrderedFolder", items.get(0).get("docType").asText());
        assertEquals("File", items.get(1).get("docType").asText());
        assertEquals("Note", items.get(2).get("docType").asText());
        assertEquals("Workspace", items.get(3).get("docType").asText());
    }

    @Test
    @Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:test-callback-chain.xml")
    public void testFoldersOnlyTreeIsResolved() throws IOException {
        var foldersOnly = """
                [
                  {"name": "folder1", "relativePath": "folder1", "isFolder": true, "mimeType": "", "size": 0},
                  {"name": "subfolder", "relativePath": "folder1/subfolder", "isFolder": true, "mimeType": "",
                   "size": 0}
                ]
                """;
        var items = (ArrayNode) MAPPER.readTree(
                service.resolveTypes(session, foldersOnly, testFolder.getPathAsString()));
        assertEquals(2, items.size());
        assertEquals("Workspace", items.get(0).get("docType").asText());
        assertEquals("Workspace", items.get(1).get("docType").asText());
    }

    @Test
    public void testUnknownPresetDocTypeIsRejected() {
        var tree = "[{\"name\":\"file1.pdf\",\"relativePath\":\"file1.pdf\",\"isFolder\":false,"
                + "\"mimeType\":\"application/pdf\",\"size\":10,\"batchFileIndex\":0,\"docType\":\"NoSuchType\"}]";
        try {
            service.resolveTypes(session, tree, testFolder.getPathAsString());
            fail("Expected NuxeoException for an unknown document type");
        } catch (NuxeoException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("unknown document type 'NoSuchType'"));
            assertTrue(e.getMessage(), e.getMessage().contains("file1.pdf"));
        }
    }

    @Test
    public void testNonFolderishPresetDocTypeForFolderIsRejected() {
        var tree = "[{\"name\":\"folder1\",\"relativePath\":\"folder1\",\"isFolder\":true,"
                + "\"mimeType\":\"\",\"size\":0,\"docType\":\"File\"}]";
        try {
            service.resolveTypes(session, tree, testFolder.getPathAsString());
            fail("Expected NuxeoException for a non-folderish folder type");
        } catch (NuxeoException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("'File' is not folderish"));
        }
    }
}
