package dev.ers.auth;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/** A signed-in browser. The browser holds a random token; this row holds only its SHA-256. */
@Entity
@Table(name = "login_session", indexes = @Index(name = "ix_login_session_user", columnList = "username"))
public class LoginSession {

	@Id
	@Column(name = "token_hash", length = 64)
	private String tokenHash;

	@Column(nullable = false, length = 32)
	private String username;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	@Column(name = "last_seen", nullable = false)
	private Instant lastSeen;

	protected LoginSession() {
	}

	LoginSession(String tokenHash, String username, Instant now) {
		this.tokenHash = tokenHash;
		this.username = username;
		this.createdAt = now;
		this.lastSeen = now;
	}

	String getUsername() {
		return username;
	}

	Instant getCreatedAt() {
		return createdAt;
	}

	Instant getLastSeen() {
		return lastSeen;
	}

	void seen(Instant now) {
		this.lastSeen = now;
	}
}
