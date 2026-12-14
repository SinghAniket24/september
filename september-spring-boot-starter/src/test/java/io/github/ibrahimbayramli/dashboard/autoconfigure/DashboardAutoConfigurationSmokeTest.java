package io.github.ibrahimbayramli.dashboard.autoconfigure;

import io.github.ibrahimbayramli.dashboard.web.DashboardController;
import io.github.ibrahimbayramli.dashboard.web.PayloadUiMapper;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
		classes = DashboardTestApplication.class,
		webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = {
				"september.dashboard.enabled=true",
				"september.dashboard.base-path=/monitor",
				"september.dashboard.title=Test Monitor",
				"management.endpoints.web.exposure.include=*",
				"management.endpoints.access.default=unrestricted",
				"management.info.env.enabled=true",
				"info.app.name=september-test"
		}
)
class DashboardAutoConfigurationSmokeTest {

	@Autowired
	private ApplicationContext context;

	@LocalServerPort
	private int port;

	@Test
	void registersDashboardAndServesUiOnHostPort() {
		assertThat(context.getBeansOfType(DashboardController.class)).hasSize(1);

		RestClient client = RestClient.create();
		ResponseEntity<String> home = client.get()
				.uri("http://127.0.0.1:" + port + "/monitor")
				.retrieve()
				.toEntity(String.class);

		assertThat(home.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(home.getBody()).contains("Test Monitor");
		assertThat(home.getBody()).contains("september/logo.png");
		assertThat(home.getBody()).contains("Endpoint Explorer");

		ResponseEntity<String> metrics = client.get()
				.uri("http://127.0.0.1:" + port + "/monitor/metrics")
				.retrieve()
				.toEntity(String.class);
		assertThat(metrics.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(metrics.getBody()).contains("type=\"search\"");
		assertThat(metrics.getBody()).contains("jvm.memory.used");
		assertThat(metrics.getBody()).doesNotContain("Health bands");
	}

	@ParameterizedTest(name = "renders structured endpoint page for {0}")
	@MethodSource("endpointNames")
	void servesStructuredEndpointPages(String endpoint) {
		ResponseEntity<String> response = RestClient.create()
				.get()
				.uri("http://127.0.0.1:" + port + "/monitor/view/" + endpoint)
				.retrieve()
				.toEntity(String.class);

		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
		assertThat(response.getBody())
				.as("structured view for %s", endpoint)
				.containsAnyOf("class=\"data-table ui-table\"", "class=\"kv-list\"")
				.doesNotContain("class=\"payload\"");
	}

	private static Stream<String> endpointNames() {
		return PayloadUiMapper.supportedEndpoints().stream();
	}
}
