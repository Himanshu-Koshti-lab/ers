package dev.ers.kafka;

import java.time.Instant;

import tools.jackson.databind.JsonNode;

/**
 * One event as ERS hands it out: where it sits in Kafka, the version its producer declared (ers-version header; null
 * when it was written without ERS) and data, which holds only the fields the registration asked for. A record that
 * is not a JSON object has data null and malformed true.
 */
public record EventRecord(int partition, long offset, Instant timestamp, String key, Integer version, String producer,
		JsonNode data, boolean malformed) {
}
