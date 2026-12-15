package io.github.ibrahimbayramli.dashboard.web;

import io.github.ibrahimbayramli.dashboard.autoconfigure.DashboardProperties;
import io.github.ibrahimbayramli.dashboard.metrics.MetricValueFormatter;
import org.springframework.util.StringUtils;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

public class PayloadUiMapper {

	private final JsonMapper jsonMapper;
	private final DashboardPaths paths;
	private final DashboardProperties properties;

	public PayloadUiMapper(JsonMapper jsonMapper, DashboardPaths paths, DashboardProperties properties) {
		this.jsonMapper = jsonMapper;
		this.paths = paths;
		this.properties = properties;
	}

	@FunctionalInterface
	private interface EndpointMapper {
		StructuredView map(PayloadUiMapper mapper, JsonNode root, String relativePath);
	}

	private static final Map<String, EndpointMapper> ENDPOINT_MAPPERS = endpointMappers();

	private static Map<String, EndpointMapper> endpointMappers() {
		Map<String, EndpointMapper> mappers = new LinkedHashMap<>();
		mappers.put("beans", (m, root, path) -> m.mapBeans(root));
		mappers.put("health", (m, root, path) -> m.mapHealth(root));
		mappers.put("loggers", (m, root, path) -> m.mapLoggers(root, path));
		mappers.put("metrics", (m, root, path) -> m.mapMetrics(root, path));
		mappers.put("info", (m, root, path) -> m.mapInfo(root));
		mappers.put("env", (m, root, path) -> m.mapEnv(root, path));
		mappers.put("configprops", (m, root, path) -> m.mapConfigProps(root, path));
		mappers.put("caches", (m, root, path) -> m.mapCaches(root));
		mappers.put("threaddump", (m, root, path) -> m.mapThreadDump(root));
		mappers.put("scheduledtasks", (m, root, path) -> m.mapScheduledTasks(root));
		mappers.put("mappings", (m, root, path) -> m.mapMappings(root));
		mappers.put("httpexchanges", (m, root, path) -> m.mapHttpExchanges(root));
		mappers.put("conditions", (m, root, path) -> m.mapConditions(root));
		mappers.put("sbom", (m, root, path) -> m.mapGenericObject("SBOM", root));
		return Collections.unmodifiableMap(mappers);
	}

	/**
	 * Actuator endpoints that have a dedicated structured view, in display order.
	 */
	public static List<String> supportedEndpoints() {
		return List.copyOf(ENDPOINT_MAPPERS.keySet());
	}

	public StructuredView map(String relativePath, String payload) {
		if (!StringUtils.hasText(payload) || "(empty response)".equals(payload)) {
			return new StructuredView(null, List.of(), List.of(), payload);
		}
		String trimmed = payload.trim();
		if (!(trimmed.startsWith("{") || trimmed.startsWith("["))) {
			return new StructuredView(null, List.of(), List.of(), payload);
		}
		try {
			JsonNode root = jsonMapper.readTree(trimmed);
			String endpoint = firstSegment(relativePath);
			if (endpoint.isEmpty()) {
				return mapDiscovery(root);
			}
			EndpointMapper endpointMapper = ENDPOINT_MAPPERS.get(endpoint);
			if (endpointMapper != null) {
				return endpointMapper.map(this, root, relativePath);
			}
			return mapGenericObject(endpoint, root);
		}
		catch (JacksonException | IllegalArgumentException ex) {
			return new StructuredView(null, List.of(), List.of(), payload);
		}
	}

	private StructuredView mapBeans(JsonNode root) {
		List<StructuredView.DataRow> rows = new ArrayList<>();
		JsonNode contexts = root.path("contexts");
		for (Map.Entry<String, JsonNode> context : properties(contexts)) {
			JsonNode beans = context.getValue().path("beans");
			for (Map.Entry<String, JsonNode> bean : properties(beans)) {
				JsonNode value = bean.getValue();
				rows.add(new StructuredView.DataRow(List.of(
						bean.getKey(),
						shortenType(value.path("type").asString("")),
						value.path("scope").asString(""),
						String.valueOf(value.path("dependencies").size()),
						shortenResource(value.path("resource").asString(""))
				), null));
			}
		}
		rows.sort(Comparator.comparing(row -> row.cells().get(0)));
		return new StructuredView(
				null,
				List.of(StructuredView.DataTable.of(
						"Beans (" + rows.size() + ")",
						List.of("Bean", "Type", "Scope", "Deps", "Resource"),
						rows,
						true,
						"28%", "28%", "10%", "6%", "28%")),
				List.of(),
				null);
	}

