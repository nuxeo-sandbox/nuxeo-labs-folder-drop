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
import java.util.Map;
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
import org.nuxeo.runtime.model.DefaultComponent;
import org.nuxeo.runtime.model.Descriptor;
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
 * Contributions are <b>merged</b> in registration order ({@link FolderDropDescriptor#merge}): a contribution
 * that omits an element leaves the previously contributed value untouched. When no contribution provides a
 * filter setting, the value is read from the corresponding {@code org.nuxeo.web.ui.folderDrop.*} configuration
 * property, which is the very same source the Web UI client reads — this guarantees that client and server can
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

    /**
     * Used when nothing is contributed to the {@value #EXT_POINT} extension point.
     *
     * @since 2025.10
     */
    protected static final FolderDropDescriptor NO_CONFIGURATION = new FolderDropDescriptor();

    /**
     * The deny patterns last compiled, null before the first compilation: see {@link #getDenyPatterns()}.
     *
     * @since 2025.10
     */
    protected volatile DenyPatterns denyPatterns;

    @Override
    public void start(ComponentContext context) {
        super.start(context);
        // getMimeTypeDenyPatterns() compiles the patterns: an invalid one fails the startup, not the first drop.
        log.info("FolderDrop configuration: callbackChain='{}', validationChain='{}', filterHiddenFiles={}, "
                + "denyPatterns={}", getCallbackChain(), getValidationChain(), isFilterHiddenFiles(),
                getMimeTypeDenyPatterns());
    }

    /**
     * Returns the merge of every contribution to the {@value #EXT_POINT} extension point, in registration order.
     * Never null.
     *
     * @since 2025.10
     */
    protected FolderDropDescriptor getConfiguration() {
        FolderDropDescriptor configuration = getDescriptor(EXT_POINT, Descriptor.UNIQUE_DESCRIPTOR_ID);
        return configuration != null ? configuration : NO_CONFIGURATION;
    }

    protected ConfigurationService getConfigurationService() {
        return Framework.getService(ConfigurationService.class);
    }

    @Override
    public boolean hasCallbackChain() {
        return StringUtils.isNotBlank(getCallbackChain());
    }

    @Override
    public String getCallbackChain() {
        return getConfiguration().getCallbackChain();
    }

    @Override
    public boolean hasValidationChain() {
        return StringUtils.isNotBlank(getValidationChain());
    }

    @Override
    public String getValidationChain() {
        return getConfiguration().getValidationChain();
    }

    @Override
    public boolean isFilterHiddenFiles() {
        var contributed = getConfiguration().isFilterHiddenFilesOrNull();
        if (contributed != null) {
            return contributed;
        }
        // Not contributed: use the very same property the Web UI client reads.
        return getConfigurationService().getBoolean(PROP_FILTER_HIDDEN_FILES).orElse(TRUE);
    }

    /**
     * Returns the raw, comma-separated deny pattern string in effect: the contributed value when the
     * extension point provided one, the configuration property otherwise. Never returns null.
     */
    protected String resolveDenyPatternSource() {
        var contributed = getConfiguration().getMimeTypeDenyPatterns();
        return contributed != null ? contributed
                : getConfigurationService().getString(PROP_MIME_TYPE_DENY_PATTERNS, "");
    }

    /**
     * Returns the deny patterns in effect, compiled again only when their source changed.
     *
     * @throws NuxeoException if one of the patterns is not a valid regular expression
     * @since 2025.10
     */
    protected List<Pattern> getDenyPatterns() {
        var source = resolveDenyPatternSource();
        var current = denyPatterns;
        if (current == null || !current.source().equals(source)) {
            current = DenyPatterns.compile(source);
            denyPatterns = current;
        }
        return current.patterns();
    }

    @Override
    public List<String> getMimeTypeDenyPatterns() {
        return getDenyPatterns().stream().map(Pattern::pattern).toList();
    }

    @Override
    public boolean isMimeTypeDenied(String mimeType) {
        return StringUtils.isNotBlank(mimeType)
                && getDenyPatterns().stream().anyMatch(pattern -> pattern.matcher(mimeType).matches());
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
        resolveDocTypes(session, parent, items);
        // Every type is known now: check them before anything is created.
        validateSubtypes(parent, items);

        // The received items, with their "docType" set.
        return OBJECT_MAPPER.createArrayNode().addAll(items.stream().map(TreeItem::node).toList()).toString();
    }

    /**
     * Parses the tree JSON received from the client, within the {@link #MAX_TREE_JSON_LENGTH} and
     * {@link #MAX_ITEMS} ceilings. Every item must be a JSON object.
     *
     * @since 2025.10
     */
    protected List<TreeItem> parseTree(String treeJson) {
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
        if (!(parsed instanceof ArrayNode array)) {
            throw new NuxeoException("Invalid tree JSON: expected a JSON array");
        }
        if (array.size() > MAX_ITEMS) {
            throw new NuxeoException(
                    "Too many items in tree (%d). Maximum allowed is %d".formatted(array.size(), MAX_ITEMS));
        }
        var items = new ArrayList<TreeItem>(array.size());
        for (int i = 0; i < array.size(); i++) {
            if (!(array.get(i) instanceof ObjectNode node)) {
                throw new NuxeoException("Invalid tree item at index %d: expected a JSON object".formatted(i));
            }
            items.add(TreeItem.of(node));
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
        for (var item : items) {
            var chainItem = chainItems.addObject();
            chainItem.put(PARAM_NAME, item.name());
            chainItem.put(PARAM_RELATIVE_PATH, item.relativePath());
            chainItem.put(PARAM_IS_FOLDER, item.isFolder());
            chainItem.put(PARAM_MIME_TYPE, item.mimeType());
            chainItem.put(PARAM_SIZE, item.size());
            var title = item.node().path("title").asText("");
            chainItem.put(TREE_ITEM_TITLE, StringUtils.defaultIfBlank(title, item.name()));
            var docType = item.docType();
            if (docType != null) {
                chainItem.put(TREE_ITEM_DOC_TYPE, docType);
            }
        }
        var fileCount = items.stream().filter(item -> !item.isFolder()).count();

        var params = new HashMap<String, Object>();
        params.put(PARAM_TREE_JSON, chainItems.toString());
        params.put(PARAM_FILE_COUNT, fileCount);
        params.put(PARAM_FOLDER_COUNT, items.size() - fileCount);
        params.put(PARAM_TOTAL_SIZE, items.stream().mapToLong(TreeItem::size).sum());
        params.put(PARAM_MAX_DEPTH, items.stream().mapToLong(TreeItem::depth).max().orElse(0));

        var chainId = getValidationChain();
        JsonNode result;
        try {
            result = runChain(session, parent, chainId, params, VALIDATION_RESULT_CTX_VAR);
        } catch (OperationException e) {
            throw new NuxeoException("Validation chain '%s' failed: %s".formatted(chainId, getRootMessage(e)), e);
        }
        if (result == null) {
            return ValidationResult.ACCEPTED;
        }
        // An invalid result fails: when in doubt, the import must not start.
        if (!result.isObject()) {
            throw new NuxeoException("Validation chain '%s' must set %s to a JSON object".formatted(chainId,
                    VALIDATION_RESULT_CTX_VAR));
        }
        if (!result.path("rejected").asBoolean(false)) {
            return ValidationResult.ACCEPTED;
        }
        var message = result.path("message").asText("");
        return new ValidationResult(true, StringUtils.isBlank(message) ? null : message);
    }

    /**
     * Runs a chain on {@code parent} and returns the JSON it put in the {@code resultVar} context variable,
     * null when it set nothing or a blank string.
     * <p>
     * Every run gets its own context, on purpose: reusing one would leak the variables a chain sets from one run
     * to the next, which silently changes the behavior of existing chains.
     *
     * @throws OperationException when the chain fails
     * @throws NuxeoException when the chain set something else than a string holding valid JSON
     * @since 2025.10
     */
    protected JsonNode runChain(CoreSession session, DocumentModel parent, String chainId,
            Map<String, Object> params, String resultVar) throws OperationException {
        Object result;
        try (var ctx = new OperationContext(session)) {
            ctx.setInput(parent);
            Framework.getService(AutomationService.class).run(ctx, chainId, params);
            result = ctx.get(resultVar);
        }
        if (result == null) {
            return null;
        }
        if (!(result instanceof String json)) {
            throw new NuxeoException("Chain '%s' must set %s to a JSON string, got a %s".formatted(chainId,
                    resultVar, result.getClass().getName()));
        }
        if (StringUtils.isBlank(json)) {
            return null;
        }
        try {
            return OBJECT_MAPPER.readTree(json);
        } catch (IOException e) {
            throw new NuxeoException(
                    "Chain '%s' set %s to invalid JSON: %s".formatted(chainId, resultVar, e.getMessage()), e);
        }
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
     * @since 2025.10
     */
    protected void validateLimits(List<TreeItem> items) {
        var maxFiles = getMaxFiles();
        var fileCount = items.stream().filter(item -> !item.isFolder()).count();
        if (maxFiles > 0 && fileCount > maxFiles) {
            throw new NuxeoException(
                    "Too many files in the drop (%d). Maximum allowed is %d (%s)".formatted(fileCount, maxFiles,
                            PROP_MAX_FILES));
        }
        var maxTotalSize = getMaxTotalSizeInBytes();
        var totalSize = items.stream().mapToLong(TreeItem::size).sum();
        if (maxTotalSize > 0 && totalSize > maxTotalSize) {
            throw new NuxeoException(
                    "Total size of the drop (%d bytes) exceeds the maximum allowed (%d bytes, %s)".formatted(totalSize,
                            maxTotalSize, PROP_MAX_TOTAL_SIZE));
        }
    }

    /**
     * Validates all items against configured file filters: hidden files and MIME type deny patterns.
     * <p>
     * Throws a NuxeoException if any denied items are found, listing them with reasons.
     *
     * @since 2025.10
     */
    protected void validateFilters(List<TreeItem> items) {
        var filterHidden = isFilterHiddenFiles();
        if (!filterHidden && getDenyPatterns().isEmpty()) {
            return;
        }

        var rejectedItems = new ArrayList<String>();
        for (var item : items) {
            if (filterHidden && item.name().startsWith(".")) {
                rejectedItems.add(item.relativePath() + " (hidden file/folder)");
            } else if (!item.isFolder() && isMimeTypeDenied(item.mimeType())) {
                rejectedItems.add(item.relativePath() + " (denied MIME type: " + item.mimeType() + ")");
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
     * Checks the types items were received with: they must exist, and be folderish for a folder.
     * Catching this here gives one clear message before anything is created, instead of a failure in
     * the middle of the import.
     *
     * @since 2025.10
     */
    protected void validatePresetDocTypes(List<TreeItem> items) {
        var schemaManager = Framework.getService(SchemaManager.class);
        var rejectedItems = new ArrayList<String>();
        for (var item : items) {
            var preset = item.docType();
            if (preset == null) {
                continue;
            }
            var docType = schemaManager.getDocumentType(preset);
            if (docType == null) {
                rejectedItems.add(item.relativePath() + " (unknown document type '" + preset + "')");
            } else if (item.isFolder() && !docType.isFolder()) {
                rejectedItems.add(item.relativePath() + " (document type '" + preset + "' is not folderish)");
            }
        }
        if (!rejectedItems.isEmpty()) {
            throw new NuxeoException("Invalid document types: " + rejectedItems);
        }
    }

    /**
     * Sets the "docType" of every item received without one: the type the callback chain gives, when one is
     * configured, otherwise "Folder" for a folder and null for a file (FileManager.Import decides). Items
     * received with a type keep it and are not passed to the chain.
     *
     * @since 2025.10
     */
    protected void resolveDocTypes(CoreSession session, DocumentModel parent, List<TreeItem> items) {
        var chainId = hasCallbackChain() ? getCallbackChain() : null;
        for (var item : items) {
            if (item.docType() != null) {
                continue;
            }
            var docType = chainId != null ? runCallbackChain(session, parent, chainId, item) : null;
            if (docType == null && item.isFolder()) {
                docType = "Folder";
            }
            item.setDocType(docType);
        }
    }

    /**
     * Runs the callback chain for one item, with the parent as input and the item as parameters. Returns the
     * "docType" of the JSON the chain put in {@link #CALLBACK_RESULT_CTX_VAR}, null when it gives none.
     *
     * @since 2025.10
     */
    protected String runCallbackChain(CoreSession session, DocumentModel parent, String chainId, TreeItem item) {
        var params = new HashMap<String, Object>();
        params.put(PARAM_NAME, item.name());
        params.put(PARAM_IS_FOLDER, item.isFolder());
        params.put(PARAM_MIME_TYPE, item.mimeType());
        params.put(PARAM_SIZE, item.size());
        params.put(PARAM_RELATIVE_PATH, item.relativePath());
        try {
            var result = runChain(session, parent, chainId, params, CALLBACK_RESULT_CTX_VAR);
            var docType = result != null ? result.get("docType") : null;
            return docType == null || docType.isNull() ? null : docType.asText();
        } catch (OperationException | NuxeoException e) {
            throw new NuxeoException("Callback chain '%s' failed for item '%s': %s".formatted(chainId,
                    item.relativePath(), getRootMessage(e)), e);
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
    protected void validateSubtypes(DocumentModel parent, List<TreeItem> items) {
        var schemaManager = Framework.getService(SchemaManager.class);
        var uiTypesConfiguration = getUITypesConfiguration(parent);
        var parentSubtypes = UITypesConfigurationConstants.computeSubtypes(parent);

        var folderTypes = new HashMap<String, String>();
        for (var item : items) {
            var docType = item.docType();
            if (item.isFolder() && docType != null) {
                folderTypes.put(item.relativePath(), docType);
            }
        }

        // "<docType> is not allowed in <container type>" -> relative paths of the items concerned
        var rejected = new LinkedHashMap<String, List<String>>();
        var subtypesCache = new HashMap<String, Collection<String>>();
        for (var item : items) {
            var docType = item.docType();
            if (docType == null) {
                continue;
            }
            var parentPath = item.parentPath();
            String containerType;
            Collection<String> allowed;
            if (parentPath.isEmpty()) {
                containerType = parent.getType();
                allowed = parentSubtypes;
            } else {
                containerType = folderTypes.get(parentPath);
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
                        k -> new ArrayList<>()).add(item.relativePath());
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

    /**
     * One item of the dropped tree. The fields are read once from the JSON node received from the client, with
     * their defaults; the type is read from and written to the node, which is what {@link #resolveTypes} returns.
     *
     * @since 2025.10
     */
    protected record TreeItem(ObjectNode node, String name, String relativePath, boolean isFolder, String mimeType,
            long size) {

        protected static TreeItem of(ObjectNode node) {
            var name = node.path("name").asText("");
            var isFolder = node.path("isFolder").asBoolean(false);
            var mimeType = isFolder ? "" : node.path("mimeType").asText("");
            var size = isFolder ? 0 : Math.max(0, node.path("size").asLong(0));
            return new TreeItem(node, name, node.path("relativePath").asText(name), isFolder, mimeType, size);
        }

        /** Returns the non-blank "docType" of the item, null when it has none. */
        public String docType() {
            var docType = node.get("docType");
            return docType != null && docType.isTextual() && StringUtils.isNotBlank(docType.asText())
                    ? docType.asText()
                    : null;
        }

        public void setDocType(String docType) {
            if (docType == null) {
                node.putNull("docType");
            } else {
                node.put("docType", docType);
            }
        }

        /** Returns the relative path of the folder holding the item, "" for a top-level item. */
        public String parentPath() {
            return relativePath.contains("/") ? StringUtils.substringBeforeLast(relativePath, "/") : "";
        }

        /** Returns the depth of the item, 1 for a top-level item. */
        public int depth() {
            return StringUtils.countMatches(relativePath, '/') + 1;
        }
    }

    /**
     * The deny patterns compiled from {@code source}, a comma-separated list of regular expressions.
     *
     * @since 2025.10
     */
    protected record DenyPatterns(String source, List<Pattern> patterns) {

        /**
         * @throws NuxeoException if one of the patterns is not a valid regular expression
         */
        protected static DenyPatterns compile(String source) {
            var patterns = new ArrayList<Pattern>();
            for (var part : source.split(",")) {
                var pattern = part.trim();
                if (StringUtils.isBlank(pattern)) {
                    continue;
                }
                try {
                    patterns.add(Pattern.compile(pattern));
                } catch (PatternSyntaxException e) {
                    throw new NuxeoException(
                            "Invalid MIME type deny pattern '%s': %s".formatted(pattern, e.getMessage()), e);
                }
            }
            return new DenyPatterns(source, List.copyOf(patterns));
        }
    }
}
