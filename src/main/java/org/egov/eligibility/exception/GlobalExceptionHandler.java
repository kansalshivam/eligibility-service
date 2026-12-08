package org.egov.eligibility.exception;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.List;
import java.util.Map;

/** Errors in the DIGIT shape: {@code {"Errors":[{"code","message","description","params"}]}}. */
@RestControllerAdvice
public class GlobalExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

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

	@ExceptionHandler(MethodArgumentTypeMismatchException.class)
	ResponseEntity<Map<String, Object>> parameter(MethodArgumentTypeMismatchException e) {
		return body(400, "ELIGIBILITY_BAD_REQUEST", "The value of '" + e.getName() + "' is not valid.");
	}

	@ExceptionHandler({ NoResourceFoundException.class, HttpRequestMethodNotSupportedException.class,
			HttpMediaTypeNotSupportedException.class })
	ResponseEntity<Map<String, Object>> address(Exception e) {
		return switch (e) {
			case HttpRequestMethodNotSupportedException m ->
				body(405, "ELIGIBILITY_METHOD_NOT_ALLOWED", "This address does not accept " + m.getMethod() + ".");
			case HttpMediaTypeNotSupportedException m ->
				body(415, "ELIGIBILITY_BAD_REQUEST", "Send the body as application/json.");
			default -> body(404, "ELIGIBILITY_NOT_FOUND", "There is nothing at this address.");
		};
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