	private StructuredView mapHealth(JsonNode root) {
		String status = root.path("status").asString("UNKNOWN");
		List<StructuredView.DataRow> rows = new ArrayList<>();
		JsonNode components = root.path("components");
		for (Map.Entry<String, JsonNode> component : properties(components)) {
			JsonNode value = component.getValue();
			rows.add(new StructuredView.DataRow(List.of(
					component.getKey(),
					value.path("status").asString(""),
					summarizeDetails(value.path("details"))
			), paths.view("health/" + component.getKey())));
		}
		rows.sort(Comparator.comparing(row -> row.cells().get(0)));

		List<StructuredView.KeyValue> extras = new ArrayList<>();
		JsonNode groups = root.path("groups");
		if (groups.isArray() && !groups.isEmpty()) {
			extras.add(new StructuredView.KeyValue("groups", joinArray(groups)));
		}
		if (!root.path("details").isMissingNode() && root.path("details").isObject()) {
			for (Map.Entry<String, JsonNode> detail : properties(root.path("details"))) {
				extras.add(new StructuredView.KeyValue(detail.getKey(), asDisplay(detail.getValue())));
			}
		}

		List<StructuredView.KeyValueGroup> kv = extras.isEmpty()
				? List.of()
				: List.of(new StructuredView.KeyValueGroup("Details", extras));

		List<StructuredView.DataTable> tables = rows.isEmpty()
				? List.of()
				: List.of(StructuredView.DataTable.of(
						"Components",
						List.of("Component", "Status", "Details"),
						rows,
						true,
						"18%", "10%", "72%"));

		return new StructuredView(
				new StructuredView.StatusBanner(status, "Overall status"),
				tables,
				kv,
				null);
	}

	private StructuredView mapLoggers(JsonNode root, String relativePath) {
		if (relativePath.contains("/")) {
			return mapGenericObject("Logger", root);
		}
		List<StructuredView.DataRow> rows = new ArrayList<>();
		for (Map.Entry<String, JsonNode> logger : properties(root.path("loggers"))) {
			JsonNode value = logger.getValue();
			rows.add(new StructuredView.DataRow(List.of(
					logger.getKey(),
					value.path("configuredLevel").asString("-"),
					value.path("effectiveLevel").asString("-")
			), paths.view("loggers/" + logger.getKey())));
		}
		rows.sort(Comparator.comparing(row -> row.cells().get(0)));
		List<StructuredView.KeyValueGroup> kv = List.of();
		JsonNode levels = root.path("levels");
		if (levels.isArray()) {
			kv = List.of(new StructuredView.KeyValueGroup(
					"Available levels",
					List.of(new StructuredView.KeyValue("levels", joinArray(levels)))));
		}
		return new StructuredView(
				null,
				List.of(StructuredView.DataTable.of(
						"Loggers (" + rows.size() + ")",
						List.of("Logger", "Configured", "Effective"),
						rows,
						true,
						"58%", "21%", "21%")),
				kv,
				null);
	}

