package dev.ers.web;

import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** Turns errors into {"message": "..."} with a status that says what went wrong. */
@RestControllerAdvice
public class ErrorHandler {

	@ExceptionHandler(HttpProblem.class)
	ResponseEntity<Map<String, String>> problem(HttpProblem e) {
		return body(e.status(), e.getMessage());
	}

	@ExceptionHandler(MethodArgumentNotValidException.class)
	ResponseEntity<Map<String, String>> invalid(MethodArgumentNotValidException e) {
		var first = e.getBindingResult().getFieldErrors().stream().findFirst();
		return body(HttpStatus.BAD_REQUEST,
				first.map(f -> f.getField() + ": " + f.getDefaultMessage()).orElse("Invalid request"));
	}

	@ExceptionHandler(MethodArgumentTypeMismatchException.class)
	ResponseEntity<Map<String, String>> mismatch(MethodArgumentTypeMismatchException e) {
		return body(HttpStatus.BAD_REQUEST, e.getName() + ": invalid value " + e.getValue());
	}

	@ExceptionHandler(HttpMessageNotReadableException.class)
	ResponseEntity<Map<String, String>> unreadable(HttpMessageNotReadableException e) {
		return body(HttpStatus.BAD_REQUEST, "The request body is not valid JSON for this call");
	}

	private static ResponseEntity<Map<String, String>> body(HttpStatus status, String message) {
		return ResponseEntity.status(status).body(Map.of("message", message == null ? status.getReasonPhrase() : message));
	}
}
