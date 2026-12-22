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
import static org.nuxeo.ecm.platform.types.localconfiguration.UITypesConfigurationConstants.UI_TYPES_CONFIGURATION_FACET;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Collectors;

import org.apache.commons.lang3.StringUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.nuxeo.ecm.automation.AutomationService;
import org.nuxeo.ecm.automation.OperationContext;
import org.nuxeo.ecm.automation.OperationException;
import org.nuxeo.ecm.core.api.CoreSession;
import org.nuxeo.ecm.core.api.DocumentModel;
import org.nuxeo.ecm.core.api.NuxeoException;
import org.nuxeo.ecm.core.api.PathRef;
import org.nuxeo.ecm.core.api.localconfiguration.LocalConfigurationService;
import org.nuxeo.ecm.core.schema.DocumentType;
import org.nuxeo.ecm.core.schema.SchemaManager;
import org.nuxeo.ecm.platform.types.localconfiguration.UITypesConfiguration;
import org.nuxeo.ecm.platform.types.localconfiguration.UITypesConfigurationConstants;
import org.nuxeo.runtime.api.Framework;
import org.nuxeo.runtime.model.ComponentContext;
import org.nuxeo.runtime.model.ComponentInstance;
import org.nuxeo.runtime.model.DefaultComponent;
import org.nuxeo.runtime.services.config.ConfigurationService;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Implementation of the {@link FolderDropService}.
 * <p>
 * Registers an extension point "configuration" that accepts a {@link FolderDropDescriptor}
 * with an optional callbackChain, validationChain, mimeTypeDenyPatterns, and filterHiddenFiles.
 * <p>
 * Contributions are <b>merged</b> in registration order: a contribution that omits an element leaves
 * the previously contributed value untouched. When no contribution provides a filter setting, the
 * value is read from the corresponding {@code org.nuxeo.web.ui.folderDrop.*} configuration property,
 * which is the very same source the Web UI client reads — this guarantees that client and server can
 * never disagree on the filters.
 *
 * @since 2025.1
 */
public class FolderDropServiceImpl extends DefaultComponent implements FolderDropService {

    private static final Logger log = LogManager.getLogger(FolderDropServiceImpl.class);

    public static final String EXT_POINT = "configuration";

    /**
     * Configuration property mirroring {@link FolderDropDescriptor#getMimeTypeDenyPatterns()}.
     *
     * @since 2025.6
     */
    public static final String PROP_MIME_TYPE_DENY_PATTERNS = "org.nuxeo.web.ui.folderDrop.mimeTypeDenyPatterns";

    /**
     * Configuration property mirroring {@link FolderDropDescriptor#isFilterHiddenFilesOrNull()}.
     *
     * @since 2025.6
     */
    public static final String PROP_FILTER_HIDDEN_FILES = "org.nuxeo.web.ui.folderDrop.filterHiddenFiles";

    /**
     * Configuration property: maximum number of files accepted in a single drop.
     *
     * @since 2025.6
     */
    public static final String PROP_MAX_FILES = "org.nuxeo.web.ui.folderDrop.maxFiles";

    /**
     * Configuration property: maximum cumulated size, in bytes, accepted in a single drop.
     *
     * @since 2025.6
     */
    public static final String PROP_MAX_TOTAL_SIZE = "org.nuxeo.web.ui.folderDrop.maxTotalSizeInBytes";

    /**
     * Default value of {@link #PROP_MAX_FILES}.
     *
     * @since 2025.6
     */
    public static final int DEFAULT_MAX_FILES = 500;

    /**
     * Default value of {@link #PROP_MAX_TOTAL_SIZE} (2 GB).
     *
     * @since 2025.6
     */
    public static final long DEFAULT_MAX_TOTAL_SIZE = 2147483648L;

