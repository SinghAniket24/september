package io.github.ibrahimbayramli.dashboard.autoconfigure;

import io.github.ibrahimbayramli.dashboard.web.DashboardHttpExchangesFilter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.actuate.autoconfigure.web.exchanges.HttpExchangesProperties;
import org.springframework.boot.actuate.web.exchanges.HttpExchange;
import org.springframework.boot.actuate.web.exchanges.HttpExchangeRepository;
import org.springframework.boot.actuate.web.exchanges.InMemoryHttpExchangeRepository;
import org.springframework.boot.servlet.actuate.web.exchanges.HttpExchangesFilter;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Locale;
import java.util.Set;

import static io.github.ibrahimbayramli.dashboard.autoconfigure.DashboardHttpExchangesIntegrationTest.awaitNewExchanges;
import static io.github.ibrahimbayramli.dashboard.autoconfigure.DashboardHttpExchangesIntegrationTest.snapshot;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
		classes = {
				DashboardTestApplication.class,
				DashboardHttpExchangesIntegrationTest.TestEndpointConfig.class,
				DashboardHttpExchangesCustomFilterTest.HostFilterConfig.class
		},
		webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = {
				"september.dashboard.enabled=true",
				"september.dashboard.base-path=/monitor",
				"management.endpoints.web.exposure.include=*",
				"management.endpoints.access.default=unrestricted",
				"management.httpexchanges.recording.include=time-taken,request-headers"
		}
)
class DashboardHttpExchangesCustomFilterTest {

	@Autowired
	private ApplicationContext context;

	@Autowired
	private InMemoryHttpExchangeRepository repository;

	@LocalServerPort
	private int port;

	@Test
	void backsOffAndSendsNoInternalHeaderWhenHostDefinesFilter() throws Exception {
		String headerName = DashboardHttpExchangesIntegrationTest.internalHeaderName().toLowerCase(Locale.ROOT);
		assertThat(context.getBeansOfType(DashboardHttpExchangesFilter.class)).isEmpty();
		assertThat(context.getBeansOfType(HttpExchangesFilter.class)).hasSize(1);

		RestClient client = RestClient.create();
		Set<HttpExchange> before = snapshot(repository);
		getOk(client, "/monitor");
		getOk(client, "/monitor/view/beans");
		getOk(client, "/api/test-recording?case=host-filter");

		awaitNewExchanges(
				repository,
				before,
				"/api/test-recording?case=host-filter",
				"/actuator/beans");
		List<HttpExchange> exchanges = repository.findAll();
		assertThat(exchanges)
				.extracting(DashboardHttpExchangesIntegrationTest::pathWithQuery)
				.contains("/api/test-recording?case=host-filter", "/actuator/beans");
		assertThat(exchanges)
				.anySatisfy(exchange -> assertThat(exchange.getRequest().getHeaders()).isNotEmpty());
		assertThat(exchanges)
				.allSatisfy(exchange -> assertThat(exchange.getRequest().getHeaders().keySet())
						.noneMatch(name -> name.toLowerCase(Locale.ROOT).equals(headerName)));
	}

	private void getOk(RestClient client, String path) {
		ResponseEntity<String> response = client.get()
				.uri("http://127.0.0.1:" + port + path)
				.retrieve()
				.toEntity(String.class);
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class HostFilterConfig {

		@Bean
		HttpExchangesFilter hostHttpExchangesFilter(
				HttpExchangeRepository repository,
				HttpExchangesProperties properties) {
			return new HttpExchangesFilter(repository, properties.getRecording().getInclude());
		}
	}
}
