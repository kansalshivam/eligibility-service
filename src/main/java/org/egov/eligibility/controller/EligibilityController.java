package org.egov.eligibility.controller;

import org.egov.eligibility.engine.ContactFields;
import org.egov.eligibility.engine.EligibilityEngine;
import org.egov.eligibility.engine.FieldsNeeded;
import org.egov.eligibility.engine.RuleSetValidator;
import org.egov.eligibility.exception.ApiException;
import org.egov.eligibility.client.RecordLookup.Caller;
import org.egov.eligibility.dto.Model.CheckRequest;
import org.egov.eligibility.dto.Model.CheckResult;
import org.egov.eligibility.dto.Model.Finding;
import org.egov.eligibility.dto.Model.Mode;
import org.egov.eligibility.dto.Model.RuleSet;
import org.egov.eligibility.repository.RuleSetStore;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The eligibility API. Behind the DIGIT gateway, which authenticates callers; this service passes the caller's own
 * token and ids on to the registry, which checks access itself.
 */
@RestController
@RequestMapping("/v1")
public class EligibilityController {

	private final RuleSetStore store;

	private final EligibilityEngine engine;

	public EligibilityController(RuleSetStore store, EligibilityEngine engine) {
		this.store = store;
		this.engine = engine;
	}

	/**
	 * Checks an applicant's answers against a service's rule set. {@code mode: PRECHECK} for a citizen's check
	 * before applying (guidance only), {@code SUBMIT} for the check at submit (the caller stores the result).
	 */
	@PostMapping("/_check")
	public CheckResult check(@RequestHeader("X-Tenant-ID") String tenantId,
			@RequestHeader(value = "X-User-ID", required = false) String userId,
			@RequestHeader(value = "Authorization", required = false) String authorization,
			@RequestBody CheckRequest request) {
		RuleSet rs = resolve(tenantId, request.ruleSetCode(), request.ruleSetVersion(), request.serviceCode());
		return engine.check(rs, ContactFields.without(request.answers()), request.modeOrDefault(), request.locale(),
				new Caller(tenantId, userId, authorization));
	}

	@GetMapping("/rulesets")
	public List<RuleSet> list(@RequestHeader("X-Tenant-ID") String tenantId,
			@RequestParam(value = "serviceCode", required = false) String serviceCode) {
		if (serviceCode != null) {
			return store.byService(tenantId, serviceCode, null).map(List::of).orElse(List.of());
		}
		return store.all(tenantId);
	}

	@GetMapping("/rulesets/{code}")
	public RuleSet get(@RequestHeader("X-Tenant-ID") String tenantId, @PathVariable String code,
			@RequestParam(value = "version", required = false) Integer version) {
		return store.byCode(tenantId, code, version)
			.orElseThrow(() -> new ApiException(404, "ELIGIBILITY_RULESET_NOT_FOUND",
					"No rule set '" + code + "'" + versionText(version) + "."));
	}

	/** The answers a rule set reads, for a caller that sends only what the rules need. */
	public record FieldsResponse(String ruleSetCode, int version, List<FieldsNeeded.NeededField> fields) {
	}

	/**
	 * Lists the answers a rule set reads, each marked personal or not (as the rule set declares). Studio removes
	 * applicant details before a plug-in call, so this is the list of fields it would pass in explicitly.
	 */
	@GetMapping("/rulesets/{code}/_fields")
	public FieldsResponse fields(@RequestHeader("X-Tenant-ID") String tenantId, @PathVariable String code,
			@RequestParam(value = "version", required = false) Integer version) {
		RuleSet rs = get(tenantId, code, version);
		return new FieldsResponse(rs.code(), rs.versionOrOne(), FieldsNeeded.of(rs));
	}

	/**
	 * A rule set plus, optionally, the service's form JSON Schema to check field names against. {@code formMustMatch}: set by a host when it publishes or republishes the service, so a rule that reads a form
	 * field the form no longer has is an error, not a warning.
	 */
	public record ValidateRequest(RuleSet ruleSet, Map<String, Object> formSchema, Boolean formMustMatch) {
	}

	public record ValidateResponse(boolean publishable, List<Finding> findings) {
	}

	/** Checks a rule set before it is published. Nothing is saved. */
	@PostMapping("/rulesets/_validate")
	public ResponseEntity<ValidateResponse> validate(@RequestBody ValidateRequest request) {
		Set<String> fields = request.formSchema() == null ? null : RuleSetValidator.fieldsOf(request.formSchema());
		List<Finding> findings = RuleSetValidator.validate(request.ruleSet(), fields);
		if (Boolean.TRUE.equals(request.formMustMatch())) {
			findings = RuleSetValidator.strictForm(findings);
		}
		return ResponseEntity.ok(new ValidateResponse(!RuleSetValidator.hasErrors(findings), findings));
	}

