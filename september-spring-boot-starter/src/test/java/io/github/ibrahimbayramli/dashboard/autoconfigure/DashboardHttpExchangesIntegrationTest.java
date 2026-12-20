package io.github.ibrahimbayramli.dashboard.autoconfigure;

import io.github.ibrahimbayramli.dashboard.web.DashboardHttpExchangesFilter;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.actuate.web.exchanges.HttpExchange;
import org.springframework.boot.actuate.web.exchanges.InMemoryHttpExchangeRepository;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;

import java.lang.reflect.Field;
import java.time.Duration;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
		classes = {DashboardTestApplication.class, DashboardHttpExchangesIntegrationTest.TestEndpointConfig.class},
		webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = {
				"september.dashboard.enabled=true",
				"september.dashboard.base-path=/monitor",
				"management.endpoints.web.exposure.include=*",
				"management.endpoints.access.default=unrestricted"
		}
)
class DashboardHttpExchangesIntegrationTest {

	@Autowired
	private InMemoryHttpExchangeRepository repository;

	@Autowired
	private DashboardHttpExchangesFilter filter;

	@LocalServerPort
	private int port;

	@Test
	void excludesDashboardStaticAndInternalCallsWhileRecordingNormalRequest() {
		RestClient client = RestClient.create();
		Set<HttpExchange> before = snapshot(repository);

		getOk(client, "/monitor");
		getOk(client, "/monitor/view/beans");
		getOk(client, "/september/css/dashboard.css");
		getOk(client, "/api/test-recording?case=default");

		List<String> recordedPaths = awaitNewExchanges(repository, before, "/api/test-recording?case=default").stream()
				.map(exchange -> pathWithQuery(exchange))
				.toList();

		assertThat(recordedPaths)
				.contains("/api/test-recording?case=default")
				.noneMatch(path -> path.equals("/monitor") || path.startsWith("/monitor/"))
				.noneMatch(path -> path.startsWith("/september/"))
				.noneMatch(path -> path.startsWith("/actuator"));
	}

	@Test
	void recordsRequestWithWrongTokenHeader() throws Exception {
		String headerName = internalHeaderName();
		RestClient client = RestClient.create();
		Set<HttpExchange> before = snapshot(repository);

		ResponseEntity<String> response = client.get()
				.uri(url("/api/test-recording?case=wrong-token"))
				.header(headerName, "wrong-token")
				.retrieve()
				.toEntity(String.class);

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
		awaitNewExchanges(repository, before, "/api/test-recording?case=wrong-token");
		assertThat(repository.findAll())
				.extracting(DashboardHttpExchangesIntegrationTest::pathWithQuery)
				.contains("/api/test-recording?case=wrong-token");
	}

	@Test
	void httpExchangesEndpointContainsNoTokenOrInternalHeaderName() throws Exception {
		String headerName = internalHeaderName().toLowerCase(Locale.ROOT);
		String token = internalToken(filter);
		RestClient client = RestClient.create();
		Set<HttpExchange> before = snapshot(repository);

		getOk(client, "/monitor");
		getOk(client, "/monitor/view/beans");
		getOk(client, "/api/test-recording?case=leak-check");

		List<HttpExchange> recorded = awaitNewExchanges(repository, before, "/api/test-recording?case=leak-check");
		assertThat(recorded)
				.extracting(DashboardHttpExchangesIntegrationTest::pathWithQuery)
				.contains("/api/test-recording?case=leak-check");
		assertThat(recorded)
				.anySatisfy(exchange -> assertThat(exchange.getRequest().getHeaders()).isNotEmpty());
		assertThat(recorded)
				.allSatisfy(exchange -> assertThat(exchange.getRequest().getHeaders().keySet())
						.noneMatch(name -> name.toLowerCase(Locale.ROOT).equals(headerName)));

		ResponseEntity<String> response = client.get()
				.uri(url("/actuator/httpexchanges"))
				.retrieve()
				.toEntity(String.class);

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
		String body = response.getBody();
		assertThat(body).isNotNull();
		assertThat(body).doesNotContain(token);

		awaitNewExchanges(repository, before, "/actuator/httpexchanges");
	}

	private void getOk(RestClient client, String path) {
		ResponseEntity<String> response = client.get()
				.uri(url(path))
				.retrieve()
				.toEntity(String.class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
	}

	private String url(String path) {
		return "http://127.0.0.1:" + port + path;
	}

	static Set<HttpExchange> snapshot(InMemoryHttpExchangeRepository repository) {
		Set<HttpExchange> seen = Collections.newSetFromMap(new IdentityHashMap<>());
		seen.addAll(repository.findAll());
		return seen;
	}

	static List<HttpExchange> newExchanges(InMemoryHttpExchangeRepository repository, Set<HttpExchange> before) {
		return repository.findAll().stream()
				.filter(exchange -> !before.contains(exchange))
				.toList();
	}

	static List<HttpExchange> awaitNewExchanges(
			InMemoryHttpExchangeRepository repository,
			Set<HttpExchange> before,
			String... expectedPaths) {
		Awaitility.await()
				.atMost(Duration.ofSeconds(5))
				.untilAsserted(() -> {
					List<String> paths = newExchanges(repository, before).stream()
							.map(DashboardHttpExchangesIntegrationTest::pathWithQuery)
							.toList();
					assertThat(paths).contains(expectedPaths);
				});
		return newExchanges(repository, before);
	}

	static String pathWithQuery(HttpExchange exchange) {
		String path = exchange.getRequest().getUri().getRawPath();
		String query = exchange.getRequest().getUri().getRawQuery();
		return query == null ? path : path + "?" + query;
	}

	static String internalHeaderName() throws Exception {
		Field field = DashboardHttpExchangesFilter.class.getDeclaredField("INTERNAL_HEADER_NAME");
		field.setAccessible(true);
		return (String) field.get(null);
	}

	private static String internalToken(DashboardHttpExchangesFilter filter) throws Exception {
		Field field = DashboardHttpExchangesFilter.class.getDeclaredField("token");
		field.setAccessible(true);
		return (String) field.get(filter);
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class TestEndpointConfig {

		@RestController
		static class TestRecordingController {

			@GetMapping("/api/test-recording")
			String testRecording() {
				return "ok";
			}
		}
	}
}
