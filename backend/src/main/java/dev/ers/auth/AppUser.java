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
	@Column(length = 254)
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

	/** The Heimdall account id for a "Sign in with Heimdall" login (no password); null for a password login. */
	@Column(name = "heimdall_sub", length = 64, unique = true)
	private String heimdallSub;

	protected AppUser() {
	}

	AppUser(String username, String passwordHash, Role role, Instant now) {
		this.username = username;
		this.passwordHash = passwordHash;
		this.role = role;
		this.createdAt = now;
	}

	/** A login for a Heimdall account: no password ("!" never matches a bcrypt check). */
	static AppUser heimdall(String username, String sub, Role role, Instant now) {
		AppUser u = new AppUser(username, "!", role, now);
		u.heimdallSub = sub;
		return u;
	}

	public String getHeimdallSub() {
		return heimdallSub;
	}

	public boolean isHeimdall() {
		return heimdallSub != null;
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
