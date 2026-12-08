package org.egov.eligibility.controller;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.egov.eligibility.engine.AnswerPath;
import org.egov.eligibility.engine.ContactFields;
import org.egov.eligibility.engine.EligibilityEngine;
import org.egov.eligibility.engine.FieldsNeeded;
import org.egov.eligibility.engine.RuleSetValidator;
import org.egov.eligibility.client.RecordLookup.Caller;
import org.egov.eligibility.dto.Model.CheckResult;
import org.egov.eligibility.dto.Model.Mode;
import org.egov.eligibility.dto.Model.Outcome;
import org.egov.eligibility.dto.Model.RuleOutcome;
import org.egov.eligibility.dto.Model.RuleResult;
import org.egov.eligibility.dto.Model.RuleSet;
import org.egov.eligibility.exception.ApiException;
import org.egov.eligibility.repository.RuleSetStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * DIGIT Studio plug-in endpoint, following Studio's "Plugin & Fee API Contracts": public-service calls it during a
 * workflow transition configured with an {@code ELIGIBILITY} operation (event {@code ON_ACTION} on any action the
 * service designer picks: submit, or a later step), before the workflow step.
 *
 * <p>"Flag" is the default: the check runs on the data the applicant submitted, a failed check is flagged for the officer
 * and nothing is refused. "Block" is a setting.
 *
 * <p>Request: {@code requestInfo}, {@code context} (tenantId, serviceCode, applicationNumber, currentState, action,
 * triggeredBy), {@code config}, {@code application} (applicant details already stripped by Studio) and, optionally,
 * {@code inputs}: the answers the rules need that Studio passes in explicitly (see
 * {@code GET /v1/rulesets/{code}/_fields}). The answers checked are {@code application.serviceDetails}, then
 * {@code application.address}, then {@code inputs} (which wins on the same field). {@code application.applicants} is
 * never read, and any answer that is a name, phone number or email is dropped before the rules run.
 *
 * <p>{@code config} for this operation, all optional:
 * <ul>
 * <li>{@code ruleSetCode}: else the rule set for {@code context.serviceCode}; {@code ruleSetVersion} pins one
 * version (a published service should pin the version it was published with), else the newest.</li>
 * <li>{@code onNotEligible}: {@code FLAG} (default) lets the action go on and marks the application for the officer;
 * {@code BLOCK} stops it.</li>
 * <li>{@code onNeedsCheck}: {@code CONTINUE} (default) lets the action go on with the open points for the officer;
 * {@code BLOCK} stops it.</li>
 * <li>{@code blockAs}: {@code HTTP_ERROR} (default) answers a block with HTTP 422, which today's public-service
 * treats as a failed required step; {@code STATUS} answers HTTP 200 with {@code status: FAILURE}, as the contract
 * describes, for when public-service honours it.</li>
 * </ul>
 *
 * <p>Every answer carries {@code data.reasons} (one plain line per unmet or open condition)
 * and {@code data.eligibility} (the full result with the rule set code and version, for Studio to store with the
 * application). A blocked answer also carries {@code message} (all reasons in one line) and DIGIT {@code Errors}, so
 * a screen that shows only the error message still shows why.
 */
@RestController
@RequestMapping("/v1/studio")
public class StudioPluginController {

	private static final Logger log = LoggerFactory.getLogger(StudioPluginController.class);

	static final int BLOCK_STATUS = 422;

	private final RuleSetStore store;

	private final EligibilityEngine engine;

	private final String blockVersion;

	public StudioPluginController(RuleSetStore store, EligibilityEngine engine,
			@Value("${eligibility.block-version:dev}") String blockVersion) {
		this.store = store;
		this.engine = engine;
		this.blockVersion = blockVersion;
	}

	public record PluginContext(String tenantId, String serviceCode, String applicationNumber, String currentState,
			String action, String triggeredBy) {
	}

	public record PluginRequest(Map<String, Object> requestInfo, PluginContext context, Map<String, Object> config,
			Map<String, Object> application, Map<String, Object> inputs, Map<String, Object> enteredFees,
			Map<String, Object> emitData) {
	}

