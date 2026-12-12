package dev.ers.kafka;

import java.nio.charset.StandardCharsets;

import org.apache.kafka.common.header.Header;

/** Kafka headers ERS writes on every record a producer publishes through it. */
public final class Headers {

	public static final String EVENT = "ers-event";
	public static final String VERSION = "ers-version";
	public static final String PRODUCER = "ers-producer";

	private Headers() {
	}

	static String read(org.apache.kafka.common.header.Headers headers, String name) {
		Header h = headers.lastHeader(name);
		return h == null || h.value() == null ? null : new String(h.value(), StandardCharsets.UTF_8);
	}

	static Integer readInt(org.apache.kafka.common.header.Headers headers, String name) {
		String v = read(headers, name);
		try {
			return v == null ? null : Integer.valueOf(v);
		}
		catch (NumberFormatException e) {
			return null;
		}
	}
}