    protected static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    /**
     * Absolute ceiling on the number of items accepted in a single drop, whatever {@link #PROP_MAX_FILES}
     * says. Folders are counted too, and a callback chain runs once per item inside a single
     * transaction, so this must stay within what one request can absorb.
     */
    protected static final int MAX_ITEMS = 5000;

    /**
     * Ceiling on the size of the tree JSON payload, checked before parsing it. 4 MB is roughly 10x what
     * {@link #MAX_ITEMS} items of realistic path length need.
     */
    protected static final int MAX_TREE_JSON_LENGTH = 4 * 1024 * 1024;

    /**
     * Number of items listed per rule in the message of a subtype rejection: the Web UI shows the first
     * line of the message, cut at 200 characters.
     *
     * @since 2025.9
     */
    protected static final int MAX_REJECTED_PATHS_SHOWN = 3;

    /** Contributions in registration order; the effective descriptor is the merge of all of them. */
    protected final List<FolderDropDescriptor> contributions = new ArrayList<>();

    /** Merge of all registered contributions. Null when nothing was contributed. */
    protected volatile FolderDropDescriptor descriptor;

    /**
     * Deny pattern source string the caches below were built from. Null only before the first
     * compilation: {@link #resolveDenyPatternSource()} never returns null.
     */
    protected volatile String cachedPatternSource;

    /** Compiled deny patterns, derived from the effective configuration and cached. */
    protected volatile List<Pattern> compiledDenyPatterns = List.of();

    /** Raw deny pattern strings, derived from the effective configuration and cached. */
    protected volatile List<String> denyPatternStrings = List.of();

    @Override
    public void registerContribution(Object contribution, String extensionPoint, ComponentInstance contributor) {
        if (EXT_POINT.equals(extensionPoint) && contribution instanceof FolderDropDescriptor contrib) {
            contributions.add(contrib);
            recomputeEffectiveDescriptor();
        }
    }

    @Override
    public void unregisterContribution(Object contribution, String extensionPoint, ComponentInstance contributor) {
        if (EXT_POINT.equals(extensionPoint) && contribution instanceof FolderDropDescriptor contrib) {
            contributions.remove(contrib);
            recomputeEffectiveDescriptor();
        }
    }

    @Override
    public void start(ComponentContext context) {
        super.start(context);
        // Fail fast on an invalid deny pattern rather than at the first drop.
        ensurePatterns();
        log.info("FolderDrop configuration: callbackChain='{}', validationChain='{}', filterHiddenFiles={}, "
                + "denyPatterns={}", getCallbackChain(), getValidationChain(), isFilterHiddenFiles(),
                denyPatternStrings);
    }

    /**
     * Rebuilds {@link #descriptor} by merging every registered contribution in order. A contribution
     * that omits an element leaves the value contributed before it untouched.
     */
    protected void recomputeEffectiveDescriptor() {
        if (contributions.isEmpty()) {
            descriptor = null;
        } else {
            var merged = new FolderDropDescriptor();
            for (var contrib : contributions) {
                merged.merge(contrib);
            }
            descriptor = merged;
        }
    }

    protected ConfigurationService getConfigurationService() {
        return Framework.getService(ConfigurationService.class);
    }

    @Override
    public boolean hasCallbackChain() {
        var current = descriptor;
        return current != null && StringUtils.isNotBlank(current.getCallbackChain());
    }

    @Override
    public String getCallbackChain() {
        var current = descriptor;
        return current != null ? current.getCallbackChain() : null;
    }

    @Override
    public boolean hasValidationChain() {
        return StringUtils.isNotBlank(getValidationChain());
    }

    @Override
    public String getValidationChain() {
        var current = descriptor;
        return current != null ? current.getValidationChain() : null;
    }

    @Override
    public boolean isFilterHiddenFiles() {
        var current = descriptor;
        if (current != null) {
            var contributed = current.isFilterHiddenFilesOrNull();
            if (contributed != null) {
                return contributed;
            }
        }
        // Not contributed: use the very same property the Web UI client reads.
        return getConfigurationService().getBoolean(PROP_FILTER_HIDDEN_FILES).orElse(TRUE);
    }