	/** One DIGIT-style error entry. */
	public record PluginError(String code, String message, String description) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record PluginResponse(Map<String, Object> responseInfo, String status, List<Object> emits,
			Map<String, Object> data, List<String> reasons, String message,
			@JsonProperty("Errors") List<PluginError> errors) {
	}

	@PostMapping("/_plugin")
	public ResponseEntity<PluginResponse> plugin(
			@RequestHeader(value = "Authorization", required = false) String authorization,
			@RequestBody PluginRequest request) {
		PluginContext ctx = request.context();
		Map<String, Object> config = request.config() == null ? Map.of() : request.config();
		// Studio passes the step's settings as the designer saved them and does not check them, so the block checks
		// them here: a wrong value falls back to the safe choice and is named in the answer for the designer to fix.
		List<String> settingsNotes = new ArrayList<>();
		boolean blockAsStatus = "STATUS".equalsIgnoreCase(
				oneOf(config, "blockAs", List.of("HTTP_ERROR", "STATUS"), "HTTP_ERROR", settingsNotes));
		String tenantId = ctx == null ? null : ctx.tenantId();
		String code = str(config.get("ruleSetCode"));
		// 2, "2" and "2.0" are the same version; anything else that is given is a mistake.
		String rawVersion = str(config.get("ruleSetVersion"));
		Integer version = rawVersion != null && rawVersion.trim().matches("[0-9]{1,9}([.]0+)?")
				? Integer.valueOf(rawVersion.trim().replaceAll("[.].*", "")) : null;
		boolean badVersion = rawVersion != null && (version == null || version < 1);
		String serviceCode = ctx == null ? null : ctx.serviceCode();

		boolean flagNotEligible = !"BLOCK".equalsIgnoreCase(
				oneOf(config, "onNotEligible", List.of("FLAG", "BLOCK"), "FLAG", settingsNotes));
		Run run = new Run(ctx == null ? null : ctx.applicationNumber(), ctx == null ? null : ctx.action(),
				flagNotEligible, blockAsStatus, settingsNotes);
		if (badVersion) {
			// A pinned version that cannot be read must never quietly become "the newest rules".
			return notChecked(run, "ELIGIBILITY_SETTINGS_INVALID", "The rule version in this step's settings (" + rawVersion
					+ ") is not a whole number, so no rules were used.");
		}

		CheckResult result;
		try {
			Optional<RuleSet> found = code != null ? store.byCode(tenantId, code, version)
					: serviceCode != null ? store.byService(tenantId, serviceCode, version) : Optional.empty();
			if (found.isEmpty()) {
				return notChecked(run, "ELIGIBILITY_RULESET_NOT_FOUND", "No eligibility rules are set up for this service"
						+ (version == null ? "." : " with version " + version + "."));
			}
			RuleSet rs = found.get();
			RuleSetValidator.requireValid(rs);
			result = engine.check(rs, answersFrom(request.application(), request.inputs(), rs), Mode.SUBMIT,
					str(config.get("locale")), new Caller(tenantId, userIdFrom(request.requestInfo()),
							accessOf(authorization, request.requestInfo())));
		}
		catch (ApiException e) {
			return notChecked(run, e.code(), e.getMessage());
		}
		catch (RuntimeException e) {
			log.error("the eligibility check could not run", e);
			return notChecked(run, "ELIGIBILITY_INTERNAL_ERROR", "Something went wrong while checking eligibility.");
		}

		boolean blockOnNeedsCheck = "BLOCK".equalsIgnoreCase(
				oneOf(config, "onNeedsCheck", List.of("CONTINUE", "BLOCK"), "CONTINUE", settingsNotes));
		boolean block = switch (result.outcome()) {
			case ELIGIBLE -> false;
			case NOT_ELIGIBLE -> !flagNotEligible;
			case NEEDS_CHECK -> blockOnNeedsCheck;
		};

		List<String> reasons = reasons(result);
		List<String> notMet = reasons(result, RuleOutcome.FAIL);
		// The application goes on but an officer must look: a flagged "not eligible", or open points.
		Map<String, Object> data = record(run, result.outcome().name(),
				!block && result.outcome() != Outcome.ELIGIBLE);
		data.put("checkedAt", result.checkedAt());
		data.put("ruleSet", result.ruleSet());
		data.put("reasons", reasons);
		if (!settingsNotes.isEmpty()) {
			data.put("settingsNotes", settingsNotes);
		}
		data.put("eligibility", result);
		if (block) {
			// The message leads with what blocked: the unmet rules when "not eligible", else the open points.
			List<String> forMessage = result.outcome() == Outcome.NOT_ELIGIBLE && !notMet.isEmpty() ? notMet : reasons;
			return blocked(data, forMessage, "ELIGIBILITY_" + result.outcome().name(), blockAsStatus, reasons);
		}
		return ResponseEntity.ok(new PluginResponse(Map.of(), "SUCCESS", List.of(), data, reasons, null, null));
	}

