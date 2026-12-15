package io.github.ibrahimbayramli.dashboard.web;

import org.springframework.core.env.StandardEnvironment;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import io.github.ibrahimbayramli.dashboard.autoconfigure.DashboardProperties;

import static org.assertj.core.api.Assertions.assertThat;

class PayloadUiMapperTest {

	private PayloadUiMapper mapper;

	@BeforeEach
	void setUp() {
		DashboardProperties properties = new DashboardProperties();
		DashboardPaths paths = new DashboardPaths(properties, new StandardEnvironment());
		mapper = new PayloadUiMapper(JsonMapper.builder().build(), paths, properties);
	}

	@Test
	void mapsConfigPropsDetailToPropertyTable() {
		String payload = """
				{
				  "contexts": {
				    "application": {
				      "beans": {
				        "catalog-com.example.CatalogProperties": {
				          "prefix": "catalog",
				          "inputs": {
				            "series": [
				              {
				                "code": {
				                  "value": "TP.DK.USD.A.YTL",
				                  "origin": "class path resource [series-catalog.yaml] - 7:13",
				                  "originParents": ["class path resource [application.yaml] - 40:13"]
				                },
				                "keywords": [
				                  {
				                    "value": "usd",
				                    "origin": "class path resource [series-catalog.yaml] - 9:18",
				                    "originParents": ["class path resource [application.yaml] - 40:13"]
				                  }
				                ]
				              }
				            ]
				          }
				        }
				      }
				    }
				  }
				}
				""";

		StructuredView view = mapper.map("configprops/catalog", payload);

		assertThat(view.tables()).hasSize(1);
		StructuredView.DataTable table = view.tables().get(0);
		assertThat(table.columns()).containsExactly("Property", "Value", "Origin");
		assertThat(table.rows()).hasSize(2);
		assertThat(table.rows().get(0).cells().get(0)).isEqualTo("series[0].code");
		assertThat(table.rows().get(0).cells().get(1)).isEqualTo("TP.DK.USD.A.YTL");
		assertThat(table.rows().get(0).cells().get(2))
				.isEqualTo("series-catalog.yaml:7:13 ← application.yaml:40:13");
		assertThat(table.rows().get(1).cells().get(0)).isEqualTo("series[0].keywords[0]");
		assertThat(view.keyValues()).isNotEmpty();
	}

	@Test
	void mapsEnvPropertySourcesWithCountAndShortNames() {
		String payload = """
				{
				  "activeProfiles": [],
				  "propertySources": [
				    {
				      "name": "Config resource 'class path resource [application.yaml]' via location 'optional:classpath:/'",
				      "properties": { "server.port": { "value": 8080 } }
				    },
				    {
				      "name": "systemProperties",
				      "properties": { "user.home": { "value": "/tmp" }, "os.name": { "value": "mac" } }
				    }
				  ]
				}
				""";

		StructuredView view = mapper.map("env", payload);

		assertThat(view.tables()).hasSize(1);
		StructuredView.DataTable table = view.tables().get(0);
		assertThat(table.columns()).containsExactly("Source", "Count");
		assertThat(table.rows().get(0).cells()).containsExactly("application.yaml", "1");
		assertThat(table.rows().get(1).cells()).containsExactly("systemProperties", "2");
		assertThat(view.keyValues().get(0).items().get(0).value()).isEqualTo("(none)");
	}

