package dev.ers.auth;

import java.io.IOException;
import java.util.List;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** Turns the session cookie into the signed-in user for API and actuator requests. */
class SessionAuthenticationFilter extends OncePerRequestFilter {

	static final String COOKIE = "ERS_SESSION";

	private final SessionStore sessions;

	SessionAuthenticationFilter(SessionStore sessions) {
		this.sessions = sessions;
	}

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		String path = request.getRequestURI().substring(request.getContextPath().length());
		return !path.startsWith("/api/") && !path.startsWith("/actuator/");
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		String token = token(request);
		if (token != null) {
			sessions.lookup(token).ifPresent(p -> {
				var auth = UsernamePasswordAuthenticationToken.authenticated(p.username(), null,
						List.of(new SimpleGrantedAuthority("ROLE_" + p.role().name().toUpperCase())));
				var context = SecurityContextHolder.createEmptyContext();
				context.setAuthentication(auth);
				SecurityContextHolder.setContext(context);
			});
		}
		chain.doFilter(request, response);
	}

	static String token(HttpServletRequest request) {
		if (request.getCookies() == null) {
			return null;
		}
		for (Cookie c : request.getCookies()) {
			if (COOKIE.equals(c.getName()) && c.getValue() != null && !c.getValue().isBlank()) {
				return c.getValue();
			}
		}
		return null;
	}
}