	private StructuredView mapMetrics(JsonNode root, String relativePath) {
		if (relativePath.contains("/")) {
			String baseUnit = root.path("baseUnit").isString() ? root.path("baseUnit").asString("") : null;
			List<StructuredView.DataRow> measurements = new ArrayList<>();
			for (JsonNode sample : root.path("measurements")) {
				double value = sample.path("value").asDouble(Double.NaN);
				String display = Double.isNaN(value)
						? sample.path("value").asString("")
						: MetricValueFormatter.format(value, baseUnit);
				measurements.add(new StructuredView.DataRow(List.of(
						sample.path("statistic").asString(""),
						display,
						sample.path("value").asString("")
				), null));
			}
			List<StructuredView.KeyValue> meta = new ArrayList<>();
			meta.add(new StructuredView.KeyValue("name", root.path("name").asString("")));
			if (root.path("description").isString()) {
				meta.add(new StructuredView.KeyValue("description", root.path("description").asString("")));
			}
			meta.add(new StructuredView.KeyValue("unit", MetricValueFormatter.unitLabel(baseUnit)));
			List<StructuredView.DataTable> tables = new ArrayList<>();
			if (!measurements.isEmpty()) {
				tables.add(StructuredView.DataTable.of(
						"Measurements",
						List.of("Statistic", "Value", "Raw"),
						measurements,
						false,
						"28%", "36%", "36%"));
			}
			List<StructuredView.DataRow> tags = new ArrayList<>();
			for (JsonNode tag : root.path("availableTags")) {
				tags.add(new StructuredView.DataRow(List.of(
						tag.path("tag").asString(""),
						joinArray(tag.path("values"))
				), null));
			}
			if (!tags.isEmpty()) {
				tables.add(StructuredView.DataTable.of(
						"Available tags",
						List.of("Tag", "Values"),
						tags,
						true,
						"28%", "72%"));
			}
			return new StructuredView(
					null,
					tables,
					List.of(new StructuredView.KeyValueGroup("Metric", meta)),
					null);
		}
		List<StructuredView.DataRow> rows = new ArrayList<>();
		for (JsonNode name : root.path("names")) {
			String metric = name.asString();
			rows.add(new StructuredView.DataRow(
					List.of(metric),
					paths.view("metrics/" + metric)));
		}
		return new StructuredView(
				null,
				List.of(StructuredView.DataTable.of(
						"Metrics (" + rows.size() + ")",
						List.of("Name"),
						rows,
						true,
						"100%")),
				List.of(),
				null);
	}

	private StructuredView mapInfo(JsonNode root) {
		return mapGenericObject("Application info", root);
	}

	private StructuredView mapEnv(JsonNode root, String relativePath) {
		if (relativePath.contains("/")) {
			return mapGenericObject("Property", root);
		}
		List<StructuredView.DataRow> rows = new ArrayList<>();
		for (JsonNode source : root.path("propertySources")) {
			String name = source.path("name").asString("");
			int count = source.path("properties").size();
			rows.add(new StructuredView.DataRow(List.of(
					shortenPropertySource(name),
					String.valueOf(count)
			), null));
		}
		List<StructuredView.KeyValue> active = new ArrayList<>();
		active.add(new StructuredView.KeyValue(
				"activeProfiles",
				formatProfiles(root.path("activeProfiles"))));
		return new StructuredView(
				null,
				List.of(StructuredView.DataTable.of(
						"Property sources",
						List.of("Source", "Count"),
						rows,
						true,
						"82%", "18%")),
				List.of(new StructuredView.KeyValueGroup("Profiles", active)),
				null);
	}

	private String formatProfiles(JsonNode profiles) {
		if (profiles == null || !profiles.isArray() || profiles.isEmpty()) {
			return "(none)";
		}
		String joined = joinArray(profiles);
		return joined.isEmpty() || "-".equals(joined) ? "(none)" : joined;
	}

	private String shortenPropertySource(String name) {
		if (!StringUtils.hasText(name)) {
			return "-";
		}
		int bracketStart = name.indexOf('[');
		int bracketEnd = name.indexOf(']');
		if (name.contains("class path resource") && bracketStart >= 0 && bracketEnd > bracketStart) {
			return name.substring(bracketStart + 1, bracketEnd);
		}
		if (name.length() > 72) {
			return name.substring(0, 69) + "...";
		}
		return name;
	}

