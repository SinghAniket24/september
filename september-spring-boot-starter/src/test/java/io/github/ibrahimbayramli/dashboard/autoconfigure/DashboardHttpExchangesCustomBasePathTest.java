package io.github.ibrahimbayramli.dashboard.autoconfigure;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.actuate.web.exchanges.HttpExchange;
import org.springframework.boot.actuate.web.exchanges.InMemoryHttpExchangeRepository;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Set;

import static io.github.ibrahimbayramli.dashboard.autoconfigure.DashboardHttpExchangesIntegrationTest.awaitNewExchanges;
import static io.github.ibrahimbayramli.dashboard.autoconfigure.DashboardHttpExchangesIntegrationTest.snapshot;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
		classes = {DashboardTestApplication.class, DashboardHttpExchangesIntegrationTest.TestEndpointConfig.class},
		webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = {
				"september.dashboard.enabled=true",
				"september.dashboard.base-path=/ops",
				"management.endpoints.web.exposure.include=*",
				"management.endpoints.access.default=unrestricted"
		}
)
class DashboardHttpExchangesCustomBasePathTest {

	@Autowired
	private InMemoryHttpExchangeRepository repository;

	@LocalServerPort
	private int port;

	@Test
	void excludesCustomBasePathAndRecordsMonitorPath() {
		RestClient client = RestClient.create();
		Set<HttpExchange> before = snapshot(repository);

		getOk(client, "/ops");
		getOk(client, "/ops/view/beans");
		getOk(client, "/september/css/dashboard.css");
		getOk(client, "/api/test-recording?case=custom");
		ResponseEntity<String> monitor = client.get()
				.uri(url("/monitor"))
				.retrieve()
				.onStatus(status -> status.is4xxClientError(), (req, res) -> {
				})
				.toEntity(String.class);
		assertThat(monitor.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

		List<String> recordedPaths = awaitNewExchanges(
						repository,
						before,
						"/api/test-recording?case=custom",
						"/monitor").stream()
				.map(DashboardHttpExchangesIntegrationTest::pathWithQuery)
				.toList();

		assertThat(recordedPaths)
				.contains("/api/test-recording?case=custom", "/monitor")
				.noneMatch(path -> path.equals("/ops") || path.startsWith("/ops/"))
				.noneMatch(path -> path.startsWith("/september/"))
				.noneMatch(path -> path.startsWith("/actuator"));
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
}
