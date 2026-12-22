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
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.IOException;
import java.util.HashMap;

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
import org.nuxeo.ecm.core.api.NuxeoException;
import org.nuxeo.ecm.platform.test.PlatformFeature;
import org.nuxeo.runtime.test.runner.Deploy;
import org.nuxeo.runtime.test.runner.Features;
import org.nuxeo.runtime.test.runner.FeaturesRunner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import nuxeo.labs.folderdrop.FolderDropService.ValidationResult;

/**
 * Tests of the validation chain: {@link FolderDropService#validateTree} and the {@code FolderDrop.ValidateTree}
 * operation. The behavior of the test chain depends on the file names of the tree, see
 * {@code test-validation-chain.xml}.
 *
 * @since 2025.8
 */
@RunWith(FeaturesRunner.class)
@Features({ PlatformFeature.class })
@Deploy("org.nuxeo.ecm.automation.core")
@Deploy("org.nuxeo.ecm.automation.scripting")
@Deploy("org.nuxeo.ecm.platform.types")
@Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core")
public class TestFolderDropValidation {

    protected static final ObjectMapper MAPPER = new ObjectMapper();

    protected static final String VALIDATION_XML =
            "nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:test-validation-chain.xml";

    /** Two levels, no trigger name: accepted by the test chain. */
    protected static final String SHALLOW_TREE = """
            [
              {"name": "folder1", "relativePath": "folder1", "isFolder": true, "mimeType": "", "size": 0},
              {"name": "a.pdf", "relativePath": "folder1/a.pdf", "isFolder": false,
               "mimeType": "application/pdf", "size": 10}
            ]
            """;

