package io.github.ibrahimbayramli.dashboard.web;

import io.github.ibrahimbayramli.dashboard.metrics.MetricDescriptions;
import io.github.ibrahimbayramli.dashboard.metrics.MetricValueFormatter;
import io.micrometer.core.instrument.Measurement;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Statistic;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.search.Search;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.springframework.http.HttpStatus.BAD_GATEWAY;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.NOT_FOUND;

public class ActuatorBrowseService {

	private static final Set<String> BINARY_PATHS = Set.of("heapdump");
	private static final Set<String> WRITE_ONLY_PATHS = Set.of("shutdown");

	private final MeterRegistry meterRegistry;
	private final RestClient restClient;
	private final ApplicationContext applicationContext;
	private final Environment environment;
	private final JsonMapper jsonMapper;
	private final PayloadUiMapper payloadUiMapper;
	private final DashboardPaths paths;
	private final ObjectProvider<DashboardHttpExchangesFilter> exchangesFilterProvider;

	public ActuatorBrowseService(
			MeterRegistry meterRegistry,
			ApplicationContext applicationContext,
			Environment environment,
			JsonMapper jsonMapper,
			PayloadUiMapper payloadUiMapper,
			DashboardPaths paths,
			ObjectProvider<DashboardHttpExchangesFilter> exchangesFilterProvider) {
		this.meterRegistry = meterRegistry;
		this.restClient = RestClient.create();
		this.applicationContext = applicationContext;
		this.environment = environment;
		this.jsonMapper = jsonMapper;
		this.payloadUiMapper = payloadUiMapper;
		this.paths = paths;
		this.exchangesFilterProvider = exchangesFilterProvider;
	}

	public List<ActuatorLink> listDiscoveryLinks() {
		String body = fetchActuatorBody("");
		try {
			JsonNode links = jsonMapper.readTree(body).path("_links");
			if (!links.isObject()) {
				return List.of();
			}
			List<ActuatorLink> result = new ArrayList<>();
			for (Map.Entry<String, JsonNode> entry : links.properties()) {
				String name = entry.getKey();
				JsonNode link = entry.getValue();
				String href = link.path("href").asString("");
				boolean templated = link.path("templated").asBoolean(false);
				String actuatorPath = toActuatorPath(href);
				String relative = stripActuatorPrefix(actuatorPath);
				result.add(new ActuatorLink(
						name,
						href,
						actuatorPath,
						monitorPath(relative),
						templated,
						templated ? extractTemplateHint(actuatorPath) : null));
			}
			result.sort(Comparator
					.comparing(ActuatorLink::templated)
					.thenComparing(ActuatorLink::name));
			return result;
		}
		catch (JacksonException ex) {
			throw new ResponseStatusException(BAD_GATEWAY, "Failed to parse actuator discovery links", ex);
		}
	}

	public EndpointView viewPath(String relativePath) {
		String normalized = normalizeRelativePath(relativePath);
		String title = normalized.isEmpty() ? trimSlashes(paths.actuatorBasePath()) : normalized;
		String actuatorPath = normalized.isEmpty() ? actuatorBase() : actuatorBase() + "/" + normalized;
		String rawUrl = localBaseUrl() + actuatorPath;

		if (WRITE_ONLY_PATHS.contains(firstSegment(normalized))) {
			return new EndpointView(
					title,
					actuatorPath,
					rawUrl,
					"This endpoint only accepts POST and is not browsable as a GET response.",
					false,
					true,
					List.of(),
					null,
					false,
					null,
					new StructuredView(
							null,
							List.of(),
							List.of(new StructuredView.KeyValueGroup(
									"Write-only",
									List.of(new StructuredView.KeyValue(
											"note",
											"This endpoint only accepts POST and is not browsable as a GET response.")))),
							null));
		}

		if (BINARY_PATHS.contains(firstSegment(normalized))) {
			return new EndpointView(
					title,
					actuatorPath,
					rawUrl,
					"Binary download endpoint. Open the raw actuator URL to download the heap dump.",
					true,
					false,
					List.of(),
					null,
					false,
					null,
					new StructuredView(
							null,
							List.of(),
							List.of(new StructuredView.KeyValueGroup(
									"Binary endpoint",
									List.of(new StructuredView.KeyValue(
											"note",
											"Open the raw actuator URL to download the heap dump.")))),
							null));
		}

		String payload = fetchActuatorBody(normalized);
		List<ChildLink> children = extractChildren(normalized, payload);
		LookupSupport lookup = lookupSupportFor(normalized);
		StructuredView ui = payloadUiMapper.map(normalized, payload);

		return new EndpointView(
				title,
				actuatorPath,
				rawUrl,
				payload,
				false,
				false,
				children,
				lookup.sectionTitle(),
				lookup.supportsLookup(),
				lookup.placeholder(),
				ui);
	}

