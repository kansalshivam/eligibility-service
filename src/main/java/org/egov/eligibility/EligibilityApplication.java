package org.egov.eligibility;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * DIGIT 3.0 eligibility building block.
 *
 * <p>Answers one question for any service built on DIGIT (an LnP licence type or a Studio service): given the
 * service's rule set and an applicant's answers, is the applicant eligible, not eligible, or does a person need to
 * check? Every rule gives its own result and a plain reason. The service is stateless: callers keep the result with
 * their application.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class EligibilityApplication {

	public static void main(String[] args) {
		SpringApplication.run(EligibilityApplication.class, args);
	}
}
