package dev.ers.registration;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A request to produce or consume one version of an event, and, once approved, the right to do it. */
@Entity
@Table(name = "registration")
public class Registration {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(nullable = false, length = 40)
	private String app;

	@Column(name = "event_id", nullable = false)
	private Long eventId;

	@Column(nullable = false)
	private int version;

	@Enumerated(EnumType.STRING)
	@Column(name = "role", nullable = false, length = 10)
	private Direction direction;

	/** JSON array of field names. */
	@Column(nullable = false, columnDefinition = "text")
	private String fields;

	@Column(nullable = false, length = 500)
	private String purpose;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 8)
	private Delivery delivery;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 10)
	private Status status;

	@Column(name = "requested_by", nullable = false, length = 32)
	private String requestedBy;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	@Column(name = "decided_by", length = 32)
	private String decidedBy;

	@Column(name = "decided_at")
	private Instant decidedAt;

	@Column(name = "decision_note", length = 500)
	private String decisionNote;

	@Column(name = "key_hash", length = 64, unique = true)
	private String keyHash;

	@Column(name = "key_prefix", length = 16)
	private String keyPrefix;

	@Column(name = "key_issued_at")
	private Instant keyIssuedAt;

	@Column(nullable = false)
	private long delivered;

	@Column(nullable = false)
	private long published;

	@Column(name = "last_used_at")
	private Instant lastUsedAt;

	protected Registration() {
	}

	Registration(String app, Long eventId, int version, Direction direction, Delivery delivery, String fields,
			String purpose, String requestedBy, Instant now) {
		this.delivery = delivery;
		this.app = app;
		this.eventId = eventId;
		this.version = version;
		this.direction = direction;
		this.fields = fields;
		this.purpose = purpose;
		this.status = Status.PENDING;
		this.requestedBy = requestedBy;
		this.createdAt = now;
	}

	void decide(Status status, String by, String note, Instant now) {
		this.status = status;
		this.decidedBy = by;
		this.decidedAt = now;
		this.decisionNote = note;
		if (status != Status.APPROVED) {
			this.keyHash = null;
		}
	}

	void issueKey(String hash, String prefix, Instant now) {
		this.keyHash = hash;
		this.keyPrefix = prefix;
		this.keyIssuedAt = now;
	}

	void used(long deliveredNow, long publishedNow, Instant now) {
		this.delivered += deliveredNow;
		this.published += publishedNow;
		this.lastUsedAt = now;
	}

	/** The Kafka consumer group of this registration: prefix.app.id, e.g. ers.fraud-service.1. */
	public String group(String prefix) {
		return prefix + "." + app + "." + id;
	}

	public Long getId() {
		return id;
	}

	public String getApp() {
		return app;
	}

	public Long getEventId() {
		return eventId;
	}

	public int getVersion() {
		return version;
	}

	public Direction getDirection() {
		return direction;
	}

	public Delivery getDelivery() {
		return delivery;
	}

	String getFields() {
		return fields;
	}

	public String getPurpose() {
		return purpose;
	}

	public Status getStatus() {
		return status;
	}

	public String getRequestedBy() {
		return requestedBy;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public String getDecidedBy() {
		return decidedBy;
	}

	public Instant getDecidedAt() {
		return decidedAt;
	}

	public String getDecisionNote() {
		return decisionNote;
	}

	String getKeyHash() {
		return keyHash;
	}

	public String getKeyPrefix() {
		return keyPrefix;
	}

	public Instant getKeyIssuedAt() {
		return keyIssuedAt;
	}

	public long getDelivered() {
		return delivered;
	}

	public long getPublished() {
		return published;
	}

	public Instant getLastUsedAt() {
		return lastUsedAt;
	}
}
