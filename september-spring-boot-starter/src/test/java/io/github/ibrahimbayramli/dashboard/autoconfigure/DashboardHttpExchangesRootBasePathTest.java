package io.github.ibrahimbayramli.dashboard.autoconfigure;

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

import java.util.List;
import java.util.Set;

import static io.github.ibrahimbayramli.dashboard.autoconfigure.DashboardHttpExchangesIntegrationTest.awaitNewExchanges;
import static io.github.ibrahimbayramli.dashboard.autoconfigure.DashboardHttpExchangesIntegrationTest.snapshot;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
		classes = {
				DashboardTestApplication.class,
				DashboardHttpExchangesIntegrationTest.TestEndpointConfig.class,
				DashboardHttpExchangesRootBasePathTest.HostCacheEndpointConfig.class
		},
		webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = {
				"september.dashboard.enabled=true",
				"september.dashboard.base-path=/",
				"management.endpoints.web.exposure.include=*",
				"management.endpoints.access.default=unrestricted"
		}
)
class DashboardHttpExchangesRootBasePathTest {

	@Autowired
	private InMemoryHttpExchangeRepository repository;

	@LocalServerPort
	private int port;

	@Test
	void excludesRootDashboardRoutesAndRecordsAppAndHostCacheRequests() {
		RestClient client = RestClient.create();
		Set<HttpExchange> before = snapshot(repository);

		getOk(client, "/");
		getOk(client, "/metrics");
		getOk(client, "/view/beans");
		getOk(client, "/cache");
		getOk(client, "/api/test-recording?case=root");

		List<String> recordedPaths = awaitNewExchanges(
						repository,
						before,
						"/cache",
						"/api/test-recording?case=root").stream()
				.map(DashboardHttpExchangesIntegrationTest::pathWithQuery)
				.toList();

		assertThat(recordedPaths)
				.contains("/cache", "/api/test-recording?case=root")
				.doesNotContain("/", "/metrics", "/view/beans")
				.noneMatch(path -> path.startsWith("/actuator"));
	}

	private void getOk(RestClient client, String path) {
		ResponseEntity<String> response = client.get()
				.uri("http://127.0.0.1:" + port + path)
				.retrieve()
				.toEntity(String.class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class HostCacheEndpointConfig {

		@RestController
		static class HostCacheController {

			@GetMapping("/cache")
			String cache() {
				return "host-cache";
			}
		}
	}
}
