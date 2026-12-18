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
import org.nuxeo.ecm.platform.test.PlatformFeature;
import org.nuxeo.runtime.test.runner.Deploy;
import org.nuxeo.runtime.test.runner.Features;
import org.nuxeo.runtime.test.runner.FeaturesRunner;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Tests of {@link FolderDropService#getSubtypes} and the {@code FolderDrop.GetSubtypes} operation.
 *
 * @since 2025.7
 */
@RunWith(FeaturesRunner.class)
@Features({ PlatformFeature.class })
@Deploy("org.nuxeo.ecm.automation.core")
@Deploy("org.nuxeo.ecm.platform.types")
@Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core")
public class TestFolderDropSubtypes {

    protected static final ObjectMapper MAPPER = new ObjectMapper();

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
    @Deploy("org.nuxeo.ecm.automation.scripting")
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
}