	private StructuredView mapConfigProps(JsonNode root, String relativePath) {
		if (!relativePath.contains("/")) {
			List<StructuredView.DataRow> rows = new ArrayList<>();
			for (Map.Entry<String, JsonNode> context : properties(root.path("contexts"))) {
				for (Map.Entry<String, JsonNode> bean : properties(context.getValue().path("beans"))) {
					JsonNode value = bean.getValue();
					rows.add(new StructuredView.DataRow(List.of(
							bean.getKey(),
							value.path("prefix").asString("-"),
							context.getKey()
					), paths.view("configprops/" + (value.path("prefix").isString()
							? value.path("prefix").asString(bean.getKey())
							: bean.getKey()))));
				}
			}
			rows.sort(Comparator.comparing(row -> row.cells().get(0)));
			return new StructuredView(
					null,
					List.of(StructuredView.DataTable.of(
							"Configuration properties",
							List.of("Bean", "Prefix", "Context"),
							rows,
							true,
							"42%", "38%", "20%")),
					List.of(),
					null);
		}

		List<StructuredView.KeyValue> meta = new ArrayList<>();
		List<StructuredView.DataRow> propertyRows = new ArrayList<>();
		collectConfigPropBeans(root, meta, propertyRows);

		if (propertyRows.isEmpty()) {
			collectValueDescriptors("", root, propertyRows);
		}

		if (propertyRows.isEmpty()) {
			return mapGenericObject("Config props", root);
		}

		List<StructuredView.DataTable> tables = List.of(StructuredView.DataTable.of(
				"Properties (" + propertyRows.size() + ")",
				List.of("Property", "Value", "Origin"),
				propertyRows,
				true,
				"34%", "22%", "44%"));
		List<StructuredView.KeyValueGroup> groups = meta.isEmpty()
				? List.of()
				: List.of(new StructuredView.KeyValueGroup("Beans", meta));
		return new StructuredView(null, tables, groups, null);
	}

	private void collectConfigPropBeans(
			JsonNode root,
			List<StructuredView.KeyValue> meta,
			List<StructuredView.DataRow> rows) {
		for (Map.Entry<String, JsonNode> context : properties(root.path("contexts"))) {
			for (Map.Entry<String, JsonNode> bean : properties(context.getValue().path("beans"))) {
				JsonNode beanNode = bean.getValue();
				String prefix = beanNode.path("prefix").asString(bean.getKey());
				meta.add(new StructuredView.KeyValue(
						prefix,
						shortenType(bean.getKey()) + " · " + context.getKey()));

				JsonNode inputs = beanNode.path("inputs");
				JsonNode props = beanNode.path("properties");
				if (inputs.isObject() && !inputs.isEmpty()) {
					collectValueDescriptors("", inputs, rows);
				}
				else if (props.isObject() && !props.isEmpty()) {
					collectValueDescriptors("", props, rows);
				}
				else {
					collectValueDescriptors(prefix, beanNode, rows);
				}
			}
		}
	}

	private void collectValueDescriptors(String path, JsonNode node, List<StructuredView.DataRow> rows) {
		if (node == null || node.isNull() || node.isMissingNode()) {
			return;
		}
		if (isValueDescriptor(node)) {
			String origin = shortenOrigin(node.path("origin").asString(""));
			String parents = joinOrigins(node.path("originParents"));
			if (StringUtils.hasText(parents)) {
				origin = StringUtils.hasText(origin) && !"-".equals(origin)
						? origin + " ← " + parents
						: parents;
			}
			rows.add(new StructuredView.DataRow(List.of(
					StringUtils.hasText(path) ? path : "(root)",
					asDisplay(node.path("value")),
					origin
			), null));
			return;
		}
		if (node.isObject()) {
			for (Map.Entry<String, JsonNode> entry : properties(node)) {
				String key = entry.getKey();
				if ("prefix".equals(key) || "origin".equals(key) || "originParents".equals(key)) {
					continue;
				}
				String childPath = path.isEmpty() ? key : path + "." + key;
				collectValueDescriptors(childPath, entry.getValue(), rows);
			}
			return;
		}
		if (node.isArray()) {
			int index = 0;
			for (JsonNode item : node) {
				collectValueDescriptors(path + "[" + index + "]", item, rows);
				index++;
			}
		}
	}

	private boolean isValueDescriptor(JsonNode node) {
		if (node == null || !node.isObject() || !node.has("value")) {
			return false;
		}
		for (Map.Entry<String, JsonNode> entry : properties(node)) {
			String name = entry.getKey();
			if (!"value".equals(name) && !"origin".equals(name) && !"originParents".equals(name)) {
				return false;
			}
		}
		return true;
	}

	private String joinOrigins(JsonNode origins) {
		if (origins == null || !origins.isArray() || origins.isEmpty()) {
			return "";
		}
		StringJoiner joiner = new StringJoiner(" · ");
		for (JsonNode origin : origins) {
			String shortened = shortenOrigin(origin.asString(""));
			if (StringUtils.hasText(shortened) && !"-".equals(shortened)) {
				joiner.add(shortened);
			}
		}
		return joiner.toString();
	}