	public List<String> listMetricNames(String query) {
		return listMetrics(query).stream().map(MetricView.MetricSummary::name).toList();
	}

	public List<MetricView.MetricSummary> listMetrics(String query) {
		String normalized = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
		Map<String, Meter.Id> idsByName = new TreeMap<>();
		for (Meter meter : meterRegistry.getMeters()) {
			idsByName.putIfAbsent(meter.getId().getName(), meter.getId());
		}
		return idsByName.entrySet().stream()
				.map(entry -> {
					Meter.Id id = entry.getValue();
					MetricDescriptions.Description description = MetricDescriptions.describe(
							entry.getKey(), id.getDescription());
					return new MetricView.MetricSummary(
							entry.getKey(),
							MetricValueFormatter.shortUnit(id.getBaseUnit()),
							description.en(),
							description.tr(),
							toHealthView(description.health()));
				})
				.filter(summary -> normalized.isEmpty()
						|| summary.name().toLowerCase(Locale.ROOT).contains(normalized)
						|| summary.descriptionEn().toLowerCase(Locale.ROOT).contains(normalized)
						|| summary.descriptionTr().toLowerCase(Locale.ROOT).contains(normalized)
						|| summary.unit().toLowerCase(Locale.ROOT).contains(normalized)
						|| summary.health().safeEn().toLowerCase(Locale.ROOT).contains(normalized)
						|| summary.health().safeTr().toLowerCase(Locale.ROOT).contains(normalized)
						|| summary.health().cautionEn().toLowerCase(Locale.ROOT).contains(normalized)
						|| summary.health().cautionTr().toLowerCase(Locale.ROOT).contains(normalized)
						|| summary.health().dangerEn().toLowerCase(Locale.ROOT).contains(normalized)
						|| summary.health().dangerTr().toLowerCase(Locale.ROOT).contains(normalized))
				.toList();
	}

	public MetricView getMetric(String name, List<String> tagFilters) {
		List<Tag> tags = parseTags(tagFilters);
		Search search = Search.in(meterRegistry).name(name);
		for (Tag tag : tags) {
			search = search.tag(tag.getKey(), tag.getValue());
		}

		List<Meter> meters = List.copyOf(search.meters());
		if (meters.isEmpty()) {
			throw new ResponseStatusException(NOT_FOUND, "Metric not found: " + name);
		}

		Meter first = meters.get(0);
		String baseUnit = first.getId().getBaseUnit();
		MetricDescriptions.Description description = MetricDescriptions.describe(
				name, first.getId().getDescription());
		Map<Statistic, Double> totals = new TreeMap<>();
		Map<String, Set<String>> availableTags = new TreeMap<>();

		for (Meter meter : meters) {
			for (Tag tag : meter.getId().getTags()) {
				availableTags.computeIfAbsent(tag.getKey(), key -> new TreeSet<>()).add(tag.getValue());
			}
			for (Measurement measurement : meter.measure()) {
				totals.merge(measurement.getStatistic(), measurement.getValue(), Double::sum);
			}
		}

		List<MetricView.MeasurementView> measurements = totals.entrySet().stream()
				.map(entry -> new MetricView.MeasurementView(
						entry.getKey().name(),
						entry.getValue(),
						MetricValueFormatter.format(entry.getValue(), baseUnit)))
				.toList();

		List<MetricView.TagView> tagViews = availableTags.entrySet().stream()
				.map(entry -> new MetricView.TagView(entry.getKey(), List.copyOf(entry.getValue())))
				.toList();

		Double probe = probeValue(totals);
		MetricDescriptions.HealthLevel level = MetricDescriptions.evaluate(description.health(), probe);

		return new MetricView(
				name,
				first.getId().getDescription(),
				description.en(),
				description.tr(),
				baseUnit,
				MetricValueFormatter.unitLabel(baseUnit),
				toHealthView(description.health()),
				level.name().toLowerCase(Locale.ROOT),
				measurements,
				tagViews);
	}

