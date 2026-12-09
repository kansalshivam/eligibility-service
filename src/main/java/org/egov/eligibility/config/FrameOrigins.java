package org.egov.eligibility.config;

import java.io.IOException;
import java.util.List;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * The web addresses allowed to show the block's screens in a frame ({@code UI_ALLOWED_HOST_ORIGINS}), and the header
 * that tells browsers so. Every answer carries {@code Content-Security-Policy: frame-ancestors 'self' <origins>}: a page
 * on any other address cannot frame the screens (so it cannot lay its own page over the Publish button). The screens'
 * own message check (in {@code ui/block.js}) uses the same list.
 *
 * <p>Each origin must be exactly {@code scheme://host[:port]}: anything else (a path, a wildcard, a space or a
 * semicolon) stops the service at start-up, because it could break or widen the header.
 */
@Component
public class FrameOrigins extends OncePerRequestFilter {

	private static final String ORIGIN = "https?://[A-Za-z0-9.-]+(:[0-9]{1,5})?";

	private final List<String> origins;

	private final String policy;

	public FrameOrigins(EligibilityProperties props) {
		List<String> raw = props.ui() == null || props.ui().allowedHostOrigins() == null ? List.of()
				: props.ui().allowedHostOrigins();
		List<String> clean = raw.stream().map(String::trim).filter(s -> !s.isEmpty()).toList();
		for (String o : clean) {
			if (!o.matches(ORIGIN)) {
				throw new IllegalStateException("UI_ALLOWED_HOST_ORIGINS: '" + o
						+ "' is not a web origin. Write each as scheme://host or scheme://host:port, with no path or '/' at the end.");
			}
		}
		this.origins = clean;
		this.policy = "frame-ancestors 'self'" + (clean.isEmpty() ? "" : " " + String.join(" ", clean))
				+ "; object-src 'none'; base-uri 'self'";
	}

	/** The allowed origins, for {@code /v1/info}. */
	public List<String> origins() {
		return origins;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		response.setHeader("Content-Security-Policy", policy);
		response.setHeader("X-Content-Type-Options", "nosniff");
		chain.doFilter(request, response);
	}
}