	private String shortenOrigin(String origin) {
		if (!StringUtils.hasText(origin)) {
			return "-";
		}
		int start = origin.indexOf('[');
		int end = origin.indexOf(']');
		if (start >= 0 && end > start) {
			String file = origin.substring(start + 1, end);
			String rest = origin.substring(end + 1).replaceFirst("^\\s*-\\s*", "").trim();
			return rest.isEmpty() ? file : file + ":" + rest;
		}
		return origin;
	}

	private StructuredView mapCaches(JsonNode root) {
		List<StructuredView.DataRow> rows = new ArrayList<>();
		for (Map.Entry<String, JsonNode> manager : properties(root.path("cacheManagers"))) {
			JsonNode caches = manager.getValue().path("caches");
			if (caches.isObject()) {
				for (Map.Entry<String, JsonNode> cache : properties(caches)) {
					rows.add(new StructuredView.DataRow(List.of(
							cache.getKey(),
							manager.getKey(),
							shortenType(cache.getValue().path("target").asString("-"))
					), cacheHref(cache.getKey())));
				}
			}
			else {
				rows.add(new StructuredView.DataRow(List.of(manager.getKey(), "-", "-"), null));
			}
		}
		if (rows.isEmpty()) {
			return new StructuredView(
					null,
					List.of(),
					List.of(new StructuredView.KeyValueGroup(
							"Caches",
							List.of(new StructuredView.KeyValue("cacheManagers", "none")))),
					null);
		}
		return new StructuredView(
				null,
				List.of(StructuredView.DataTable.of(
						"Caches",
						List.of("Cache", "Manager", "Target"),
						rows,
						true,
						"22%", "22%", "56%")),
				List.of(),
				null);
	}

	private StructuredView mapThreadDump(JsonNode root) {
		List<StructuredView.DataRow> rows = new ArrayList<>();
		for (JsonNode thread : root.path("threads")) {
			rows.add(new StructuredView.DataRow(List.of(
					thread.path("threadId").asString(""),
					thread.path("threadName").asString(""),
					thread.path("threadState").asString("")
			), null));
		}
		return new StructuredView(
				null,
				List.of(StructuredView.DataTable.of(
						"Threads (" + rows.size() + ")",
						List.of("Id", "Name", "State"),
						rows,
						true,
						"10%", "62%", "28%")),
				List.of(),
				null);
	}

	private StructuredView mapScheduledTasks(JsonNode root) {
		List<StructuredView.DataTable> tables = new ArrayList<>();
		for (String kind : List.of("cron", "fixedDelay", "fixedRate", "custom")) {
			JsonNode tasks = root.path(kind);
			if (!tasks.isArray() || tasks.isEmpty()) {
				continue;
			}
			List<StructuredView.DataRow> rows = new ArrayList<>();
			for (JsonNode task : tasks) {
				rows.add(new StructuredView.DataRow(List.of(
						task.path("runnable").path("target").asString(asDisplay(task.path("runnable"))),
						task.path("expression").asString(task.path("interval").asString("-"))
				), null));
			}
			tables.add(StructuredView.DataTable.of(
					kind,
					List.of("Target", "Schedule"),
					rows,
					false,
					"70%", "30%"));
		}
		if (tables.isEmpty()) {
			return new StructuredView(
					null,
					List.of(),
					List.of(new StructuredView.KeyValueGroup(
							"Scheduled tasks",
							List.of(new StructuredView.KeyValue("tasks", "none")))),
					null);
		}
		return new StructuredView(null, tables, List.of(), null);
	}

	private StructuredView mapHttpExchanges(JsonNode root) {
		List<StructuredView.DataRow> rows = new ArrayList<>();
		JsonNode exchanges = root.path("exchanges");
		if (exchanges.isArray()) {
			for (JsonNode exchange : exchanges) {
				JsonNode request = exchange.path("request");
				JsonNode response = exchange.path("response");
				rows.add(new StructuredView.DataRow(List.of(
						asDisplay(request.path("method")),
						asDisplay(request.path("uri")),
						asDisplay(response.path("status")),
						formatDuration(exchange.path("timeTaken")),
						asDisplay(exchange.path("timestamp"))
				), null));
			}
		}
		if (rows.isEmpty()) {
			return new StructuredView(
					null,
					List.of(),
					List.of(new StructuredView.KeyValueGroup(
							"HTTP exchanges",
							List.of(new StructuredView.KeyValue("exchanges", "none")))),
					null);
		}
		return new StructuredView(
				null,
				List.of(StructuredView.DataTable.of(
						"HTTP exchanges (" + rows.size() + ")",
						List.of("Method", "URI", "Status", "Duration", "Time"),
						rows,
						true,
						"10%", "42%", "10%", "14%", "24%")),
				List.of(),
				null);
	}

