package dev.ers;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A browser stand-in for tests: keeps cookies, signs in with an encrypted password, sends the CSRF header. */
class ApiClient {

	record Res(int status, JsonNode body) {
	}

	private final String base;
	private final JsonMapper json;
	private final CookieManager cookies = new CookieManager();
	private final HttpClient http;

	ApiClient(int port, JsonMapper json) {
		this.base = "http://localhost:" + port;
		this.json = json;
		this.http = HttpClient.newBuilder().cookieHandler(cookies).build();
	}

	Res get(String path) throws Exception {
		return send(HttpRequest.newBuilder(URI.create(base + path)).GET());
	}

	Res post(String path, Object body) throws Exception {
		return change("POST", path, body);
	}

	Res patch(String path, Object body) throws Exception {
		return change("PATCH", path, body);
	}

	Res change(String method, String path, Object body) throws Exception {
		String csrf = csrf();
		var b = HttpRequest.newBuilder(URI.create(base + path))
			.header("X-XSRF-TOKEN", csrf)
			.header("Content-Type", "application/json")
			.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
					: HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
		return send(b);
	}

	/** Signs in the way the UI does: challenge, RSA-OAEP(nonce + "\n" + password), login. */
	Res login(String username, String password) throws Exception {
		var enc = encrypter();
		return post("/api/auth/login", java.util.Map.of("username", username, "credential", enc.apply(password)));
	}

	Res createUser(String username, String password, String role) throws Exception {
		var enc = encrypter();
		return post("/api/users", java.util.Map.of("username", username, "credential", enc.apply(password), "role", role));
	}

	Res changePassword(String current, String next) throws Exception {
		var enc = encrypter();
		return post("/api/auth/password", java.util.Map.of("current", enc.apply(current), "next", enc.apply(next)));
	}

	interface Encrypter {
		String apply(String password) throws Exception;
	}

	/** One challenge; every password encrypted with it carries the same single-use nonce. */
	private Encrypter encrypter() throws Exception {
		JsonNode c = get("/api/auth/challenge").body();
		var key = KeyFactory.getInstance("RSA")
			.generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(c.get("publicKey").asString())));
		String nonce = c.get("nonce").asString();
		return password -> {
			Cipher cipher = Cipher.getInstance("RSA/ECB/OAEPPadding");
			cipher.init(Cipher.ENCRYPT_MODE, key,
					new OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT));
			return Base64.getEncoder().encodeToString(cipher.doFinal((nonce + "\n" + password).getBytes(StandardCharsets.UTF_8)));
		};
	}

	private String csrf() throws Exception {
		var found = cookies.getCookieStore().getCookies().stream().filter(k -> k.getName().equals("XSRF-TOKEN")).findFirst();
		if (found.isEmpty()) {
			get("/api/auth/csrf");
			found = cookies.getCookieStore().getCookies().stream().filter(k -> k.getName().equals("XSRF-TOKEN")).findFirst();
		}
		return found.orElseThrow().getValue();
	}

	/** The client API: no cookies, no CSRF, the access key in the Authorization header. */
	Res withKey(String method, String path, String key, Object body) throws Exception {
		var b = HttpRequest.newBuilder(URI.create(base + path))
			.header("Content-Type", "application/json")
			.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
					: HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
		if (key != null) {
			b.header("Authorization", "Bearer " + key);
		}
		var res = HttpClient.newHttpClient().send(b.build(), HttpResponse.BodyHandlers.ofString());
		return new Res(res.statusCode(), res.body().isBlank() ? null : json.readTree(res.body()));
	}

	String text(String path) throws Exception {
		return http.send(HttpRequest.newBuilder(URI.create(base + path)).GET().build(), HttpResponse.BodyHandlers.ofString())
			.body();
	}

	private Res send(HttpRequest.Builder b) throws Exception {
		var res = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
		JsonNode body = res.body().isBlank() ? null : json.readTree(res.body());
		return new Res(res.statusCode(), body);
	}
}