	/** What one plug-in call is about and how its step is set up. */
	private record Run(String applicationNumber, String action, boolean flag, boolean blockAsStatus,
			List<String> settingsNotes) {
	}

	/**
	 * The rules could not be run (none set up, wrong settings, rules not readable right now). Flag mode answers normally
	 * with outcome NOT_CHECKED, so the officer sees "not checked" rather than nothing: a failed optional step is only
	 * logged by the host and leaves no record. Stop mode stops the action with the reason.
	 */
	private ResponseEntity<PluginResponse> notChecked(Run run, String errorCode, String reason) {
		Map<String, Object> data = record(run, "NOT_CHECKED", true);
		data.put("error", errorCode);
		List<String> why = List.of(reason);
		data.put("reasons", why);
		if (!run.settingsNotes().isEmpty()) {
			data.put("settingsNotes", run.settingsNotes());
		}
		return run.flag() ? ResponseEntity.ok(new PluginResponse(Map.of(), "SUCCESS", List.of(), data, why, null, null))
				: blocked(data, why, errorCode, run.blockAsStatus(), why);
	}

	private static ResponseEntity<PluginResponse> blocked(Map<String, Object> data, List<String> forMessage,
			String errorCode, boolean asStatus, List<String> reasons) {
		String message = forMessage.isEmpty() ? "The application does not meet the eligibility rules."
				: String.join(" ", forMessage.stream().map(StudioPluginController::sentence).toList());
		PluginResponse body = new PluginResponse(Map.of(), "FAILURE", List.of(), data, reasons, message,
				List.of(new PluginError(errorCode, message, message)));
		return asStatus ? ResponseEntity.ok(body) : ResponseEntity.status(BLOCK_STATUS).body(body);
	}

	/**
	 * The record a host keeps for one run of the check: which application, at which action, what came out, whether
	 * the officer must look, and (added by the caller) when, with which rules and the reasons. One record per run, so
	 * a host that keeps them all has the history when an action runs again.
	 */
	private Map<String, Object> record(Run run, String outcome, boolean flagged) {
		Map<String, Object> data = new LinkedHashMap<>();
		data.put("operation", "ELIGIBILITY");
		data.put("applicationNumber", run.applicationNumber());
		data.put("action", run.action());
		data.put("outcome", outcome);
		data.put("flaggedForOfficer", flagged);
		data.put("blockVersion", blockVersion);
		return data;
	}

	/**
	 * The caller's access, used only for the register and issued-licence look-ups and never kept or logged: the
	 * {@code Authorization} header when the host sends one, else the token a DIGIT host puts in
	 * {@code requestInfo.authToken}. From {@code requestInfo} the plug-in reads only this token and the user's id
	 * ({@code userInfo.uuid}, passed to the same look-ups as {@code X-User-ID}); never the user's name, phone or email.
	 * With no access given, those look-ups answer "an officer checks".
	 */
	public static String accessOf(String authorization, Map<String, Object> requestInfo) {
		if (authorization != null && !authorization.isBlank()) {
			return authorization;
		}
		if (requestInfo != null && requestInfo.get("authToken") instanceof String t && !t.isBlank()) {
			return t.regionMatches(true, 0, "Bearer ", 0, 7) ? t : "Bearer " + t;
		}
		return null;
	}