    /** Three levels, no trigger name: rejected by the test chain. */
    protected static final String DEEP_TREE = """
            [
              {"name": "folder1", "relativePath": "folder1", "isFolder": true, "mimeType": "", "size": 0},
              {"name": "sub", "relativePath": "folder1/sub", "isFolder": true, "mimeType": "", "size": 0},
              {"name": "a.pdf", "relativePath": "folder1/sub/a.pdf", "isFolder": false,
               "mimeType": "application/pdf", "size": 10}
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
        testFolder = session.createDocumentModel("/", "test-validation", "Folder");
        testFolder = session.createDocument(testFolder);
        session.save();
    }

    /** A tree with a single top-level file named {@code fileName}. */
    protected static String treeWith(String fileName) {
        return """
                [
                  {"name": "%s", "relativePath": "%s", "isFolder": false, "mimeType": "text/plain", "size": 1}
                ]
                """.formatted(fileName, fileName);
    }

    protected ValidationResult validate(String treeJson) {
        return service.validateTree(session, testFolder, treeJson);
    }

    protected void assertValidationFails(String treeJson, String expectedMessagePart) {
        try {
            validate(treeJson);
            fail("Expected a NuxeoException: the import must not start");
        } catch (NuxeoException e) {
            assertTrue(e.getMessage(), e.getMessage().contains(expectedMessagePart));
        }
    }

    protected JsonNode runOperation(String treeJson) throws OperationException, IOException {
        try (var ctx = new OperationContext(session)) {
            var params = new HashMap<String, Object>();
            params.put("parentId", testFolder.getId());
            params.put("treeJson", treeJson);
            var blob = (Blob) automationService.run(ctx, FolderDropValidateTreeOp.ID, params);
            return MAPPER.readTree(blob.getString());
        }
    }

    // ==================== Without a validation chain ====================

    @Test
    public void testAcceptedWithoutValidationChain() {
        assertFalse(service.hasValidationChain());
        assertEquals(ValidationResult.ACCEPTED, validate(DEEP_TREE));
    }

    @Test
    public void testOperationAcceptsWithoutValidationChain() throws OperationException, IOException {
        var json = runOperation(DEEP_TREE);
        assertFalse(json.get("rejected").asBoolean());
        assertTrue(json.get("message").isNull());
    }

    // ==================== Chain contract ====================

    @Test
    @Deploy(VALIDATION_XML)
    public void testChainReceivesTheTree() throws IOException {
        var tree = """
                [
                  {"name": "projects", "relativePath": "projects", "isFolder": true, "mimeType": "", "size": 0,
                   "docType": "Folder"},
                  {"name": "specs", "relativePath": "projects/specs", "isFolder": true, "mimeType": "", "size": 0},
                  {"name": "echo.txt", "relativePath": "projects/specs/echo.txt", "isFolder": false,
                   "mimeType": "text/plain", "size": 100, "title": "Echo", "docType": "File"},
                  {"name": "logo.png", "relativePath": "projects/logo.png", "isFolder": false,
                   "mimeType": "image/png", "size": 50, "batchFileIndex": 3}
                ]
                """;
        var result = validate(tree);
        assertTrue(result.rejected());
        var received = MAPPER.readTree(result.message());

        assertEquals(testFolder.getPathAsString(), received.get("input").asText());
        assertEquals(2, received.get("file_count").asLong());
        assertEquals(2, received.get("folder_count").asLong());
        assertEquals(150, received.get("total_size").asLong());
        assertEquals(3, received.get("max_depth").asLong());

        var items = received.get("items");
        assertEquals(4, items.size());
        var folder = items.get(0);
        assertEquals("projects", folder.get("name").asText());
        assertEquals("projects", folder.get("relative_path").asText());
        assertTrue(folder.get("is_folder").asBoolean());
        assertEquals("", folder.get("mime_type").asText());
        assertEquals(0, folder.get("size").asLong());
        assertEquals("projects", folder.get("title").asText());
        assertEquals("Folder", folder.get("doc_type").asText());

        // No known type: no doc_type at all, i.e. "automatic"
        assertFalse(items.get(1).has("doc_type"));

        var echo = items.get(2);
        assertEquals("projects/specs/echo.txt", echo.get("relative_path").asText());
        assertFalse(echo.get("is_folder").asBoolean());
        assertEquals("text/plain", echo.get("mime_type").asText());
        assertEquals(100, echo.get("size").asLong());
        assertEquals("Echo", echo.get("title").asText());
        assertEquals("File", echo.get("doc_type").asText());

        // Title defaults to the name; client-only fields are not passed on
        var logo = items.get(3);
        assertEquals("logo.png", logo.get("title").asText());
        assertFalse(logo.has("doc_type"));
        assertFalse(logo.has("batchFileIndex"));
        assertFalse(logo.has("relativePath"));
        assertFalse(logo.has("isFolder"));
    }

    @Test
    @Deploy(VALIDATION_XML)
    public void testAccepted() {
        assertTrue(service.hasValidationChain());
        assertEquals(ValidationResult.ACCEPTED, validate(SHALLOW_TREE));
    }

    @Test
    @Deploy(VALIDATION_XML)
    public void testRejectedWithMessage() {
        assertEquals(new ValidationResult(true, "At most 2 levels"), validate(DEEP_TREE));
    }

    @Test
    @Deploy(VALIDATION_XML)
    public void testRejectedWithoutMessage() {
        assertEquals(new ValidationResult(true, null), validate(treeWith("no-message.txt")));
    }

    @Test
    @Deploy(VALIDATION_XML)
    public void testRejectedFalseIsAccepted() {
        // The message is ignored when the import is not rejected
        assertEquals(ValidationResult.ACCEPTED, validate(treeWith("not-rejected.txt")));
    }

    // ==================== Fail closed ====================

    @Test
    @Deploy(VALIDATION_XML)
    public void testChainErrorFails() {
        assertValidationFails(treeWith("throw.txt"), "Validation boom");
        assertValidationFails(treeWith("throw.txt"), "Validation chain 'javascript.testFolderDropValidation'");
    }

    @Test
    @Deploy(VALIDATION_XML)
    public void testNonStringResultFails() {
        assertValidationFails(treeWith("not-a-string.txt"), "must set FolderDrop_ValidationResult to a JSON string");
    }

    @Test
    @Deploy(VALIDATION_XML)
    public void testInvalidJsonResultFails() {
        assertValidationFails(treeWith("invalid-json.txt"), "invalid JSON");
    }

    @Test
    @Deploy(VALIDATION_XML)
    public void testInvalidTreeFails() {
        assertValidationFails("{\"name\": \"a.pdf\"}", "expected a JSON array");
        assertValidationFails("[42]", "expected a JSON object");
    }

    // ==================== Operation ====================

    @Test
    @Deploy(VALIDATION_XML)
    public void testOperationReturnsTheResult() throws OperationException, IOException {
        var json = runOperation(DEEP_TREE);
        assertTrue(json.get("rejected").asBoolean());
        assertEquals("At most 2 levels", json.get("message").asText());

        json = runOperation(SHALLOW_TREE);
        assertFalse(json.get("rejected").asBoolean());
        assertTrue(json.get("message").isNull());
    }

    // ==================== Contribution merge ====================

    @Test
    @Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:test-callback-chain.xml")
    @Deploy(VALIDATION_XML)
    public void testValidationChainContributionKeepsCallbackChain() {
        assertEquals("javascript.testFolderDropValidation", service.getValidationChain());
        assertEquals("javascript.testFolderDropCallback", service.getCallbackChain());
    }

    @Test
    @Deploy(VALIDATION_XML)
    @Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:test-deny-patterns.xml")
    public void testFilterContributionKeepsValidationChain() {
        assertTrue(service.isMimeTypeDenied("video/mp4"));
        assertEquals("javascript.testFolderDropValidation", service.getValidationChain());
    }

    @Test
    @Deploy(VALIDATION_XML)
    public void testResolveTypesDoesNotRunTheValidationChain() {
        // The editor resolves folder types with partial trees: the validation chain must not see them
        assertTrue(service.resolveTypes(session, DEEP_TREE, testFolder.getPathAsString()).contains("folder1"));
    }
}