    /**
     * Returns the raw, comma-separated deny pattern string in effect: the contributed value when the
     * extension point provided one, the configuration property otherwise. Never returns null.
     */
    protected String resolveDenyPatternSource() {
        var current = descriptor;
        if (current != null && current.getMimeTypeDenyPatterns() != null) {
            return current.getMimeTypeDenyPatterns();
        }
        return getConfigurationService().getString(PROP_MIME_TYPE_DENY_PATTERNS, "");
    }

    /**
     * Compiles the deny patterns if the effective source string changed since the last compilation.
     *
     * @throws NuxeoException if one of the patterns is not a valid regular expression
     */
    protected synchronized void ensurePatterns() {
        var source = resolveDenyPatternSource();
        if (Objects.equals(source, cachedPatternSource)) {
            return;
        }
        var compiled = new ArrayList<Pattern>();
        var raw = new ArrayList<String>();
        if (StringUtils.isNotBlank(source)) {
            for (var part : source.split(",")) {
                var trimmed = part.trim();
                if (StringUtils.isNotBlank(trimmed)) {
                    try {
                        compiled.add(Pattern.compile(trimmed));
                        raw.add(trimmed);
                    } catch (PatternSyntaxException e) {
                        throw new NuxeoException(
                                "Invalid MIME type deny pattern '%s': %s".formatted(trimmed, e.getMessage()), e);
                    }
                }
            }
        }
        compiledDenyPatterns = List.copyOf(compiled);
        denyPatternStrings = List.copyOf(raw);
        cachedPatternSource = source;
    }

    @Override
    public List<String> getMimeTypeDenyPatterns() {
        ensurePatterns();
        // Already immutable (List.copyOf).
        return denyPatternStrings;
    }

    @Override
    public boolean isMimeTypeDenied(String mimeType) {
        if (StringUtils.isBlank(mimeType)) {
            return false;
        }
        ensurePatterns();
        for (var pattern : compiledDenyPatterns) {
            if (pattern.matcher(mimeType).matches()) {
                return true;
            }
        }
        return false;
    }

    @Override
    public int getMaxFiles() {
        return getConfigurationService().getInteger(PROP_MAX_FILES, DEFAULT_MAX_FILES);
    }

    @Override
    public long getMaxTotalSizeInBytes() {
        return getConfigurationService().getLong(PROP_MAX_TOTAL_SIZE, DEFAULT_MAX_TOTAL_SIZE);
    }

    @Override
    public String resolveTypes(CoreSession session, String treeJson, String parentPath) {
        var items = parseTree(treeJson);

        // Re-check the drop limits and the file filters server-side.
        validateLimits(items);
        validateFilters(items);
        validatePresetDocTypes(items);

        var parent = session.getDocument(new PathRef(parentPath));
        if (hasCallbackChain()) {
            resolveWithCallback(session, items, parent);
        } else {
            resolveDefaults(items);
        }
        // Every type is known now: check them before anything is created.
        validateSubtypes(parent, items);

        return items.toString();
    }

    /**
     * Parses the tree JSON received from the client, within the {@link #MAX_TREE_JSON_LENGTH} and
     * {@link #MAX_ITEMS} ceilings.
     *
     * @since 2025.8
     */
    protected ArrayNode parseTree(String treeJson) {
        if (treeJson != null && treeJson.length() > MAX_TREE_JSON_LENGTH) {
            throw new NuxeoException("Tree JSON is too large (%d bytes). Maximum allowed is %d".formatted(
                    treeJson.length(), MAX_TREE_JSON_LENGTH));
        }
        JsonNode parsed;
        try {
            parsed = OBJECT_MAPPER.readTree(treeJson);
        } catch (IOException e) {
            throw new NuxeoException("Failed to parse tree JSON", e);
        }
        if (!(parsed instanceof ArrayNode items)) {
            throw new NuxeoException("Invalid tree JSON: expected a JSON array");
        }
        if (items.size() > MAX_ITEMS) {
            throw new NuxeoException(
                    "Too many items in tree (%d). Maximum allowed is %d".formatted(items.size(), MAX_ITEMS));
        }
        return items;
    }

