package org.egov.eligibility.repository;

import org.egov.eligibility.dto.Model.RuleSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Rule sets from JSON files: every {@code *.json} under the given locations (for example
 * {@code classpath:rulesets/} and a folder on disk). Each file holds one rule set. Used for local runs, tests and
 * as the source when loading rule sets into MDMS.
 *
 * <p>With a {@code publishDir}, the rule editor can publish: each publish writes a new file there and never changes an
 * existing one, so a version named in a stored result always means the same rules. Without it, publishing is off.
 */
public class FileRuleSetStore implements RuleSetStore {

	private static final Logger log = LoggerFactory.getLogger(FileRuleSetStore.class);

	private final List<RuleSet> ruleSets;

	private final ObjectMapper json;

	private final Path publishDir;

	public FileRuleSetStore(ObjectMapper json, List<String> locations) {
		this(json, locations, null);
	}

	public FileRuleSetStore(ObjectMapper json, List<String> locations, Path publishDir) {
		this.json = json;
		this.publishDir = publishDir;
		List<RuleSet> loaded = new ArrayList<>();
		PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
		List<String> all = new ArrayList<>(locations);
		if (publishDir != null && Files.isDirectory(publishDir)) {
			all.add(publishDir.toUri().toString());
		}
		for (String location : all) {
			String pattern = location.endsWith("/") ? location + "**/*.json" : location + "/**/*.json";
			try {
				for (Resource r : resolver.getResources(pattern)) {
					try (InputStream in = r.getInputStream()) {
						loaded.add(json.readValue(in, RuleSet.class));
					}
				}
			}
			catch (Exception e) {
				throw new IllegalStateException("Could not read rule sets from " + location + ": " + e.getMessage(), e);
			}
		}
		this.ruleSets = new CopyOnWriteArrayList<>(loaded);
		log.info("loaded {} rule set(s) from {}", ruleSets.size(), all);
	}

	@Override
	public Optional<RuleSet> byCode(String tenantId, String code, Integer version) {
		return RuleSetStore.pick(ruleSets.stream().filter(rs -> code.equals(rs.code())).toList(), tenantId, version);
	}

	@Override
	public Optional<RuleSet> byService(String tenantId, String serviceCode, Integer version) {
		return RuleSetStore.pick(ruleSets.stream()
			.filter(rs -> rs.appliesTo() != null && serviceCode.equals(rs.appliesTo().serviceCode()))
			.toList(), tenantId, version);
	}

	@Override
	public List<RuleSet> all(String tenantId) {
		return ruleSets.stream().filter(rs -> RuleSetStore.appliesToTenant(rs, tenantId)).toList();
	}

	@Override
	public boolean canPublish() {
		return publishDir != null;
	}

	@Override
	public String publishNote() {
		return canPublish() ? "Each publish adds a new version. Published versions are never changed."
				: "Publishing is off on this installation (no folder is set for published rule sets).";
	}

	@Override
	public synchronized RuleSet publish(String tenantId, RuleSet ruleSet) {
		if (!canPublish()) {
			throw new UnsupportedOperationException(publishNote());
		}
		String code = ruleSet.code();
		if (code == null || !code.matches("[A-Za-z0-9_.-]{1,120}")) {
			throw new IllegalArgumentException("A rule set code may use letters, digits, dot, dash and underscore only.");
		}
		if (tenantId == null || !tenantId.matches("[A-Za-z0-9_.-]{1,64}")) {
			throw new IllegalArgumentException("A tenant id may use letters, digits, dot, dash and underscore only.");
		}
		int next = ruleSets.stream()
			.filter(rs -> code.equals(rs.code()) && RuleSetStore.appliesToTenant(rs, tenantId))
			.mapToInt(RuleSet::versionOrOne)
			.max()
			.orElse(0) + 1;
		RuleSet saved = new RuleSet(code, next, tenantId, ruleSet.name(), ruleSet.appliesTo(), ruleSet.rules(),
				ruleSet.questions());
		try {
			Files.createDirectories(publishDir);
			Path file = publishDir.resolve(tenantId + "." + code + ".v" + next + ".json");
			// CREATE_NEW: a published version is never overwritten.
			Files.writeString(file, json.writer().with(SerializationFeature.INDENT_OUTPUT).writeValueAsString(saved),
					StandardOpenOption.CREATE_NEW);
		}
		catch (IOException e) {
			throw new IllegalStateException("Could not save the rule set: " + e.getMessage(), e);
		}
		ruleSets.add(saved);
		log.info("published rule set {} v{} for tenant {}", code, next, tenantId);
		return saved;
	}
}