	private static MetricView.HealthGuideView toHealthView(MetricDescriptions.HealthGuide health) {
		return new MetricView.HealthGuideView(
				health.safeEn(),
				health.safeTr(),
				health.cautionEn(),
				health.cautionTr(),
				health.dangerEn(),
				health.dangerTr());
	}

	private static Double probeValue(Map<Statistic, Double> totals) {
		if (totals.containsKey(Statistic.VALUE)) {
			return totals.get(Statistic.VALUE);
		}
		if (totals.containsKey(Statistic.MAX)) {
			return totals.get(Statistic.MAX);
		}
		if (totals.containsKey(Statistic.TOTAL_TIME) && totals.containsKey(Statistic.COUNT)) {
			Double count = totals.get(Statistic.COUNT);
			if (count != null && count > 0d) {
				return totals.get(Statistic.TOTAL_TIME) / count;
			}
		}
		return null;
	}

	public String resolveTemplate(String templatePath, String value) {
		if (!StringUtils.hasText(templatePath) || !StringUtils.hasText(value)) {
			throw new ResponseStatusException(BAD_REQUEST, "Template path and value are required");
		}
		String filled = templatePath
				.replace("{*path}", trimSlashes(value))
				.replace("{requiredMetricName}", trimSlashes(value))
				.replace("{toMatch}", trimSlashes(value))
				.replace("{prefix}", trimSlashes(value))
				.replace("{name}", trimSlashes(value))
				.replace("{cache}", trimSlashes(value))
				.replace("{id}", trimSlashes(value))
				.replace("{value}", trimSlashes(value));
		if (filled.contains("{")) {
			throw new ResponseStatusException(BAD_REQUEST, "Unsupported template: " + templatePath);
		}
		return normalizeRelativePath(stripActuatorPrefix(filled));
	}

	public String toMonitorPath(String relativePath) {
		return monitorPath(relativePath);
	}

	private String fetchActuatorBody(String relativePath) {
		String normalized = normalizeRelativePath(relativePath);
		String url = localBaseUrl() + (normalized.isEmpty() ? actuatorBase() : actuatorBase() + "/" + normalized);
		try {
			RestClient.RequestHeadersSpec<?> request = restClient.get()
					.uri(url)
					.accept(MediaType.APPLICATION_JSON, MediaType.TEXT_PLAIN, MediaType.ALL);
			DashboardHttpExchangesFilter filter = exchangesFilterProvider.getIfAvailable();
			if (filter != null) {
				request.header(
						DashboardHttpExchangesFilter.INTERNAL_HEADER_NAME,
						filter.internalToken());
			}
			String body = request.retrieve().body(String.class);
			if (body == null || body.isBlank()) {
				return "(empty response)";
			}
			return prettyPrintIfJson(body);
		}
		catch (RestClientException ex) {
			throw new ResponseStatusException(
					BAD_GATEWAY,
					"Failed to read " + url + ": " + ex.getMessage(),
					ex);
		}
	}

	private List<ChildLink> extractChildren(String relativePath, String payload) {
		String root = firstSegment(relativePath);
		if (!StringUtils.hasText(root)) {
			return discoveryChildren(payload);
		}
		try {
			JsonNode tree = jsonMapper.readTree(payload);
			return switch (root) {
				case "metrics" -> relativePath.contains("/") ? List.of() : namesChildren(tree.path("names"), "metrics");
				case "loggers" -> relativePath.contains("/") ? List.of() : objectKeyChildren(tree.path("loggers"), "loggers");
				case "caches" -> relativePath.contains("/") ? List.of() : objectKeyChildren(tree.path("caches"), "caches");
				case "health" -> healthChildren(relativePath, tree);
				case "sbom" -> relativePath.contains("/") ? List.of() : sbomChildren(tree);
				case "configprops" -> relativePath.contains("/") ? List.of() : configPropsChildren(tree);
				default -> List.of();
			};
		}
		catch (JacksonException | IllegalArgumentException ex) {
			return List.of();
		}
	}