    @Override
    public ValidationResult validateTree(CoreSession session, DocumentModel parent, String treeJson) {
        if (!hasValidationChain()) {
            return ValidationResult.ACCEPTED;
        }
        var items = parseTree(treeJson);

        // The chain sees each item with the same names as the callback chain parameters.
        var chainItems = OBJECT_MAPPER.createArrayNode();
        long fileCount = 0;
        long folderCount = 0;
        long totalSize = 0;
        long maxDepth = 0;
        for (int i = 0; i < items.size(); i++) {
            if (!(items.get(i) instanceof ObjectNode obj)) {
                throw new NuxeoException("Invalid tree item at index %d: expected a JSON object".formatted(i));
            }
            var name = obj.path("name").asText("");
            var relativePath = obj.path("relativePath").asText(name);
            var isFolder = obj.path("isFolder").asBoolean(false);
            var size = isFolder ? 0 : Math.max(0, obj.path("size").asLong(0));

            var item = chainItems.addObject();
            item.put(PARAM_NAME, name);
            item.put(PARAM_RELATIVE_PATH, relativePath);
            item.put(PARAM_IS_FOLDER, isFolder);
            item.put(PARAM_MIME_TYPE, isFolder ? "" : obj.path("mimeType").asText(""));
            item.put(PARAM_SIZE, size);
            item.put(TREE_ITEM_TITLE, StringUtils.defaultIfBlank(obj.path("title").asText(""), name));
            var docType = getPresetDocType(obj);
            if (docType != null) {
                item.put(TREE_ITEM_DOC_TYPE, docType);
            }

            if (isFolder) {
                folderCount++;
            } else {
                fileCount++;
                totalSize += size;
            }
            maxDepth = Math.max(maxDepth, StringUtils.countMatches(relativePath, '/') + 1);
        }

        var params = new HashMap<String, Object>();
        params.put(PARAM_TREE_JSON, chainItems.toString());
        params.put(PARAM_FILE_COUNT, fileCount);
        params.put(PARAM_FOLDER_COUNT, folderCount);
        params.put(PARAM_TOTAL_SIZE, totalSize);
        params.put(PARAM_MAX_DEPTH, maxDepth);

        var chainId = getValidationChain();
        try (var ctx = new OperationContext(session)) {
            ctx.setInput(parent);
            Framework.getService(AutomationService.class).run(ctx, chainId, params);
            return readValidationResult(chainId, ctx.get(VALIDATION_RESULT_CTX_VAR));
        } catch (OperationException e) {
            throw new NuxeoException("Validation chain '%s' failed: %s".formatted(chainId, getRootMessage(e)), e);
        }
    }

    /**
     * Reads the {@link #VALIDATION_RESULT_CTX_VAR} value set by the validation chain. An invalid value
     * fails: when in doubt, the import must not start.
     *
     * @since 2025.8
     */
    protected ValidationResult readValidationResult(String chainId, Object result) {
        if (result == null) {
            return ValidationResult.ACCEPTED;
        }
        if (!(result instanceof String resultStr)) {
            throw new NuxeoException("Validation chain '%s' must set %s to a JSON string, got a %s".formatted(
                    chainId, VALIDATION_RESULT_CTX_VAR, result.getClass().getName()));
        }
        if (StringUtils.isBlank(resultStr)) {
            return ValidationResult.ACCEPTED;
        }
        JsonNode json;
        try {
            json = OBJECT_MAPPER.readTree(resultStr);
        } catch (IOException e) {
            throw new NuxeoException("Validation chain '%s' set %s to invalid JSON: %s".formatted(chainId,
                    VALIDATION_RESULT_CTX_VAR, e.getMessage()), e);
        }
        if (!json.isObject()) {
            throw new NuxeoException("Validation chain '%s' must set %s to a JSON object".formatted(chainId,
                    VALIDATION_RESULT_CTX_VAR));
        }
        if (!json.path("rejected").asBoolean(false)) {
            return ValidationResult.ACCEPTED;
        }
        var message = json.path("message").asText("");
        return new ValidationResult(true, StringUtils.isBlank(message) ? null : message);
    }

