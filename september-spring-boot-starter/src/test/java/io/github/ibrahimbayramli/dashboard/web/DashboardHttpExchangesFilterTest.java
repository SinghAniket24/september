package io.github.ibrahimbayramli.dashboard.web;

import io.github.ibrahimbayramli.dashboard.autoconfigure.DashboardProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.actuate.web.exchanges.InMemoryHttpExchangeRepository;
import org.springframework.boot.actuate.web.exchanges.Include;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class DashboardHttpExchangesFilterTest {

	@Test
	void excludesDashboardAndStaticPathsWithContextPath() {
		DashboardHttpExchangesFilter filter = newFilter("/monitor");

		assertThat(filter.shouldNotFilter(request("/app", "/app/monitor/metrics"))).isTrue();
		assertThat(filter.shouldNotFilter(request("/app", "/app/september/css/dashboard.css"))).isTrue();
		assertThat(filter.shouldNotFilter(request("/app", "/app/api/test-recording"))).isFalse();
	}

	@Test
	void doesNotMatchBoundaryPathForMonitorBasePath() {
		DashboardHttpExchangesFilter filter = newFilter("/monitor");

		assertThat(filter.shouldNotFilter(request("", "/monitor"))).isTrue();
		assertThat(filter.shouldNotFilter(request("", "/monitor/"))).isTrue();
		assertThat(filter.shouldNotFilter(request("", "/monitoring"))).isFalse();
		assertThat(filter.shouldNotFilter(request("", "/monitor-api"))).isFalse();
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"/",
			"/view",
			"/view/x",
			"/lookup",
			"/metrics",
			"/metrics/example",
			"/cache",
			"/cache/put"
	})
	void excludesOnlyDashboardRoutesForRootBasePath(String path) {
		DashboardHttpExchangesFilter filter = newFilter("/", true);

		assertThat(filter.shouldNotFilter(request("", path))).isTrue();
	}

	@Test
	void excludesCacheRoutesOnlyWhenCacheAdminEnabledForRootBasePath() {
		DashboardHttpExchangesFilter enabled = newFilter("/", true);
		DashboardHttpExchangesFilter disabled = newFilter("/", false);

		assertThat(enabled.shouldNotFilter(request("", "/cache"))).isTrue();
		assertThat(enabled.shouldNotFilter(request("", "/cache/put"))).isTrue();
		assertThat(disabled.shouldNotFilter(request("", "/cache"))).isFalse();
		assertThat(disabled.shouldNotFilter(request("", "/cache/put"))).isFalse();

		for (String path : new String[]{"/", "/view", "/metrics"}) {
			assertThat(enabled.shouldNotFilter(request("", path))).isTrue();
			assertThat(disabled.shouldNotFilter(request("", path))).isTrue();
		}
	}

	@Test
	void doesNotExcludeAppPathForRootBasePath() {
		DashboardHttpExchangesFilter filter = newFilter("/", true);

		assertThat(filter.shouldNotFilter(request("", "/api/test-recording"))).isFalse();
		assertThat(filter.shouldNotFilter(request("", "/metrics/a/b"))).isFalse();
		assertThat(filter.shouldNotFilter(request("", "/cache/other"))).isFalse();
	}

	@Test
	void matchesOnlyValidTokenAndOmitsTokenFromToString() {
		DashboardHttpExchangesFilter filter = newFilter("/monitor");

		MockHttpServletRequest valid = request("", "/api/test-recording");
		valid.addHeader(DashboardHttpExchangesFilter.INTERNAL_HEADER_NAME, filter.internalToken());
		assertThat(filter.shouldNotFilter(valid)).isTrue();

		MockHttpServletRequest wrong = request("", "/api/test-recording");
		wrong.addHeader(DashboardHttpExchangesFilter.INTERNAL_HEADER_NAME, "wrong-token");
		assertThat(filter.shouldNotFilter(wrong)).isFalse();

		assertThat(filter.toString()).doesNotContain(filter.internalToken());
	}

	private static DashboardHttpExchangesFilter newFilter(String basePath) {
		return newFilter(basePath, false);
	}

	private static DashboardHttpExchangesFilter newFilter(String basePath, boolean cacheAdminEnabled) {
		DashboardProperties properties = new DashboardProperties();
		properties.setBasePath(basePath);
		properties.setCacheAdminEnabled(cacheAdminEnabled);
		DashboardPaths paths = new DashboardPaths(properties, new StandardEnvironment());
		return new DashboardHttpExchangesFilter(
				new InMemoryHttpExchangeRepository(),
				Include.defaultIncludes(),
				paths,
				cacheAdminEnabled);
	}

	private static MockHttpServletRequest request(String contextPath, String requestUri) {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", requestUri);
		request.setContextPath(contextPath);
		return request;
	}
}
