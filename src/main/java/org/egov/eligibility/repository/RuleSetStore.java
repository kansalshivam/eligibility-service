package org.egov.eligibility.repository;

import org.egov.eligibility.dto.Model.Published;
import org.egov.eligibility.dto.Model.RuleSet;

import java.util.List;
import java.util.Optional;

/**
 * Where rule sets live. On DIGIT they are MDMS v2 master data (schema {@code Eligibility.RuleSet}), managed the same
 * way Studio stores service configurations and LnP reads its masters. Locally they are JSON files.
 */
public interface RuleSetStore {

	/** The highest version of {@code code} for the tenant, or the exact {@code version} when given. */
	Optional<RuleSet> byCode(String tenantId, String code, Integer version);

	/**
	 * The rule set that applies to {@code serviceCode} (a licence type or Studio service): its highest version, or the
	 * exact {@code version} when given.
	 */
	Optional<RuleSet> byService(String tenantId, String serviceCode, Integer version);

	List<RuleSet> all(String tenantId);

	/** Whether the rule editor can publish into this store. */
	default boolean canPublish() {
		return false;
	}

	/** Why publishing is on or off, in plain words, for the rule editor to show. */
	default String publishNote() {
		return "Publishing from the rule editor is not switched on for this store.";
	}

	/**
	 * Saves the rule set as a new version for the tenant (one higher than the newest), never overwriting a published
	 * version, so results that name a version can always be explained. {@code published} says who published it and is
	 * saved with it; {@code authorization} is the publisher's own login, passed on to a store that checks access itself.
	 */
	default RuleSet publish(String tenantId, RuleSet ruleSet, Published published,
			String authorization) {
		throw new UnsupportedOperationException(publishNote());
	}

	/** Refuses a code or tenant id that could not be a safe file or record name. */
	static void requireSafeIds(String tenantId, String code) {
		if (code == null || !code.matches("[A-Za-z0-9_.-]{1,120}")) {
			throw new IllegalArgumentException("A rule set code may use letters, digits, dot, dash and underscore only.");
		}
		if (tenantId == null || !tenantId.matches("[A-Za-z0-9_.-]{1,64}")) {
			throw new IllegalArgumentException("A tenant id may use letters, digits, dot, dash and underscore only.");
		}
	}

	/** Shared picking logic: tenant-specific rule sets win over shared ones ({@code tenantId} null or "*"). */
	static Optional<RuleSet> pick(List<RuleSet> candidates, String tenantId, Integer version) {
		return candidates.stream()
			.filter(rs -> version == null || rs.versionOrOne() == version)
			.sorted((a, b) -> {
				int byTenant = Boolean.compare(matchesExactly(b, tenantId), matchesExactly(a, tenantId));
				return byTenant != 0 ? byTenant : Integer.compare(b.versionOrOne(), a.versionOrOne());
			})
			.filter(rs -> appliesToTenant(rs, tenantId))
			.findFirst();
	}

	static boolean appliesToTenant(RuleSet rs, String tenantId) {
		return rs.tenantId() == null || "*".equals(rs.tenantId()) || rs.tenantId().equals(tenantId);
	}

	private static boolean matchesExactly(RuleSet rs, String tenantId) {
		return rs.tenantId() != null && rs.tenantId().equals(tenantId);
	}
}