    /**
     * Returns the message of the deepest cause that has one: automation wraps the actual error.
     *
     * @since 2025.8
     */
    protected static String getRootMessage(Throwable e) {
        var rootMessage = e.getMessage();
        for (var cause = e.getCause(); cause != null; cause = cause.getCause()) {
            if (cause.getMessage() != null) {
                rootMessage = cause.getMessage();
            }
        }
        return rootMessage;
    }

    /**
     * Enforces the {@code maxFiles} and {@code maxTotalSizeInBytes} limits server-side.
     * <p>
     * The Web UI applies the same limits before uploading, but a client is free not to, so the limits
     * must also be checked here to be worth anything.
     *
     * @since 2025.6
     */
    protected void validateLimits(ArrayNode items) {
        var maxFiles = getMaxFiles();
        var maxTotalSize = getMaxTotalSizeInBytes();

        var fileCount = 0;
        var totalSize = 0L;
        for (int i = 0; i < items.size(); i++) {
            var item = items.get(i);
            if (!(item instanceof ObjectNode obj) || obj.path("isFolder").asBoolean(false)) {
                continue;
            }
            fileCount++;
            var size = obj.path("size").asLong(0);
            if (size > 0) {
                totalSize += size;
            }
        }

        if (maxFiles > 0 && fileCount > maxFiles) {
            throw new NuxeoException(
                    "Too many files in the drop (%d). Maximum allowed is %d (%s)".formatted(fileCount, maxFiles,
                            PROP_MAX_FILES));
        }
        if (maxTotalSize > 0 && totalSize > maxTotalSize) {
            throw new NuxeoException(
                    "Total size of the drop (%d bytes) exceeds the maximum allowed (%d bytes, %s)".formatted(totalSize,
                            maxTotalSize, PROP_MAX_TOTAL_SIZE));
        }
    }

    /**
     * Validates all items against configured file filters.
     * <p>
     * Throws a NuxeoException if any denied items are found, listing them with reasons.
     * <p>
     * Note that these filters are a convenience, not a security control: document creation itself is
     * performed by the client through the standard REST API, so a client that does not call this
     * operation is not affected by them. Real enforcement requires a core event listener.
     */
    protected void validateFilters(ArrayNode items) {
        var filterHidden = isFilterHiddenFiles();
        ensurePatterns();
        var hasDenyPatterns = !compiledDenyPatterns.isEmpty();

        if (!filterHidden && !hasDenyPatterns) {
            return;
        }

        var rejectedItems = new ArrayList<String>();

        for (int i = 0; i < items.size(); i++) {
            var item = items.get(i);
            if (!(item instanceof ObjectNode obj)) {
                throw new NuxeoException("Invalid tree item at index %d: expected a JSON object".formatted(i));
            }
            var name = obj.path("name").asText("");
            var isFolder = obj.path("isFolder").asBoolean(false);
            var mimeType = obj.path("mimeType").asText("");
            var relativePath = obj.path("relativePath").asText(name);

            // Check hidden files/folders
            if (filterHidden && !name.isEmpty() && name.charAt(0) == '.') {
                rejectedItems.add(relativePath + " (hidden file/folder)");
                continue;
            }

            // Check MIME type deny patterns (only for files, not folders)
            if (!isFolder && hasDenyPatterns && isMimeTypeDenied(mimeType)) {
                rejectedItems.add(relativePath + " (denied MIME type: " + mimeType + ")");
            }
        }

        if (!rejectedItems.isEmpty()) {
            throw new NuxeoException("The following items are rejected by the server-side FolderDrop filters: "
                    + rejectedItems
                    + ". If this is unexpected, check that '" + PROP_FILTER_HIDDEN_FILES + "' and '"
                    + PROP_MIME_TYPE_DENY_PATTERNS + "' are configured consistently for the client and the server.");
        }
    }

