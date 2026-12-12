package dev.ers.registration;

/** PRODUCER: writes the event through ERS. CONSUMER: reads it through ERS, shaped to the fields it asked for. */
public enum Direction {
	PRODUCER, CONSUMER
}
