package dev.ers.catalog;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** An event ERS knows, carried on one Kafka topic. */
@Entity
@Table(name = "event_type")
public class EventType {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(nullable = false, unique = true, length = 64)
	private String name;

	@Column(nullable = false, length = 249)
	private String topic;

	@Column(nullable = false, length = 500)
	private String description;

	@Column(name = "created_by", nullable = false, length = 32)
	private String createdBy;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	protected EventType() {
	}

	EventType(String name, String topic, String description, String createdBy, Instant now) {
		this.name = name;
		this.topic = topic;
		this.description = description;
		this.createdBy = createdBy;
		this.createdAt = now;
	}

	public Long getId() {
		return id;
	}

	public String getName() {
		return name;
	}

	public String getTopic() {
		return topic;
	}

	public String getDescription() {
		return description;
	}

	public String getCreatedBy() {
		return createdBy;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	void setDescription(String description) {
		this.description = description;
	}
}