    /**
     * Returns the non-blank "docType" an item was received with, or null when it has none.
     *
     * @since 2025.7
     */
    protected static String getPresetDocType(ObjectNode obj) {
        var node = obj.get("docType");
        if (node == null || !node.isTextual() || StringUtils.isBlank(node.asText())) {
            return null;
        }
        return node.asText();
    }

    /**
     * Checks the types items were received with: they must exist, and be folderish for a folder.
     * Catching this here gives one clear message before anything is created, instead of a failure in
     * the middle of the import.
     *
     * @since 2025.7
     */
    protected void validatePresetDocTypes(ArrayNode items) {
        var schemaManager = Framework.getService(SchemaManager.class);
        var rejectedItems = new ArrayList<String>();
        for (int i = 0; i < items.size(); i++) {
            if (!(items.get(i) instanceof ObjectNode obj)) {
                continue;
            }
            var preset = getPresetDocType(obj);
            if (preset == null) {
                continue;
            }
            var relativePath = obj.path("relativePath").asText(obj.path("name").asText(""));
            var docType = schemaManager.getDocumentType(preset);
            if (docType == null) {
                rejectedItems.add(relativePath + " (unknown document type '" + preset + "')");
            } else if (obj.path("isFolder").asBoolean(false) && !docType.isFolder()) {
                rejectedItems.add(relativePath + " (document type '" + preset + "' is not folderish)");
            }
        }
        if (!rejectedItems.isEmpty()) {
            throw new NuxeoException("Invalid document types: " + rejectedItems);
        }
    }

    /**
     * Resolves types using defaults: folders get "Folder", files get null (FileManager.Import).
     * Items received with a docType keep it.
     */
    protected void resolveDefaults(ArrayNode items) {
        for (int i = 0; i < items.size(); i++) {
            var item = items.get(i);
            if (!(item instanceof ObjectNode obj)) {
                throw new NuxeoException("Invalid tree item at index %d: expected a JSON object".formatted(i));
            }
            if (getPresetDocType(obj) != null) {
                continue;
            }
            var isFolder = obj.path("isFolder").asBoolean(false);
            if (isFolder) {
                obj.put("docType", "Folder");
            } else {
                obj.putNull("docType");
            }
        }
    }

