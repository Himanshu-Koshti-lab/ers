package dev.ers.catalog;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One version of an event's shape. Its fields never change; a change is a new version. */
@Entity
@Table(name = "event_version")
public class EventVersion {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "event_id", nullable = false)
	private Long eventId;

	@Column(nullable = false)
	private int version;

	/** JSON array of FieldSpec. */
	@Column(nullable = false, columnDefinition = "text")
	private String fields;

	@Column(nullable = false, length = 500)
	private String notes;

	@Enumerated(jakarta.persistence.EnumType.STRING)
	@Column(nullable = false, length = 12)
	private VersionStatus status;

	@Column(name = "created_by", nullable = false, length = 32)
	private String createdBy;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	protected EventVersion() {
	}

	EventVersion(Long eventId, int version, String fields, String notes, String createdBy, Instant now) {
		this.eventId = eventId;
		this.version = version;
		this.fields = fields;
		this.notes = notes;
		this.status = VersionStatus.ACTIVE;
		this.createdBy = createdBy;
		this.createdAt = now;
	}

	public Long getId() {
		return id;
	}

	public Long getEventId() {
		return eventId;
	}

	public int getVersion() {
		return version;
	}

	String getFields() {
		return fields;
	}

	public String getNotes() {
		return notes;
	}

	public VersionStatus getStatus() {
		return status;
	}

	public String getCreatedBy() {
		return createdBy;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	void setStatus(VersionStatus status) {
		this.status = status;
	}
}