	@Test
	void mapsHttpExchangesToTablePreservingOrder() {
		String payload = """
				{
				  "exchanges": [
				    {
				      "timestamp": "2026-12-14T14:19:22.123Z",
				      "request": {
				        "method": "GET",
				        "uri": "http://localhost:8080/api/orders",
				        "headers": { "accept": ["application/json"] }
				      },
				      "response": {
				        "status": 200,
				        "headers": { "content-type": ["application/json"] }
				      },
				      "timeTaken": "PT0.2513009S"
				    },
				    {
				      "timestamp": "2026-12-14T14:18:10.000Z",
				      "request": {
				        "method": "POST",
				        "uri": "http://localhost:8080/api/orders"
				      },
				      "response": {
				        "status": 201
				      },
				      "timeTaken": "PT1.5S"
				    }
				  ]
				}
				""";

		StructuredView view = mapper.map("httpexchanges", payload);

		assertThat(view.tables()).hasSize(1);
		StructuredView.DataTable table = view.tables().get(0);
		assertThat(table.columns()).containsExactly("Method", "URI", "Status", "Duration", "Time");
		assertThat(table.rows()).hasSize(2);
		assertThat(table.rows().get(0).cells()).containsExactly(
				"GET",
				"http://localhost:8080/api/orders",
				"200",
				"251 ms",
				"2026-12-14T14:19:22.123Z");
		assertThat(table.rows().get(1).cells()).containsExactly(
				"POST",
				"http://localhost:8080/api/orders",
				"201",
				"1.50 s",
				"2026-12-14T14:18:10.000Z");
	}

	@Test
	void mapsEmptyHttpExchangesToKeyValueFallback() {
		String payload = """
				{
				  "exchanges": []
				}
				""";

		StructuredView view = mapper.map("httpexchanges", payload);

		assertThat(view.tables()).isEmpty();
		assertThat(view.keyValues()).hasSize(1);
		assertThat(view.keyValues().get(0).title()).isEqualTo("HTTP exchanges");
		assertThat(view.keyValues().get(0).items()).containsExactly(
				new StructuredView.KeyValue("exchanges", "none"));
	}

	@Test
	void mapsHttpExchangeWithMissingTimeTakenAsDash() {
		String payload = """
				{
				  "exchanges": [
				    {
				      "timestamp": "2026-12-14T14:19:22.123Z",
				      "request": {
				        "method": "GET",
				        "uri": "http://localhost:8080/actuator/health"
				      },
				      "response": {
				        "status": 200
				      }
				    }
				  ]
				}
				""";

		StructuredView view = mapper.map("httpexchanges", payload);

		assertThat(view.tables()).hasSize(1);
		assertThat(view.tables().get(0).rows()).hasSize(1);
		assertThat(view.tables().get(0).rows().get(0).cells()).containsExactly(
				"GET",
				"http://localhost:8080/actuator/health",
				"200",
				"-",
				"2026-12-14T14:19:22.123Z");
	}

	@Test
	void mapsHttpExchangeWithInvalidTimeTakenAsDash() {
		String payload = """
				{
				  "exchanges": [
				    {
				      "timestamp": "2026-12-14T14:19:22.123Z",
				      "request": {
				        "method": "DELETE",
				        "uri": "http://localhost:8080/api/orders/1"
				      },
				      "response": {
				        "status": 204
				      },
				      "timeTaken": "not-a-duration"
				    }
				  ]
				}
				""";

		StructuredView view = mapper.map("httpexchanges", payload);

		assertThat(view.tables()).hasSize(1);
		assertThat(view.tables().get(0).rows()).hasSize(1);
		assertThat(view.tables().get(0).rows().get(0).cells()).containsExactly(
				"DELETE",
				"http://localhost:8080/api/orders/1",
				"204",
				"-",
				"2026-12-14T14:19:22.123Z");
	}

	@Test
	void mapsHttpExchangeWithNullTimeTakenAsDash() {
		String payload = """
				{
				  "exchanges": [
				    {
				      "timestamp": "2026-12-14T14:19:22.123Z",
				      "request": {
				        "method": "GET",
				        "uri": "http://localhost:8080/api/orders"
				      },
				      "response": {
				        "status": 200
				      },
				      "timeTaken": null
				    }
				  ]
				}
				""";

		StructuredView view = mapper.map("httpexchanges", payload);

		assertThat(view.tables()).hasSize(1);
		assertThat(view.tables().get(0).rows()).hasSize(1);
		assertThat(view.tables().get(0).rows().get(0).cells()).containsExactly(
				"GET",
				"http://localhost:8080/api/orders",
				"200",
				"-",
				"2026-12-14T14:19:22.123Z");
	}
}