    /**
     * Resolves types by calling the configured automation chain for each item.
     * <p>
     * The chain receives the parent document as input and item properties as parameters.
     * It must set the context variable {@link #CALLBACK_RESULT_CTX_VAR} to a JSON string
     * like {@code {"docType": "MyType"}}.
     * <p>
     * Items received with a docType keep it and are not passed to the chain.
     */
    protected void resolveWithCallback(CoreSession session, ArrayNode items, DocumentModel parentDoc) {
        var chainId = getCallbackChain();
        var automationService = Framework.getService(AutomationService.class);

        for (int i = 0; i < items.size(); i++) {
            var item = items.get(i);
            if (!(item instanceof ObjectNode obj)) {
                throw new NuxeoException("Invalid tree item at index %d: expected a JSON object".formatted(i));
            }
            if (getPresetDocType(obj) != null) {
                continue;
            }
            var name = obj.path("name").asText("");
            var isFolder = obj.path("isFolder").asBoolean(false);
            var mimeType = obj.path("mimeType").asText("");
            var size = obj.path("size").asLong(0);
            var relativePath = obj.path("relativePath").asText("");

            /*
              One OperationContext per item, on purpose. Reusing a single context across items
              would be marginally cheaper but would leak every context variable the chain sets from
              one item to the next, which silently changes the behavior of existing chains. Isolation
              wins over a negligible allocation.
            */
            try (var ctx = new OperationContext(session)) {
                ctx.setInput(parentDoc);
                var params = new HashMap<String, Object>();
                params.put(PARAM_NAME, name);
                params.put(PARAM_IS_FOLDER, isFolder);
                params.put(PARAM_MIME_TYPE, mimeType);
                params.put(PARAM_SIZE, size);
                params.put(PARAM_RELATIVE_PATH, relativePath);

                automationService.run(ctx, chainId, params);

                var result = ctx.get(CALLBACK_RESULT_CTX_VAR);
                if (result != null && !(result instanceof String)) {
                    throw new NuxeoException("Callback chain '%s' must set %s to a JSON string, got a %s".formatted(
                            chainId, CALLBACK_RESULT_CTX_VAR, result.getClass().getName()));
                }
                var resultStr = (String) result;
                if (StringUtils.isNotBlank(resultStr)) {
                    var resultJson = OBJECT_MAPPER.readTree(resultStr);
                    var docTypeNode = resultJson.get("docType");
                    if (docTypeNode != null && !docTypeNode.isNull()) {
                        obj.put("docType", docTypeNode.asText());
                    } else {
                        setDefaultDocType(obj, isFolder);
                    }
                } else {
                    setDefaultDocType(obj, isFolder);
                }
            } catch (OperationException | IOException e) {
                throw new NuxeoException(
                        "Callback chain '%s' failed for item '%s': %s".formatted(chainId, relativePath,
                                getRootMessage(e)),
                        e);
            }
        }
    }

    protected void setDefaultDocType(ObjectNode obj, boolean isFolder) {
        if (isFolder) {
            obj.put("docType", "Folder");
        } else {
            obj.putNull("docType");
        }
    }

    @Override
    public String getSubtypes(CoreSession session, DocumentModel parent) {
        var schemaManager = Framework.getService(SchemaManager.class);
        var uiTypesConfiguration = getUITypesConfiguration(parent);

        var root = OBJECT_MAPPER.createObjectNode();
        var described = new TreeSet<String>();

        root.put("parentType", parent.getType());
        root.put("hasCallbackChain", hasCallbackChain());
        var parentSubtypes = new TreeSet<>(UITypesConfigurationConstants.computeSubtypes(parent));
        parentSubtypes.forEach(root.putArray("parentSubtypes")::add);
        described.addAll(parentSubtypes);

        var containers = root.putObject("containerSubtypes");
        var folderishTypes = Arrays.stream(schemaManager.getDocumentTypes())
                                   .filter(DocumentType::isFolder)
                                   .sorted(Comparator.comparing(DocumentType::getName))
                                   .toList();
        for (var type : folderishTypes) {
            var allowed = computeCreatedContainerSubtypes(type, uiTypesConfiguration);
            if (allowed.isEmpty()) {
                continue;
            }
            var sorted = new TreeSet<>(allowed);
            sorted.forEach(containers.putArray(type.getName())::add);
            described.addAll(sorted);
        }

        var types = root.putObject("types");
        for (var name : described) {
            var type = schemaManager.getDocumentType(name);
            if (type == null) {
                continue;
            }
            var node = types.putObject(name);
            new TreeSet<>(type.getFacets()).forEach(node.putArray("facets")::add);
            new TreeSet<>(Arrays.asList(type.getSchemaNames())).forEach(node.putArray("schemas")::add);
        }

        return root.toString();
    }

    /**
     * Returns the UI types local configuration in effect at {@code parent}, or null when there is none.
     * Every document created below {@code parent} inherits it, so it applies to the whole dropped tree.
     *
     * @since 2025.9
     */
    protected UITypesConfiguration getUITypesConfiguration(DocumentModel parent) {
        return Framework.getService(LocalConfigurationService.class)
                        .getConfiguration(UITypesConfiguration.class, UI_TYPES_CONFIGURATION_FACET, parent);
    }