	public record PublishRequest(RuleSet ruleSet, Map<String, Object> formSchema) {
	}

	public record PublishResponse(String ruleSetCode, int version, List<Finding> findings) {
	}

	/**
	 * Publishes a rule set from the rule editor as a new version for the account. It is validated first (against the
	 * service's form when given) and refused while it has errors. Earlier versions stay as they were, so a result that
	 * names a version can always be explained; a service picks up the new version only when its set-up points to it.
	 */
	@PostMapping("/rulesets/_publish")
	public PublishResponse publish(@RequestHeader("X-Tenant-ID") String tenantId,
			@RequestBody PublishRequest request) {
		if (request.ruleSet() == null) {
			throw new ApiException(400, "ELIGIBILITY_RULESET_REQUIRED", "Give the rule set to publish.");
		}
		Set<String> fields = request.formSchema() == null ? null : RuleSetValidator.fieldsOf(request.formSchema());
		List<Finding> findings = RuleSetValidator.validate(request.ruleSet(), fields);
		if (RuleSetValidator.hasErrors(findings)) {
			Finding first = findings.stream().filter(f -> "ERROR".equals(f.severity())).findFirst().orElseThrow();
			throw new ApiException(400, "ELIGIBILITY_RULESET_INVALID",
					"Fix the errors before publishing; first: " + (first.ruleId() == null ? "" : first.ruleId() + ": ")
							+ first.message());
		}
		if (!store.canPublish()) {
			throw new ApiException(409, "ELIGIBILITY_PUBLISH_OFF", store.publishNote());
		}
		try {
			RuleSet saved = store.publish(tenantId, request.ruleSet());
			return new PublishResponse(saved.code(), saved.versionOrOne(), findings);
		}
		catch (IllegalArgumentException e) {
			throw new ApiException(400, "ELIGIBILITY_RULESET_INVALID", e.getMessage());
		}
	}

	/** A draft rule set and sample answers, for the rule editor. */
	public record TryRequest(RuleSet ruleSet, Map<String, Object> answers, String locale) {
	}

	/**
	 * Runs a draft rule set on sample answers. It is validated first and always runs as a check before applying, so
	 * the result is guidance only and a draft can never decide an application. Nothing is saved.
	 */
	@PostMapping("/rulesets/_try")
	public CheckResult tryDraft(@RequestHeader("X-Tenant-ID") String tenantId,
			@RequestHeader(value = "X-User-ID", required = false) String userId,
			@RequestHeader(value = "Authorization", required = false) String authorization,
			@RequestBody TryRequest request) {
		if (request.ruleSet() == null) {
			throw new ApiException(400, "ELIGIBILITY_RULESET_REQUIRED", "Give the draft rule set.");
		}
		List<Finding> findings = RuleSetValidator.validate(request.ruleSet(), null);
		if (RuleSetValidator.hasErrors(findings)) {
			Finding first = findings.stream().filter(f -> "ERROR".equals(f.severity())).findFirst().orElseThrow();
			throw new ApiException(400, "ELIGIBILITY_RULESET_INVALID",
					"The draft has errors; first: " + (first.ruleId() == null ? "" : first.ruleId() + ": ")
							+ first.message());
		}
		return engine.check(request.ruleSet(), ContactFields.without(request.answers()), Mode.PRECHECK, request.locale(),
				new Caller(tenantId, userId, authorization));
	}

	private static String versionText(Integer version) {
		return version == null ? "" : " version " + version;
	}

	private RuleSet resolve(String tenantId, String code, Integer version, String serviceCode) {
		if (code != null && !code.isBlank()) {
			return store.byCode(tenantId, code, version)
				.orElseThrow(() -> new ApiException(404, "ELIGIBILITY_RULESET_NOT_FOUND",
						"No rule set '" + code + "'" + versionText(version) + " for this account."));
		}
		if (serviceCode != null && !serviceCode.isBlank()) {
			return store.byService(tenantId, serviceCode, version)
				.orElseThrow(() -> new ApiException(404, "ELIGIBILITY_RULESET_NOT_FOUND",
						"No eligibility rules" + versionText(version) + " for service '" + serviceCode + "' in this account."));
		}
		throw new ApiException(400, "ELIGIBILITY_RULESET_REQUIRED", "Give ruleSetCode or serviceCode.");
	}
}
