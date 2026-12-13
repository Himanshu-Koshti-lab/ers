package dev.ers.registration;

/**
 * How an approved registration moves its events.
 * <ul>
 * <li>ERS: through ERS's API (GET or POST /api/v1/events); ERS reads or writes Kafka for the application.</li>
 * <li>DIRECT: the application reads or writes Kafka itself, with the topic, consumer group and fields ERS gives it
 * at /api/v1/registration. ERS stays the place where access is asked for, approved and revoked, but is not on the
 * path of every event.</li>
 * </ul>
 */
public enum Delivery {
	ERS, DIRECT
}