	private String formatDuration(JsonNode timeTaken) {
		if (!timeTaken.isString()) {
			return "-";
		}
		try {
			Duration duration = Duration.parse(timeTaken.asString());
			double seconds = duration.getSeconds() + duration.getNano() / 1_000_000_000d;
			return MetricValueFormatter.format(seconds, "seconds");
		}
		catch (DateTimeParseException ex) {
			return "-";
		}
	}

	private StructuredView mapMappings(JsonNode root) {
		List<StructuredView.DataRow> rows = new ArrayList<>();
		for (Map.Entry<String, JsonNode> context : properties(root.path("contexts"))) {
			JsonNode dispatcherServlets = context.getValue().path("mappings").path("dispatcherServlets");
			for (Map.Entry<String, JsonNode> servlet : properties(dispatcherServlets)) {
				for (JsonNode mapping : servlet.getValue()) {
					JsonNode details = mapping.path("details").path("handlerMethod");
					String handler = details.path("className").asString("");
					if (StringUtils.hasText(handler)) {
						handler = shortenType(handler) + "#" + details.path("name").asString("");
					}
					else {
						handler = mapping.path("handler").asString("");
					}
					rows.add(new StructuredView.DataRow(List.of(
							mapping.path("predicate").asString(""),
							handler,
							servlet.getKey()
					), null));
				}
			}
		}
		return new StructuredView(
				null,
				List.of(StructuredView.DataTable.of(
						"HTTP mappings (" + rows.size() + ")",
						List.of("Predicate", "Handler", "Servlet"),
						rows,
						true,
						"42%", "42%", "16%")),
				List.of(),
				null);
	}

	private StructuredView mapConditions(JsonNode root) {
		List<StructuredView.DataTable> tables = new ArrayList<>();
		for (Map.Entry<String, JsonNode> context : properties(root.path("contexts"))) {
			tables.add(conditionTable("Positive matches", context.getValue().path("positiveMatches")));
			tables.add(conditionTable("Negative matches", context.getValue().path("negativeMatches")));
			JsonNode unconditional = context.getValue().path("unconditionalClasses");
			if (unconditional.isArray() && !unconditional.isEmpty()) {
				List<StructuredView.DataRow> rows = new ArrayList<>();
				for (JsonNode item : unconditional) {
					rows.add(new StructuredView.DataRow(List.of(shortenType(item.asString(""))), null));
				}
				tables.add(StructuredView.DataTable.of(
						"Unconditional classes",
						List.of("Class"),
						rows,
						true,
						"100%"));
			}
		}
		tables.removeIf(table -> table.rows().isEmpty());
		return new StructuredView(null, tables, List.of(), null);
	}

	private StructuredView.DataTable conditionTable(String title, JsonNode matches) {
		List<StructuredView.DataRow> rows = new ArrayList<>();
		for (Map.Entry<String, JsonNode> entry : properties(matches)) {
			String condition = entry.getValue().isArray() && !entry.getValue().isEmpty()
					? asDisplay(entry.getValue().get(0).path("condition"))
					: "";
			rows.add(new StructuredView.DataRow(List.of(
					shortenType(entry.getKey()),
					shortenType(condition)
			), null));
		}
		rows.sort(Comparator.comparing(row -> row.cells().get(0)));
		return StructuredView.DataTable.of(
				title + " (" + rows.size() + ")",
				List.of("Class", "Condition"),
				rows,
				true,
				"45%", "55%");
	}

