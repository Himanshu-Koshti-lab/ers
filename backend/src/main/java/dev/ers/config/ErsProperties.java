package dev.ers.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** The ers.* settings in application.yml. */
@ConfigurationProperties("ers")
public record ErsProperties(Topics topics, Consume consume, boolean seedCatalog, Auth auth) {

	/** New topics ERS creates for new events (an existing topic is used as it is). */
	public record Topics(int partitions, short replicationFactor) {
	}

	/**
	 * Reading for consumers. start: where a consumer's first read begins (earliest or latest). maxRecords: the most
	 * one call returns. maxWaitMs: how long one call waits for records when there are none yet.
	 */
	public record Consume(String start, int maxRecords, int maxWaitMs) {
	}

	public record Auth(String adminUsername, String adminPassword, String userUsername, String userPassword,
			int sessionIdleMinutes, int sessionMaxHours, boolean secureCookie, boolean devLogin) {
	}
}
