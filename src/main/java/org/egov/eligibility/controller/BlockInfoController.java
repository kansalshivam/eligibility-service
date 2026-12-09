package org.egov.eligibility.controller;

import java.util.List;
import java.util.Map;

import org.egov.eligibility.config.EligibilityProperties;
import org.egov.eligibility.config.FrameOrigins;
import org.egov.eligibility.config.PublishAccess;
import org.egov.eligibility.engine.FieldPolicy;
import org.egov.eligibility.repository.RuleSetStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * What this block is and what its screens may do, in one small answer: for a host deciding whether it can use this
 * version of the block and how to set up its step (the two step modes, the time limit to give the call), and for the
 * block's own screens (which origins may frame them, whether publishing is on). Holds no data about anyone.
 */
@RestController
@RequestMapping("/v1")
public class BlockInfoController {

	/**
	 * Version of the plug-in contract this block follows (request and answer shapes). 1.1 added the step setting
	 * {@code mode} and {@code onNotChecked}, and the timing and step-mode fields of this answer; nothing was removed.
	 */
	static final String CONTRACT_VERSION = "1.1";

	/** Room on top of the look-up budget for reading the rules and answering, in the time a host gives the call. */
	static final long ANSWER_ROOM_MS = 2500;

	private final RuleSetStore store;

	private final EligibilityProperties props;

	private final PublishAccess access;

	private final FrameOrigins frames;

	private final String blockVersion;

	public BlockInfoController(RuleSetStore store, EligibilityProperties props, PublishAccess access, FrameOrigins frames,
			@Value("${eligibility.block-version:dev}") String blockVersion) {
		this.store = store;
		this.props = props;
		this.access = access;
		this.frames = frames;
		this.blockVersion = blockVersion;
	}

	public record Screen(String name, String path, String shownAs) {
	}

	/** One way a designer can set the step up: what the host writes in the step's config and its {@code required}. */
	public record StepMode(String mode, String meaning, Map<String, Object> config, boolean required) {
	}

	/**
	 * {@code lookupBudgetMs}: the most all register and licence look-ups of one check take together.
	 * {@code rulesReadTimeoutMs}: the wait for MDMS to connect, and again for its answer, when the rules are read.
	 * {@code recommendedTimeoutMs}: the time limit a host should give the call: the look-up budget plus room to read the
	 * rules and answer. A host's limit at or below {@code lookupBudgetMs} cuts off answers the block would still give.
	 */
	public record Info(String block, String blockVersion, String contractVersion, String pluginPath,
			List<String> worksAt, List<Screen> screens, String storesPersonalData, String digitAccess,
			boolean canPublish, String publishNote, String publishLogin, List<String> allowedHostOrigins,
			long lookupBudgetMs, long rulesReadTimeoutMs, long recommendedTimeoutMs, List<StepMode> stepModes,
			Map<String, Object> fieldPolicy) {
	}

	@GetMapping("/info")
	public Info info() {
		String off = !store.canPublish() ? store.publishNote() : access.offReason();
		long budget = props.registry() == null || props.registry().lookupBudget() == null ? 0
				: props.registry().lookupBudget().toMillis();
		long mdms = props.mdms() == null || props.mdms().timeout() == null ? 0 : props.mdms().timeout().toMillis();
		return new Info("eligibility", blockVersion, CONTRACT_VERSION, "/v1/studio/_plugin",
				List.of("WORKFLOW_ACTION"),
				List.of(new Screen("rules", "/ui/rules.html", "full screen, opened from the service's set-up"),
						new Screen("result", "/ui/result.html", "panel on the officer's application page")),
				"none", "caller's access only", off == null, off == null ? store.publishNote() : off, access.loginNeeded(),
				frames.origins(), budget, mdms, budget + ANSWER_ROOM_MS,
				List.of(new StepMode("FLAG", "the action goes on; a failed check is flagged for the officer",
						Map.of("mode", "FLAG"), false),
						new StepMode("STOP", "the action stops when the applicant is not eligible",
								Map.of("mode", "STOP"), true)),
				FieldPolicy.describe());
	}
}