	private StructuredView mapDiscovery(JsonNode root) {
		List<StructuredView.DataRow> rows = new ArrayList<>();
		for (Map.Entry<String, JsonNode> link : properties(root.path("_links"))) {
			rows.add(new StructuredView.DataRow(List.of(
					link.getKey(),
					link.getValue().path("href").asString(""),
					String.valueOf(link.getValue().path("templated").asBoolean(false))
			), null));
		}
		return new StructuredView(
				null,
				List.of(StructuredView.DataTable.of(
						"Discovery links",
						List.of("Name", "Href", "Templated"),
						rows,
						true,
						"24%", "64%", "12%")),
				List.of(),
				null);
	}

	private StructuredView mapGenericObject(String title, JsonNode root) {
		List<StructuredView.KeyValue> items = new ArrayList<>();
		flatten("", root, items, 0);
		return new StructuredView(
				null,
				List.of(),
				List.of(new StructuredView.KeyValueGroup(title, items)),
				null);
	}

	private void flatten(String prefix, JsonNode node, List<StructuredView.KeyValue> items, int depth) {
		if (depth > 4) {
			items.add(new StructuredView.KeyValue(prefix, asDisplay(node)));
			return;
		}
		if (node.isObject()) {
			for (Map.Entry<String, JsonNode> entry : properties(node)) {
				String key = prefix.isEmpty() ? entry.getKey() : prefix + "." + entry.getKey();
				JsonNode value = entry.getValue();
				if (value.isValueNode() || value.isNull()) {
					items.add(new StructuredView.KeyValue(key, asDisplay(value)));
				}
				else if (value.isArray() && value.size() <= 8 && allValues(value)) {
					items.add(new StructuredView.KeyValue(key, joinArray(value)));
				}
				else {
					flatten(key, value, items, depth + 1);
				}
			}
			return;
		}
		items.add(new StructuredView.KeyValue(prefix.isEmpty() ? "value" : prefix, asDisplay(node)));
	}

	private boolean allValues(JsonNode array) {
		for (JsonNode item : array) {
			if (!item.isValueNode() && !item.isNull()) {
				return false;
			}
		}
		return true;
	}

	private String summarizeDetails(JsonNode details) {
		if (!details.isObject() || details.isEmpty()) {
			return "-";
		}
		StringJoiner joiner = new StringJoiner(" · ");
		for (Map.Entry<String, JsonNode> entry : properties(details)) {
			joiner.add(entry.getKey() + "=" + asDisplay(entry.getValue()));
		}
		return joiner.toString();
	}

	private String asDisplay(JsonNode node) {
		if (node == null || node.isNull() || node.isMissingNode()) {
			return "-";
		}
		if (node.isString()) {
			return node.asString();
		}
		if (node.isNumber() || node.isBoolean()) {
			return node.asString();
		}
		try {
			return jsonMapper.writerWithDefaultPrettyPrinter().writeValueAsString(node);
		}
		catch (JacksonException | IllegalArgumentException ex) {
			return node.toString();
		}
	}

	private String joinArray(JsonNode array) {
		StringJoiner joiner = new StringJoiner(", ");
		for (JsonNode item : array) {
			joiner.add(asDisplay(item));
		}
		String value = joiner.toString();
		return value.isEmpty() ? "-" : value;
	}

	private String shortenType(String type) {
		if (!StringUtils.hasText(type)) {
			return "-";
		}
		int dollar = type.lastIndexOf('$');
		int dot = type.lastIndexOf('.');
		if (dollar > dot) {
			return type.substring(dollar + 1);
		}
		return dot >= 0 ? type.substring(dot + 1) : type;
	}

	private String shortenResource(String resource) {
		if (!StringUtils.hasText(resource)) {
			return "-";
		}
		int index = resource.lastIndexOf('/');
		return index >= 0 ? resource.substring(index + 1) : resource;
	}

	private String cacheHref(String cacheName) {
		if (properties.isCacheAdminEnabled()) {
			return paths.cache(cacheName);
		}
		return paths.view("caches/" + cacheName);
	}

	private String firstSegment(String relativePath) {
		if (!StringUtils.hasText(relativePath)) {
			return "";
		}
		int slash = relativePath.indexOf('/');
		return slash < 0 ? relativePath : relativePath.substring(0, slash);
	}

	private List<Map.Entry<String, JsonNode>> properties(JsonNode node) {
		if (node == null || !node.isObject()) {
			return List.of();
		}
		return List.copyOf(node.properties());
	}
}
