package dev.ers.auth;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.ers.web.HttpProblem;

/** ERS logins: bcrypt hashes, a lock after 5 wrong passwords in a row, at least one admin at all times. */
@Service
public class UserStore {

	static final int MAX_FAILURES = 5;
	static final Duration LOCK = Duration.ofMinutes(15);
	private static final Pattern USERNAME = Pattern.compile("[a-z][a-z0-9._-]{2,31}");

	/** {@code heimdall}: signs in with Heimdall, has no password, and gets its role from the Heimdall lists. */
	public record User(String username, Role role, Instant createdAt, boolean locked, boolean heimdall) {
	}

	private final AppUserRepository users;
	private final LoginSessionRepository sessions;
	private final Clock clock;
	private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(12);
	// Compared against when the user does not exist, so a wrong username takes as long as a wrong password.
	private final String dummyHash = encoder.encode("ers-no-such-user");

	public UserStore(AppUserRepository users, LoginSessionRepository sessions, Clock clock) {
		this.users = users;
		this.sessions = sessions;
		this.clock = clock;
	}

	/** The user when the password matches and the account is not locked; counts the failure otherwise. */
	@Transactional
	public Optional<User> verify(String username, String password) {
		if (username == null || password == null || !USERNAME.matcher(username).matches() || !fits(password)) {
			encoder.matches("x", dummyHash);
			return Optional.empty();
		}
		var found = users.findById(username);
		if (found.isEmpty()) {
			encoder.matches(password, dummyHash);
			return Optional.empty();
		}
		AppUser u = found.get();
		if (u.isHeimdall()) {
			// No password: Heimdall accounts sign in with Heimdall. Not a failure to count.
			encoder.matches(password, dummyHash);
			return Optional.empty();
		}
		Instant now = clock.instant();
		boolean ok = encoder.matches(password, u.getPasswordHash());
		if (u.lockedAt(now)) {
			return Optional.empty();
		}
		if (!ok) {
			// The fifth failure in a row locks the account for a while and starts the count again.
			int failures = u.getFailedLogins() + 1;
			u.setFailures(failures >= MAX_FAILURES ? 0 : failures, failures >= MAX_FAILURES ? now.plus(LOCK) : u.getLockedUntil());
			return Optional.empty();
		}
		u.setFailures(0, null);
		return Optional.of(view(u, now));
	}

	/** Whether the password is this user's, without counting a failure. For the dev login list. */
	@Transactional(readOnly = true)
	public boolean matches(String username, String password) {
		if (username == null || password == null || password.isEmpty() || !fits(password)) {
			return false;
		}
		return users.findById(username)
			.filter(u -> !u.isHeimdall())
			.map(u -> encoder.matches(password, u.getPasswordHash()))
			.orElse(false);
	}

	@Transactional(readOnly = true)
	public boolean isHeimdall(String username) {
		return users.findById(username).map(AppUser::isHeimdall).orElse(false);
	}

	/**
	 * The login of a Heimdall account that is on the admin or user list, with that role (set again at every
	 * sign-in, so a change of list takes effect at the next one). Created at its first sign-in, named after its email
	 * (else its Heimdall username, else its id). Refused when a password login already has that name.
	 */
	@Transactional
	public synchronized String heimdallSignIn(String sub, String email, String preferredUsername, Role role) {
		var existing = users.findByHeimdallSub(sub);
		if (existing.isPresent()) {
			existing.get().setRole(role);
			existing.get().setFailures(0, null);
			return existing.get().getUsername();
		}
		String name = (email != null && !email.isBlank() ? email : preferredUsername != null && !preferredUsername.isBlank()
				? preferredUsername : sub).trim().toLowerCase(java.util.Locale.ROOT);
		if (name.length() > 254) {
			name = sub;
		}
		if (users.existsById(name)) {
			throw HttpProblem.conflict("A password login named " + name + " already exists");
		}
		users.save(AppUser.heimdall(name, sub, role, clock.instant()));
		return name;
	}

	/** A Heimdall account that is no longer on the lists: its login and sessions go, if it had one. */
	@Transactional
	public synchronized void forgetHeimdall(String sub) {
		users.findByHeimdallSub(sub).ifPresent(u -> {
			sessions.deleteByUsername(u.getUsername());
			users.delete(u);
		});
	}

	@Transactional(readOnly = true)
	public Optional<Role> role(String username) {
		return users.findById(username).map(AppUser::getRole);
	}

	@Transactional(readOnly = true)
	public List<User> list() {
		Instant now = clock.instant();
		return users.findAllByOrderByUsername().stream().map(u -> view(u, now)).toList();
	}

	@Transactional(readOnly = true)
	public long count() {
		return users.count();
	}

	@Transactional(readOnly = true)
	public boolean exists(String username) {
		return users.existsById(username);
	}

	@Transactional
	public synchronized void create(String username, String password, Role role) {
		checkUsername(username);
		checkPassword(password);
		if (role == null) {
			throw HttpProblem.badRequest("Role must be user or admin");
		}
		if (users.existsById(username)) {
			throw HttpProblem.conflict("User " + username + " already exists");
		}
		users.save(new AppUser(username, encoder.encode(password), role, clock.instant()));
	}

	/** Sets a new password, unlocks the account and signs the user out everywhere. */
	@Transactional
	public void setPassword(String username, String password) {
		checkPassword(password);
		AppUser u = users.findById(username).orElseThrow(() -> HttpProblem.notFound("No such user"));
		if (u.isHeimdall()) {
			throw HttpProblem.badRequest(username + " signs in with Heimdall: the password is set there");
		}
		u.setPasswordHash(encoder.encode(password));
		u.setFailures(0, null);
		sessions.deleteByUsername(username);
	}

	@Transactional
	public synchronized void setRole(String username, Role role) {
		if (role == null) {
			throw HttpProblem.badRequest("Role must be user or admin");
		}
		AppUser u = users.findById(username).orElseThrow(() -> HttpProblem.notFound("No such user"));
		if (u.isHeimdall()) {
			throw HttpProblem.badRequest(username
					+ " signs in with Heimdall: its role comes from ERS_HEIMDALL_ADMINS / ERS_HEIMDALL_USERS");
		}
		if (role == Role.user && u.getRole() == Role.admin) {
			keepAnAdmin();
		}
		u.setRole(role);
	}

	@Transactional
	public synchronized void delete(String username) {
		AppUser u = users.findById(username).orElseThrow(() -> HttpProblem.notFound("No such user"));
		if (u.getRole() == Role.admin) {
			keepAnAdmin();
		}
		sessions.deleteByUsername(username);
		users.delete(u);
	}

	private void keepAnAdmin() {
		if (users.countByRole(Role.admin) <= 1) {
			throw new HttpProblem(HttpStatus.CONFLICT, "ERS needs at least one admin");
		}
	}

	private static User view(AppUser u, Instant now) {
		return new User(u.getUsername(), u.getRole(), u.getCreatedAt(), u.lockedAt(now), u.isHeimdall());
	}

	static void checkUsername(String username) {
		if (username == null || !USERNAME.matcher(username).matches()) {
			throw HttpProblem.badRequest("Username: 3-32 characters, lowercase letters, digits, '.', '_' or '-', starting with a letter");
		}
	}

	static void checkPassword(String password) {
		if (password == null || password.length() < 12 || !fits(password)) {
			throw HttpProblem.badRequest("Password: at least 12 characters and at most 72 bytes");
		}
	}

	// bcrypt reads only the first 72 bytes.
	private static boolean fits(String password) {
		return password.getBytes(StandardCharsets.UTF_8).length <= 72;
	}
}
