package io.github.ibrahimbayramli.dashboard.web;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.actuate.web.exchanges.HttpExchangeRepository;
import org.springframework.boot.actuate.web.exchanges.Include;
import org.springframework.boot.servlet.actuate.web.exchanges.HttpExchangesFilter;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Set;

public class DashboardHttpExchangesFilter extends HttpExchangesFilter {

	static final String INTERNAL_HEADER_NAME = "X-September-Internal-Probe";

	private static final SecureRandom SECURE_RANDOM = new SecureRandom();
	private static final String STATIC_PREFIX_WITH_SLASH = DashboardPaths.STATIC_PREFIX + "/";

	private final String basePath;
	private final boolean cacheAdminEnabled;
	private final String token;
	private final byte[] tokenBytes;

	public DashboardHttpExchangesFilter(
			HttpExchangeRepository repository,
			Set<Include> includes,
			DashboardPaths paths,
			boolean cacheAdminEnabled) {
		super(repository, includes);
		this.basePath = paths.basePath();
		this.cacheAdminEnabled = cacheAdminEnabled;
		byte[] random = new byte[32];
		SECURE_RANDOM.nextBytes(random);
		this.token = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
		this.tokenBytes = this.token.getBytes(StandardCharsets.UTF_8);
	}

	String internalToken() {
		return token;
	}

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		String header = request.getHeader(INTERNAL_HEADER_NAME);
		if (header != null && MessageDigest.isEqual(tokenBytes, header.getBytes(StandardCharsets.UTF_8))) {
			return true;
		}
		String path = requestPath(request);
		if (path.startsWith(STATIC_PREFIX_WITH_SLASH)) {
			return true;
		}
		return isDashboardPath(path);
	}

	private String requestPath(HttpServletRequest request) {
		String uri = request.getRequestURI();
		if (uri == null) {
			return "";
		}
		String contextPath = request.getContextPath();
		if (StringUtils.hasText(contextPath) && uri.startsWith(contextPath)) {
			return uri.substring(contextPath.length());
		}
		return uri;
	}

	private boolean isDashboardPath(String path) {
		if (!"/".equals(basePath)) {
			return path.equals(basePath) || path.startsWith(basePath + "/");
		}
		boolean coreDashboardRoute = "/".equals(path)
				|| "/view".equals(path)
				|| path.startsWith("/view/")
				|| "/lookup".equals(path)
				|| "/metrics".equals(path)
				|| isSingleSegmentUnder(path, "/metrics/");
		if (coreDashboardRoute) {
			return true;
		}
		if (!cacheAdminEnabled) {
			return false;
		}
		return "/cache".equals(path)
				|| "/cache/put".equals(path)
				|| "/cache/evict".equals(path)
				|| "/cache/clear".equals(path)
				|| "/cache/remove".equals(path)
				|| "/cache/create".equals(path);
	}

	private static boolean isSingleSegmentUnder(String path, String prefix) {
		if (!path.startsWith(prefix) || path.length() == prefix.length()) {
			return false;
		}
		return path.indexOf('/', prefix.length()) < 0;
	}
}
