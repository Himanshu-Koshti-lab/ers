package dev.ers.web;

import org.springframework.security.core.Authentication;

/** The signed-in user making a UI request: their name, and whether they are an admin. */
public record Caller(String username, boolean admin) {

	public static Caller of(Authentication auth) {
		boolean admin = auth.getAuthorities().stream().anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
		return new Caller(auth.getName(), admin);
	}
}
