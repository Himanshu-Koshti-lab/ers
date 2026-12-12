package dev.ers.auth;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.ers.config.ErsProperties;

/** Sign-in sessions in the database. The browser holds a random token; the table only its SHA-256. */
@Service
public class SessionStore {

	public record Principal(String username, Role role) {
	}

	private final LoginSessionRepository sessions;
	private final AppUserRepository users;
	private final Clock clock;
	private final Duration idle;
	private final Duration max;
	private final SecureRandom random = new SecureRandom();

	public SessionStore(LoginSessionRepository sessions, AppUserRepository users, Clock clock, ErsProperties props) {
		this.sessions = sessions;
		this.users = users;
		this.clock = clock;
		this.idle = Duration.ofMinutes(props.auth().sessionIdleMinutes());
		this.max = Duration.ofHours(props.auth().sessionMaxHours());
	}

	public Duration maxAge() {
		return max;
	}

	/** Starts a session and returns the token for the cookie. Also clears out expired sessions. */
	@Transactional
	public String create(String username) {
		byte[] raw = new byte[32];
		random.nextBytes(raw);
		String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
		Instant now = clock.instant();
		sessions.deleteExpired(now.minus(idle), now.minus(max));
		sessions.save(new LoginSession(Tokens.sha256(token), username, now));
		return token;
	}

	@Transactional
	public Optional<Principal> lookup(String token) {
		Instant now = clock.instant();
		var found = sessions.findById(Tokens.sha256(token));
		if (found.isEmpty()) {
			return Optional.empty();
		}
		LoginSession s = found.get();
		if (s.getLastSeen().isBefore(now.minus(idle)) || s.getCreatedAt().isBefore(now.minus(max))) {
			sessions.delete(s);
			return Optional.empty();
		}
		var user = users.findById(s.getUsername());
		if (user.isEmpty()) {
			sessions.delete(s);
			return Optional.empty();
		}
		// The UI polls every few seconds: move last_seen at most once a minute.
		if (s.getLastSeen().isBefore(now.minusSeconds(60))) {
			s.seen(now);
		}
		return Optional.of(new Principal(s.getUsername(), user.get().getRole()));
	}

	@Transactional
	public void delete(String token) {
		sessions.deleteById(Tokens.sha256(token));
	}
}
