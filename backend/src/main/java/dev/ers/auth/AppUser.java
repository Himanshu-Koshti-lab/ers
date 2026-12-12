package dev.ers.auth;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** An ERS login, with a bcrypt password hash. */
@Entity
@Table(name = "app_user")
public class AppUser {

	@Id
	@Column(length = 32)
	private String username;

	@Column(name = "password_hash", nullable = false, length = 72)
	private String passwordHash;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 8)
	private Role role;

	@Column(name = "failed_logins", nullable = false)
	private int failedLogins;

	@Column(name = "locked_until")
	private Instant lockedUntil;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	protected AppUser() {
	}

	AppUser(String username, String passwordHash, Role role, Instant now) {
		this.username = username;
		this.passwordHash = passwordHash;
		this.role = role;
		this.createdAt = now;
	}

	public String getUsername() {
		return username;
	}

	String getPasswordHash() {
		return passwordHash;
	}

	public Role getRole() {
		return role;
	}

	int getFailedLogins() {
		return failedLogins;
	}

	Instant getLockedUntil() {
		return lockedUntil;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	boolean lockedAt(Instant now) {
		return lockedUntil != null && lockedUntil.isAfter(now);
	}

	void setPasswordHash(String passwordHash) {
		this.passwordHash = passwordHash;
	}

	void setRole(Role role) {
		this.role = role;
	}

	void setFailures(int failedLogins, Instant lockedUntil) {
		this.failedLogins = failedLogins;
		this.lockedUntil = lockedUntil;
	}
}
