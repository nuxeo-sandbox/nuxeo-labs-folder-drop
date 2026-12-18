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

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.Serializable;

import jakarta.inject.Inject;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.nuxeo.ecm.core.api.Blobs;
import org.nuxeo.ecm.core.api.CoreSession;
import org.nuxeo.ecm.core.api.DocumentModel;
import org.nuxeo.ecm.core.api.NuxeoException;
import org.nuxeo.ecm.platform.test.PlatformFeature;
import org.nuxeo.runtime.test.runner.Deploy;
import org.nuxeo.runtime.test.runner.Features;
import org.nuxeo.runtime.test.runner.FeaturesRunner;

/**
 * Covers {@link FolderDropEnforcementListener}: off by default, and enforcing the plugin filters on
 * every document creation once explicitly enabled.
 *
 * @since 2025.6
 */
@RunWith(FeaturesRunner.class)
@Features({ PlatformFeature.class })
@Deploy("org.nuxeo.ecm.platform.types")
@Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core")
public class TestFolderDropEnforcementListener {

    @Inject
    protected CoreSession session;

    protected DocumentModel testFolder;

    @Before
    public void init() {
        testFolder = session.createDocumentModel("/", "test-enforcement", "Folder");
        testFolder = session.createDocument(testFolder);
        session.save();
    }

    protected DocumentModel newFileWithTitle(String name, String title) {
        var doc = session.createDocumentModel(testFolder.getPathAsString(), name, "File");
        doc.setPropertyValue("dc:title", title);
        return doc;
    }

    @Test
    public void testListenerIsDisabledByDefault() {
        // A dotted title is accepted: the listener must not do anything unless explicitly enabled
        var doc = session.createDocument(newFileWithTitle("dotted", ".DS_Store"));
        session.save();
        assertNotNull(doc);
        assertTrue(session.exists(doc.getRef()));
    }

    @Test
    @Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:test-enforce-on-create.xml")
    public void testHiddenNameIsRejectedWhenEnabled() {
        try {
            session.createDocument(newFileWithTitle("dotted", ".DS_Store"));
            session.save();
            fail("Expected the creation to be refused by the FolderDrop enforcement listener");
        } catch (NuxeoException e) {
            assertTrue(e.getMessage().contains("hidden file/folder name"));
        }
    }

    @Test
    @Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:test-enforce-on-create.xml")
    public void testRegularNameIsAcceptedWhenEnabled() {
        var doc = session.createDocument(newFileWithTitle("regular", "report.pdf"));
        session.save();
        assertTrue(session.exists(doc.getRef()));
    }

    @Test
    @Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:test-deny-patterns.xml")
    @Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:test-enforce-on-create.xml")
    public void testDeniedMimeTypeIsRejectedWhenEnabled() {
        var doc = newFileWithTitle("movie", "movie.mp4");
        var blob = Blobs.createBlob("not really a movie", "video/mp4", null, "movie.mp4");
        doc.setPropertyValue("file:content", (Serializable) blob);
        try {
            session.createDocument(doc);
            session.save();
            fail("Expected the creation to be refused by the FolderDrop enforcement listener");
        } catch (NuxeoException e) {
            assertTrue(e.getMessage().contains("denied MIME type"));
        }
    }

    @Test
    @Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:test-deny-patterns.xml")
    @Deploy("nuxeo.labs.folderdrop.nuxeo-labs-folder-drop-core:test-enforce-on-create.xml")
    public void testAllowedMimeTypeIsAcceptedWhenEnabled() {
        var doc = newFileWithTitle("doc", "report.pdf");
        var blob = Blobs.createBlob("hello", "application/pdf", null, "report.pdf");
        doc.setPropertyValue("file:content", (Serializable) blob);
        doc = session.createDocument(doc);
        session.save();
        assertTrue(session.exists(doc.getRef()));
    }
}