	private List<ChildLink> discoveryChildren(String payload) {
		try {
			JsonNode links = jsonMapper.readTree(payload).path("_links");
			if (!links.isObject()) {
				return List.of();
			}
			List<ChildLink> children = new ArrayList<>();
			for (Map.Entry<String, JsonNode> entry : links.properties()) {
				if ("self".equals(entry.getKey())) {
					continue;
				}
				JsonNode link = entry.getValue();
				if (link.path("templated").asBoolean(false)) {
					continue;
				}
				String actuatorPath = toActuatorPath(link.path("href").asString(""));
				String relative = stripActuatorPrefix(actuatorPath);
				children.add(new ChildLink(entry.getKey(), monitorPath(relative), actuatorPath));
			}
			children.sort(Comparator.comparing(ChildLink::label));
			return children;
		}
		catch (JacksonException ex) {
			return List.of();
		}
	}

	private List<ChildLink> namesChildren(JsonNode names, String parent) {
		if (!names.isArray()) {
			return List.of();
		}
		List<ChildLink> children = new ArrayList<>();
		for (JsonNode nameNode : names) {
			String name = nameNode.asString();
			if (!StringUtils.hasText(name)) {
				continue;
			}
			String relative = parent + "/" + name;
			children.add(new ChildLink(name, monitorPath(relative), actuatorBase() + "/" + relative));
		}
		children.sort(Comparator.comparing(ChildLink::label));
		return children;
	}

	private List<ChildLink> objectKeyChildren(JsonNode object, String parent) {
		if (!object.isObject()) {
			return List.of();
		}
		List<ChildLink> children = new ArrayList<>();
		for (Map.Entry<String, JsonNode> entry : object.properties()) {
			String key = entry.getKey();
			String relative = parent + "/" + key;
			children.add(new ChildLink(key, monitorPath(relative), actuatorBase() + "/" + relative));
		}
		children.sort(Comparator.comparing(ChildLink::label));
		return children;
	}

	private List<ChildLink> healthChildren(String relativePath, JsonNode tree) {
		JsonNode components = tree.path("components");
		if (!components.isObject()) {
			return List.of();
		}
		String parent = relativePath.isEmpty() ? "health" : relativePath;
		List<ChildLink> children = new ArrayList<>();
		for (Map.Entry<String, JsonNode> entry : components.properties()) {
			String key = entry.getKey();
			String relative = parent + "/" + key;
			children.add(new ChildLink(key, monitorPath(relative), actuatorBase() + "/" + relative));
		}
		children.sort(Comparator.comparing(ChildLink::label));
		return children;
	}

	private List<ChildLink> sbomChildren(JsonNode tree) {
		JsonNode ids = tree.path("ids");
		if (ids.isArray()) {
			return namesChildren(ids, "sbom");
		}
		JsonNode sboms = tree.path("sboms");
		if (sboms.isObject()) {
			return objectKeyChildren(sboms, "sbom");
		}
		return objectKeyChildren(tree, "sbom").stream()
				.filter(child -> !"content".equals(child.label()))
				.toList();
	}

	private List<ChildLink> configPropsChildren(JsonNode tree) {
		JsonNode contexts = tree.path("contexts");
		if (!contexts.isObject()) {
			return List.of();
		}
		Set<String> prefixes = new TreeSet<>();
		for (Map.Entry<String, JsonNode> context : contexts.properties()) {
			JsonNode beans = context.getValue().path("beans");
			if (!beans.isObject()) {
				continue;
			}
			for (Map.Entry<String, JsonNode> bean : beans.properties()) {
				prefixes.add(bean.getKey());
				JsonNode prefix = bean.getValue().path("prefix");
				if (prefix.isString() && StringUtils.hasText(prefix.asString())) {
					prefixes.add(prefix.asString());
				}
			}
		}
		List<ChildLink> children = new ArrayList<>();
		for (String prefix : prefixes) {
			String relative = "configprops/" + prefix;
			children.add(new ChildLink(prefix, monitorPath(relative), actuatorBase() + "/" + relative));
		}
		return children;
	}

