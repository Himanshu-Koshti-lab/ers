package dev.ers.catalog;

import tools.jackson.databind.JsonNode;

/** What a field's value must be. TIMESTAMP is an ISO-8601 string such as 2026-12-12T10:15:00Z. */
public enum FieldType {
	STRING, NUMBER, INTEGER, BOOLEAN, TIMESTAMP, OBJECT;

	/** Whether a (non-null) JSON value fits this type. */
	public boolean accepts(JsonNode v) {
		return switch (this) {
			case STRING -> v.isString();
			case NUMBER -> v.isNumber();
			case INTEGER -> v.isIntegralNumber();
			case BOOLEAN -> v.isBoolean();
			case OBJECT -> v.isObject();
			case TIMESTAMP -> v.isString() && parses(v.asString());
		};
	}

	private static boolean parses(String s) {
		try {
			java.time.OffsetDateTime.parse(s);
			return true;
		}
		catch (java.time.format.DateTimeParseException e) {
			return false;
		}
	}
}
