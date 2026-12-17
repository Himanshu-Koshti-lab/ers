package dev.ers.auth;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;

import dev.ers.config.ErsProperties;
import dev.ers.config.ErsProperties;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Who may call what.
 * <ul>
 * <li>The UI's files, sign-in endpoints and health probes are public.</li>
 * <li>/api/v1/** is the API applications call. It is not signed in: each call carries the access key of an approved
 * registration (ClientApiController checks it). No cookies, so no CSRF there.</li>
 * <li>Any signed-in user may read the catalogue, raise registration requests and use their own (the service checks
 * ownership). Deciding on requests, changing the catalogue and managing logins need an admin.</li>
 * </ul>
 * Sessions live in the database (see SessionStore), so Spring's HTTP session is not used. CSRF uses the
 * double-submit cookie (XSRF-TOKEN cookie, X-XSRF-TOKEN header), as in PGaas and EDS.
 */
@Configuration
public class SecurityConfig {

	@Bean
	SecurityFilterChain api(HttpSecurity http, SessionStore sessions, UserStore users, HeimdallProperties heimdall,
			ErsProperties props) throws Exception {
		http.sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.csrf(c -> c.spa().ignoringRequestMatchers("/api/v1/**"))
			.formLogin(AbstractHttpConfigurer::disable)
			.httpBasic(AbstractHttpConfigurer::disable)
			.logout(AbstractHttpConfigurer::disable)
			.requestCache(AbstractHttpConfigurer::disable)
			.exceptionHandling(e -> e
				.authenticationEntryPoint((req, res, ex) -> json(res, HttpServletResponse.SC_UNAUTHORIZED, "Sign in first"))
				.accessDeniedHandler((req, res, ex) -> json(res, HttpServletResponse.SC_FORBIDDEN,
						req.getUserPrincipal() != null ? "Only admins can do this"
								: "Forbidden (sign in again if the page was open for a long time)")))
			.addFilterBefore(new SessionAuthenticationFilter(sessions), AnonymousAuthenticationFilter.class)
			.authorizeHttpRequests(a -> a
				.requestMatchers("/api/auth/csrf", "/api/auth/challenge", "/api/auth/login", "/api/auth/logout",
						"/api/auth/dev-accounts", "/api/auth/options")
				.permitAll()
				.requestMatchers("/actuator/health", "/actuator/health/**")
				.permitAll()
				// Applications: authorised by their access key, not by a session.
				.requestMatchers("/api/v1/**")
				.permitAll()
				.requestMatchers("/actuator/**", "/api/users", "/api/users/**")
				.hasRole("ADMIN")
				// Decisions on requests and catalogue changes.
				.requestMatchers(HttpMethod.POST, "/api/registrations/*/approve", "/api/registrations/*/reject",
						"/api/registrations/*/revoke")
				.hasRole("ADMIN")
				.requestMatchers(HttpMethod.POST, "/api/events", "/api/events/**")
				.hasRole("ADMIN")
				.requestMatchers(HttpMethod.PATCH, "/api/events/**")
				.hasRole("ADMIN")
				// Everything else (reading, own requests, own keys, own password): any signed-in user.
				.requestMatchers("/api/**")
				.authenticated()
				.anyRequest()
				.permitAll());
		if (heimdall.enabled()) {
			// "Sign in with Heimdall": GET /oauth2/authorization/heimdall starts it, Heimdall comes back to
			// /login/oauth2/code/heimdall; the user lands on / with an ERS session, or on /?signin=... when it did not work.
			http.oauth2Login(o -> o.loginPage("/")
				.clientRegistrationRepository(HeimdallSignIn.registrations(heimdall))
				.userInfoEndpoint(u -> u.oidcUserService(HeimdallSignIn.users(heimdall)))
				.successHandler(HeimdallSignIn.success(heimdall, users, sessions, props))
				.failureHandler(HeimdallSignIn.failure(users)));
		}
		return http.build();
	}

	/** Only so Spring Boot does not create its default in-memory user; sign-in goes through /api/auth/login. */
	@Bean
	UserDetailsService noUserDetails() {
		return username -> {
			throw new UsernameNotFoundException("Use /api/auth/login");
		};
	}

	private static void json(HttpServletResponse res, int status, String message) throws java.io.IOException {
		res.setStatus(status);
		res.setContentType(MediaType.APPLICATION_JSON_VALUE);
		res.getWriter().write("{\"message\":\"" + message.replace("\"", "'") + "\"}");
	}
}
