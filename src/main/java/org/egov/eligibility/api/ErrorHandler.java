package org.egov.eligibility.api;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.List;
import java.util.Map;

/** Errors in the DIGIT shape: {@code {"Errors":[{"code","message","description","params"}]}}. */
@RestControllerAdvice
public class ErrorHandler {

	private static final Logger log = LoggerFactory.getLogger(ErrorHandler.class);

	@ExceptionHandler(ApiException.class)
	ResponseEntity<Map<String, Object>> api(ApiException e) {
		return body(e.status(), e.code(), e.getMessage());
	}

	@ExceptionHandler(MissingRequestHeaderException.class)
	ResponseEntity<Map<String, Object>> header(MissingRequestHeaderException e) {
		return body(400, "ELIGIBILITY_HEADER_MISSING", "Missing header " + e.getHeaderName() + ".");
	}

	@ExceptionHandler(HttpMessageNotReadableException.class)
	ResponseEntity<Map<String, Object>> unreadable(HttpMessageNotReadableException e) {
		return body(400, "ELIGIBILITY_BAD_REQUEST", "The request body could not be read as JSON of the expected shape.");
	}

	@ExceptionHandler(RuntimeException.class)
	ResponseEntity<Map<String, Object>> other(RuntimeException e) {
		log.error("unexpected error", e);
		return body(500, "ELIGIBILITY_INTERNAL_ERROR", "Something went wrong while checking eligibility.");
	}

	private static ResponseEntity<Map<String, Object>> body(int status, String code, String message) {
		return ResponseEntity.status(status)
			.body(Map.of("Errors", List.of(Map.of("code", code, "message", message, "description", message,
					"params", List.of()))));
	}
}
