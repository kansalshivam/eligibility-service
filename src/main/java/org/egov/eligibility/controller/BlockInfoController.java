package org.egov.eligibility.controller;

import java.util.List;

import org.egov.eligibility.config.EligibilityProperties;
import org.egov.eligibility.repository.RuleSetStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * What this block is and what its screens may do, in one small answer: for a host deciding whether it can use this
 * version of the block, and for the block's own screens (which origins may frame them, whether publishing is on).
 * Holds no data about anyone.
 */
@RestController
@RequestMapping("/v1")
public class BlockInfoController {

	/** Version of the plug-in contract this block follows (request and answer shapes). */
	static final String CONTRACT_VERSION = "1.0";

	private final RuleSetStore store;

	private final EligibilityProperties props;

	private final String blockVersion;

	public BlockInfoController(RuleSetStore store, EligibilityProperties props,
			@Value("${eligibility.block-version:dev}") String blockVersion) {
		this.store = store;
		this.props = props;
		this.blockVersion = blockVersion;
	}

	public record Screen(String name, String path, String shownAs) {
	}

	public record Info(String block, String blockVersion, String contractVersion, String pluginPath,
			List<String> worksAt, List<Screen> screens, String storesPersonalData, String digitAccess,
			boolean canPublish, String publishNote, List<String> allowedHostOrigins) {
	}

	@GetMapping("/info")
	public Info info() {
		List<String> origins = props.ui() == null || props.ui().allowedHostOrigins() == null ? List.of()
				: props.ui().allowedHostOrigins().stream().map(String::trim).filter(s -> !s.isEmpty()).toList();
		return new Info("eligibility", blockVersion, CONTRACT_VERSION, "/v1/studio/_plugin",
				List.of("WORKFLOW_ACTION"),
				List.of(new Screen("rules", "/ui/rules.html", "full screen, opened from the service's set-up"),
						new Screen("result", "/ui/result.html", "panel on the officer's application page")),
				"none", "caller's access only", store.canPublish(), store.publishNote(), origins);
	}
}
