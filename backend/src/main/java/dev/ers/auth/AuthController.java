package dev.ers.auth;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import dev.ers.config.ErsProperties;
import dev.ers.web.HttpProblem;
import jakarta.servlet.http.HttpServletRequest;

/** Sign-in, sign-out and the signed-in user (/api/auth), and login management for admins (/api/users). */
@RestController
class AuthController {

	// Passwords arrive only as ciphertext from /api/auth/challenge (see LoginCrypto). The plain-text field names are
	// kept so a client still sending them gets a clear 400.
	record Credentials(String username, String credential, String password) {
	}

	/** {@code provider}: password, or heimdall (no password to change here). */
	record Me(String username, Role role, String provider) {
	}

	/** What the login page offers besides the password form. */
	record Options(boolean heimdall) {
	}

	record PasswordChange(String current, String next, String currentPassword, String newPassword) {
	}

	record NewUser(String username, String credential, Role role, String password) {
	}

	record NewPassword(String credential, String password) {
	}

	record NewRole(Role role) {
	}

	record DevAccount(String username, Role role, String password) {
	}

	private final UserStore users;
	private final SessionStore sessions;
	private final LoginCrypto crypto;
	private final ErsProperties.Auth config;
	private final HeimdallProperties heimdall;

	AuthController(UserStore users, SessionStore sessions, LoginCrypto crypto, ErsProperties props,
			HeimdallProperties heimdall) {
		this.users = users;
		this.sessions = sessions;
		this.crypto = crypto;
		this.config = props.auth();
		this.heimdall = heimdall;
	}

	@GetMapping("/api/auth/options")
	ResponseEntity<Options> options() {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Options(heimdall.enabled()));
	}

	/**
	 * Development only (ERS_DEV_LOGIN=true): the seeded admin and user with their passwords, for one-click sign-in,
	 * but only while each password still is that login's password. 404 when off.
	 */
	@GetMapping("/api/auth/dev-accounts")
	ResponseEntity<List<DevAccount>> devAccounts() {
		if (!config.devLogin()) {
			throw HttpProblem.notFound("Not found");
		}
		List<DevAccount> out = new ArrayList<>();
		if (users.matches(config.adminUsername(), config.adminPassword())) {
			out.add(new DevAccount(config.adminUsername(), users.role(config.adminUsername()).orElse(Role.admin), config.adminPassword()));
		}
		if (users.matches(config.userUsername(), config.userPassword())) {
			out.add(new DevAccount(config.userUsername(), users.role(config.userUsername()).orElse(Role.user), config.userPassword()));
		}
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(out);
	}

	/** Sets the XSRF-TOKEN cookie the UI echoes back in X-XSRF-TOKEN on every change. */
	@GetMapping("/api/auth/csrf")
	ResponseEntity<Void> csrf(CsrfToken token) {
		token.getToken();
		return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
	}

	/** RSA public key + single-use nonce; the browser encrypts nonce + "\n" + password with them. */
	@GetMapping("/api/auth/challenge")
	ResponseEntity<LoginCrypto.Challenge> challenge() {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(crypto.challenge());
	}

	@PostMapping("/api/auth/login")
	ResponseEntity<Me> login(@RequestBody Credentials credentials, HttpServletRequest request) {
		refusePlainText(credentials.password());
		String password = crypto.open(credentials.credential()).getFirst();
		var user = users.verify(credentials.username(), password)
			.orElseThrow(() -> new HttpProblem(HttpStatus.UNAUTHORIZED,
					"Wrong username or password, or the account is locked for a while after too many tries"));
		String token = sessions.create(user.username());
		return ResponseEntity.ok()
			.header(HttpHeaders.SET_COOKIE, cookie(token, sessions.maxAge(), request).toString())
			.cacheControl(CacheControl.noStore())
			.body(new Me(user.username(), user.role(), "password"));
	}

	@PostMapping("/api/auth/logout")
	ResponseEntity<Void> logout(HttpServletRequest request) {
		String token = SessionAuthenticationFilter.token(request);
		if (token != null) {
			sessions.delete(token);
		}
		return ResponseEntity.noContent()
			.header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO, request).toString())
			.build();
	}

	@GetMapping("/api/auth/me")
	ResponseEntity<Me> me(Authentication auth) {
		boolean admin = auth.getAuthorities().stream().anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore())
			.body(new Me(auth.getName(), admin ? Role.admin : Role.user,
					users.isHeimdall(auth.getName()) ? "heimdall" : "password"));
	}

	/** Changes your own password and signs you out on every other device. */
	@PostMapping("/api/auth/password")
	ResponseEntity<Void> changePassword(@RequestBody PasswordChange change, Authentication auth, HttpServletRequest request) {
		refusePlainText(change.currentPassword(), change.newPassword());
		if (users.isHeimdall(auth.getName())) {
			throw HttpProblem.badRequest("Your password is managed by Heimdall: change it there");
		}
		var passwords = crypto.open(change.current(), change.next());
		if (users.verify(auth.getName(), passwords.get(0)).isEmpty()) {
			throw HttpProblem.forbidden("Current password is wrong");
		}
		users.setPassword(auth.getName(), passwords.get(1));
		// setPassword signed the user out everywhere; this browser asked for the change, so give it a new session.
		String token = sessions.create(auth.getName());
		return ResponseEntity.noContent()
			.header(HttpHeaders.SET_COOKIE, cookie(token, sessions.maxAge(), request).toString())
			.build();
	}

	@GetMapping("/api/users")
	List<UserStore.User> list() {
		return users.list();
	}

	@PostMapping("/api/users")
	ResponseEntity<Void> create(@RequestBody NewUser user) {
		refusePlainText(user.password());
		users.create(user.username(), crypto.open(user.credential()).getFirst(), user.role());
		return ResponseEntity.status(HttpStatus.CREATED).build();
	}

	@PutMapping("/api/users/{username}/password")
	ResponseEntity<Void> resetPassword(@PathVariable String username, @RequestBody NewPassword body) {
		refusePlainText(body.password());
		users.setPassword(username, crypto.open(body.credential()).getFirst());
		return ResponseEntity.noContent().build();
	}

	@PutMapping("/api/users/{username}/role")
	ResponseEntity<Void> setRole(@PathVariable String username, @RequestBody NewRole body) {
		users.setRole(username, body.role());
		return ResponseEntity.noContent().build();
	}

	@DeleteMapping("/api/users/{username}")
	ResponseEntity<Void> delete(@PathVariable String username, Authentication auth) {
		if (username.equals(auth.getName())) {
			throw HttpProblem.conflict("You cannot delete your own login");
		}
		users.delete(username);
		return ResponseEntity.noContent().build();
	}

	private static void refusePlainText(String... fields) {
		for (String field : fields) {
			if (field != null) {
				throw HttpProblem.badRequest("Send passwords encrypted with /api/auth/challenge, never in plain text");
			}
		}
	}

	private ResponseCookie cookie(String value, Duration age, HttpServletRequest request) {
		return ResponseCookie.from(SessionAuthenticationFilter.COOKIE, value)
			.httpOnly(true)
			.secure(config.secureCookie() || request.isSecure())
			.sameSite("Strict")
			.path("/")
			.maxAge(age)
			.build();
	}
}
