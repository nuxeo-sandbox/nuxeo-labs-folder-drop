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

import static java.lang.Boolean.TRUE;
import static org.apache.commons.lang3.ObjectUtils.getIfNull;

import org.apache.commons.lang3.StringUtils;
import org.nuxeo.common.xmap.annotation.XNode;
import org.nuxeo.common.xmap.annotation.XObject;
import org.nuxeo.runtime.model.Descriptor;

/**
 * Descriptor for the FolderDrop service configuration.
 * <p>
 * Every element is optional. Contributions are merged in registration order (see {@link #merge}): an
 * element that is <b>absent</b> from a contribution leaves the value inherited from previously registered
 * contributions (or, for the filter settings, from the {@code org.nuxeo.web.ui.folderDrop.*}
 * configuration properties). An element that is <b>present but empty</b> explicitly resets the value.
 * This is why the fields are exposed as nullable raw strings: {@code null} means "not contributed",
 * {@code ""} means "contributed as empty".
 * <p>
 * Example XML contribution:
 * <pre>
 * &lt;extension target="nuxeo.labs.folderdrop.FolderDropService" point="configuration"&gt;
 *   &lt;configuration&gt;
 *     &lt;callbackChain&gt;myChainId&lt;/callbackChain&gt;
 *     &lt;validationChain&gt;myValidationChainId&lt;/validationChain&gt;
 *     &lt;mimeTypeDenyPatterns&gt;video/.*,application/x-executable&lt;/mimeTypeDenyPatterns&gt;
 *     &lt;filterHiddenFiles&gt;true&lt;/filterHiddenFiles&gt;
 *   &lt;/configuration&gt;
 * &lt;/extension&gt;
 * </pre>
 *
 * @since 2025.1
 */
@XObject("configuration")
public class FolderDropDescriptor implements Descriptor {

    @XNode("callbackChain")
    protected String callbackChain;

    /** @since 2025.8 */
    @XNode("validationChain")
    protected String validationChain;

    @XNode("mimeTypeDenyPatterns")
    protected String mimeTypeDenyPatterns;

    @XNode("filterHiddenFiles")
    protected String filterHiddenFiles;

    /**
     * There is a single configuration: every contribution is merged into it.
     *
     * @since 2025.10
     */
    @Override
    public String getId() {
        return UNIQUE_DESCRIPTOR_ID;
    }

    public String getCallbackChain() {
        return callbackChain;
    }

    /**
     * Returns the ID of the chain validating the whole tree before the upload, or null when not contributed.
     *
     * @since 2025.8
     */
    public String getValidationChain() {
        return validationChain;
    }

    public String getMimeTypeDenyPatterns() {
        return mimeTypeDenyPatterns;
    }

    /**
     * Returns {@link Boolean#TRUE} / {@link Boolean#FALSE} when the element was contributed, or
     * {@code null} when it was not contributed at all (so the caller can fall back to the
     * configuration property).
     * <p>
     * A contributed but blank value is interpreted as {@code true}, which preserves the historical
     * behavior.
     *
     * @since 2025.6
     */
    public Boolean isFilterHiddenFilesOrNull() {
        if (filterHiddenFiles == null) {
            return null;
        }
        if (StringUtils.isBlank(filterHiddenFiles)) {
            return TRUE;
        }
        return !"false".equalsIgnoreCase(filterHiddenFiles.trim());
    }

    /**
     * Returns a new descriptor where every element {@code other}, registered after this one, actually
     * contributed (non-null) overrides the value of this one.
     *
     * @since 2025.10
     */
    @Override
    public FolderDropDescriptor merge(Descriptor other) {
        var later = (FolderDropDescriptor) other;
        var merged = new FolderDropDescriptor();
        merged.callbackChain = getIfNull(later.callbackChain, callbackChain);
        merged.validationChain = getIfNull(later.validationChain, validationChain);
        merged.mimeTypeDenyPatterns = getIfNull(later.mimeTypeDenyPatterns, mimeTypeDenyPatterns);
        merged.filterHiddenFiles = getIfNull(later.filterHiddenFiles, filterHiddenFiles);
        return merged;
    }
}