	private LookupSupport lookupSupportFor(String relativePath) {
		return switch (firstSegment(relativePath)) {
			case "env" -> relativePath.contains("/")
					? LookupSupport.none()
					: new LookupSupport(true, "Lookup property", "Property name or pattern, e.g. spring.application.name");
			case "configprops" -> relativePath.contains("/")
					? LookupSupport.none()
					: new LookupSupport(true, "Browse by prefix", "Prefix, e.g. spring.application");
			case "loggers" -> relativePath.contains("/")
					? LookupSupport.none()
					: new LookupSupport(true, "Open logger", "Logger name, e.g. ROOT or com.example");
			case "metrics" -> relativePath.contains("/")
					? LookupSupport.none()
					: new LookupSupport(true, "Open metric", "Metric name, e.g. jvm.memory.used");
			case "caches" -> relativePath.contains("/")
					? LookupSupport.none()
					: new LookupSupport(true, "Open cache", "Cache name");
			case "sbom" -> relativePath.contains("/")
					? LookupSupport.none()
					: new LookupSupport(true, "Open SBOM", "SBOM id");
			case "health" -> new LookupSupport(true, "Open health component", "Component path, e.g. diskSpace");
			default -> LookupSupport.none();
		};
	}

	private record LookupSupport(boolean supportsLookup, String sectionTitle, String placeholder) {
		static LookupSupport none() {
			return new LookupSupport(false, null, null);
		}
	}

	private String localBaseUrl() {
		return "http://127.0.0.1:" + resolveServerPort();
	}

	private int resolveServerPort() {
		ApplicationContext context = applicationContext;
		while (context != null) {
			if (context instanceof WebServerApplicationContext webContext
					&& webContext.getWebServer() != null) {
				return webContext.getWebServer().getPort();
			}
			context = context.getParent();
		}
		return Integer.parseInt(environment.getProperty("local.server.port", "8080"));
	}

	private List<Tag> parseTags(List<String> tagFilters) {
		if (tagFilters == null || tagFilters.isEmpty()) {
			return List.of();
		}
		List<Tag> tags = new ArrayList<>();
		for (String filter : tagFilters) {
			if (!StringUtils.hasText(filter)) {
				continue;
			}
			int separator = filter.indexOf(':');
			if (separator <= 0 || separator == filter.length() - 1) {
				throw new ResponseStatusException(BAD_REQUEST, "Invalid tag filter: " + filter);
			}
			tags.add(Tag.of(filter.substring(0, separator), filter.substring(separator + 1)));
		}
		return tags;
	}

	private String prettyPrintIfJson(String body) {
		String trimmed = body.trim();
		if (!(trimmed.startsWith("{") || trimmed.startsWith("["))) {
			return body;
		}
		try {
			JsonNode node = jsonMapper.readTree(trimmed);
			return jsonMapper.writerWithDefaultPrettyPrinter().writeValueAsString(node);
		}
		catch (JacksonException | IllegalArgumentException ex) {
			return body;
		}
	}

	private String toActuatorPath(String href) {
		if (!StringUtils.hasText(href)) {
			return actuatorBase();
		}
		int index = href.indexOf(actuatorBase());
		if (index >= 0) {
			return href.substring(index);
		}
		return href;
	}

	private String stripActuatorPrefix(String actuatorPath) {
		String path = actuatorPath;
		String base = actuatorBase();
		if (path.startsWith(base + "/")) {
			return path.substring((base + "/").length());
		}
		if (base.equals(path)) {
			return "";
		}
		return trimSlashes(path);
	}

	private String normalizeRelativePath(String relativePath) {
		if (!StringUtils.hasText(relativePath)) {
			return "";
		}
		String trimmed = trimSlashes(relativePath);
		if (trimmed.contains("..")) {
			throw new ResponseStatusException(BAD_REQUEST, "Invalid actuator path");
		}
		return trimmed;
	}

	private String monitorPath(String relativePath) {
		return paths.view(relativePath);
	}

	private String actuatorBase() {
		return paths.actuatorBasePath();
	}

	private String firstSegment(String relativePath) {
		if (!StringUtils.hasText(relativePath)) {
			return "";
		}
		int slash = relativePath.indexOf('/');
		return slash < 0 ? relativePath : relativePath.substring(0, slash);
	}

	private String extractTemplateHint(String actuatorPath) {
		int start = actuatorPath.indexOf('{');
		int end = actuatorPath.indexOf('}');
		if (start >= 0 && end > start) {
			return actuatorPath.substring(start, end + 1);
		}
		return "{param}";
	}

	private String trimSlashes(String value) {
		String result = value.trim();
		while (result.startsWith("/")) {
			result = result.substring(1);
		}
		while (result.endsWith("/")) {
			result = result.substring(0, result.length() - 1);
		}
		return result;
	}
}