	/**
	 * Only the answers the rule set declares it reads (see {@code /rulesets/{code}/_fields}), copied path by path, with
	 * any name, phone or email removed. Everything else the host sends is dropped here, before any rule runs.
	 */
	public static Map<String, Object> answersFrom(Map<String, Object> application, Map<String, Object> inputs, RuleSet rs) {
		Map<String, Object> all = answersFrom(application, inputs);
		Map<String, Object> declared = new LinkedHashMap<>();
		for (FieldsNeeded.NeededField f : FieldsNeeded.of(rs)) {
			Object v = AnswerPath.get(all, f.field());
			if (v != null) {
				put(declared, f.field(), v);
			}
		}
		return ContactFields.without(declared);
	}

	@SuppressWarnings("unchecked")
	private static void put(Map<String, Object> target, String path, Object value) {
		String[] parts = path.split("\\.");
		Map<String, Object> node = target;
		for (int i = 0; i < parts.length - 1; i++) {
			Object next = node.get(parts[i]);
			if (!(next instanceof Map<?, ?>)) {
				next = new LinkedHashMap<String, Object>();
				node.put(parts[i], next);
			}
			node = (Map<String, Object>) next;
		}
		node.put(parts[parts.length - 1], value);
	}

	@SuppressWarnings("unchecked")
	static Map<String, Object> answersFrom(Map<String, Object> application, Map<String, Object> inputs) {
		Map<String, Object> answers = new LinkedHashMap<>();
		if (application != null) {
			if (application.get("serviceDetails") instanceof Map<?, ?> details) {
				answers.putAll((Map<String, Object>) details);
			}
			if (application.get("address") instanceof Map<?, ?> address) {
				answers.put("address", address);
			}
		}
		if (inputs != null) {
			answers.putAll(inputs);
		}
		return ContactFields.without(answers);
	}

	/** One line ending in a full stop, so several read as plain sentences. */
	private static String sentence(String line) {
		String t = line.strip();
		return t.endsWith(".") || t.endsWith("?") || t.endsWith("!") ? t : t + ".";
	}

	private static List<String> reasons(CheckResult result) {
		return reasons(result, RuleOutcome.FAIL, RuleOutcome.NEEDS_CHECK);
	}

	private static List<String> reasons(CheckResult result, RuleOutcome... outcomes) {
		List<RuleOutcome> wanted = List.of(outcomes);
		List<String> out = new ArrayList<>();
		for (RuleResult r : result.results()) {
			if (wanted.contains(r.outcome())) {
				String label = r.label() == null ? r.ruleId() : r.label().replaceAll("[.\\s]+$", "");
				String line = label + (r.reason() != null ? ": " + r.reason() : "");
				out.add(line);
			}
		}
		return out;
	}

	private static String userIdFrom(Map<String, Object> requestInfo) {
		if (requestInfo != null && requestInfo.get("userInfo") instanceof Map<?, ?> u) {
			return str(u.get("uuid"));
		}
		return null;
	}

	/**
	 * One of the allowed values of a setting, case ignored. Missing gives the default quietly; anything else gives the
	 * default and a note saying what was wrong and what was used.
	 */
	private static String oneOf(Map<String, Object> config, String key, List<String> allowed, String dflt,
			List<String> notes) {
		String v = str(config.get(key));
		if (v == null) {
			return dflt;
		}
		for (String a : allowed) {
			if (a.equalsIgnoreCase(v.trim())) {
				return a;
			}
		}
		notes.add("Setting " + key + " '" + v + "' is not one of " + String.join(", ", allowed) + "; used " + dflt + ".");
		return dflt;
	}

	private static String str(Object o) {
		return o == null || String.valueOf(o).isBlank() ? null : String.valueOf(o);
	}
}