    /**
     * Returns the types allowed in a new document of type {@code containerType} created below the drop
     * target: the subtypes of the type, filtered by the UI types local configuration of the drop target.
     *
     * @since 2025.9
     */
    protected Collection<String> computeCreatedContainerSubtypes(DocumentType containerType,
            UITypesConfiguration uiTypesConfiguration) {
        Collection<String> allowed = new ArrayList<>(containerType.getAllowedSubtypes());
        if (uiTypesConfiguration != null) {
            allowed = uiTypesConfiguration.filterSubTypes(allowed);
        }
        return allowed;
    }

    /**
     * Checks that every item whose type is known can be created in its container: the drop target for a
     * top-level item, otherwise the type given to its parent folder. Uses the same rules as
     * {@link #getSubtypes}.
     * <p>
     * Files without a type are not checked: they are imported by FileManager.Import, which checks the
     * type it picks itself, as for the Web UI import.
     *
     * @throws NuxeoException listing the items whose type is not allowed in their container
     * @since 2025.9
     */
    protected void validateSubtypes(DocumentModel parent, ArrayNode items) {
        var schemaManager = Framework.getService(SchemaManager.class);
        var uiTypesConfiguration = getUITypesConfiguration(parent);
        var parentSubtypes = UITypesConfigurationConstants.computeSubtypes(parent);

        var folderTypes = new HashMap<String, String>();
        for (var item : items) {
            if (item instanceof ObjectNode obj && obj.path("isFolder").asBoolean(false)) {
                var docType = getPresetDocType(obj);
                if (docType != null) {
                    folderTypes.put(obj.path("relativePath").asText(obj.path("name").asText("")), docType);
                }
            }
        }

        // "<docType> is not allowed in <container type>" -> relative paths of the items concerned
        var rejected = new LinkedHashMap<String, List<String>>();
        var subtypesCache = new HashMap<String, Collection<String>>();
        for (var item : items) {
            if (!(item instanceof ObjectNode obj)) {
                continue;
            }
            var docType = getPresetDocType(obj);
            if (docType == null) {
                continue;
            }
            var relativePath = obj.path("relativePath").asText(obj.path("name").asText(""));
            var parentRelativePath = relativePath.contains("/") ? StringUtils.substringBeforeLast(relativePath, "/")
                    : "";
            String containerType;
            Collection<String> allowed;
            if (parentRelativePath.isEmpty()) {
                containerType = parent.getType();
                allowed = parentSubtypes;
            } else {
                containerType = folderTypes.get(parentRelativePath);
                if (containerType == null) {
                    // The parent folder is not part of the tree: nothing to check against.
                    continue;
                }
                allowed = subtypesCache.computeIfAbsent(containerType, name -> {
                    var type = schemaManager.getDocumentType(name);
                    return type == null ? List.of() : computeCreatedContainerSubtypes(type, uiTypesConfiguration);
                });
            }
            if (!allowed.contains(docType)) {
                rejected.computeIfAbsent("%s is not allowed in %s".formatted(docType, containerType),
                        k -> new ArrayList<>()).add(relativePath);
            }
        }

        if (!rejected.isEmpty()) {
            var groups = new ArrayList<String>();
            rejected.forEach((rule, paths) -> {
                var shown = paths.stream().limit(MAX_REJECTED_PATHS_SHOWN).collect(Collectors.joining(", "));
                if (paths.size() > MAX_REJECTED_PATHS_SHOWN) {
                    shown += " (+%d)".formatted(paths.size() - MAX_REJECTED_PATHS_SHOWN);
                }
                groups.add(rule + ": " + shown);
            });
            throw new NuxeoException(String.join("; ", groups));
        }
    }
}
