package dev.ers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.util.List;
import java.util.Map;

import org.apache.kafka.clients.admin.Admin;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The whole flow against a real Kafka and PostgreSQL (both in Docker): request → approve → key → produce → consume
 * only the registered fields → revoke → report.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class ErsIntegrationTest {

	@Container
	static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.2.0");

	@Container
	static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

	static final String ADMIN_PASSWORD = "admin-test-password";
	static final String USER_PASSWORD = "user-test-password";

	@DynamicPropertySource
	static void props(DynamicPropertyRegistry r) {
		r.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
		r.add("spring.datasource.url", POSTGRES::getJdbcUrl);
		r.add("spring.datasource.username", POSTGRES::getUsername);
		r.add("spring.datasource.password", POSTGRES::getPassword);
		r.add("ers.auth.admin-password", () -> ADMIN_PASSWORD);
		r.add("ers.auth.user-password", () -> USER_PASSWORD);
	}

	@LocalServerPort
	int port;

	@Autowired
	JsonMapper json;

	@Autowired
	KafkaTemplate<String, String> kafka;

	@Autowired
	Admin kafkaAdmin;

	/** Client ids of the members of a consumer group, as Kafka tools (Hawkeye) show them. */
	private List<String> members(String group) throws Exception {
		var d = kafkaAdmin.describeConsumerGroups(List.of(group)).all().get().get(group);
		return d.members().stream().map(m -> m.clientId()).toList();
	}

	@Test
	void requestApproveProduceConsumeRevoke() throws Exception {
		var admin = new ApiClient(port, json);
		var user = new ApiClient(port, json);
		assertThat(admin.login("admin", ADMIN_PASSWORD).status()).isEqualTo(200);
		assertThat(user.login("user", USER_PASSWORD).status()).isEqualTo(200);

		// The seeded catalogue: card-swipe with two versions, newest first.
		JsonNode swipe = user.get("/api/events/card-swipe").body();
		assertThat(swipe.get("versions").size()).isEqualTo(2);
		assertThat(swipe.get("versions").get(0).get("changes").get("added").toString()).contains("holderName");

		// A user may not change the catalogue.
		assertThat(user.post("/api/events", Map.of("name", "x-event", "topic", "x", "description", "d",
				"fields", List.of(Map.of("name", "a", "type", "STRING")))).status()).isEqualTo(403);

		// Consumer: only card number and holder name of v2.
		var consumer = user.post("/api/registrations", Map.of("app", "fraud-service", "event", "card-swipe", "version", 2,
				"direction", "CONSUMER", "fields", List.of("holderName", "cardNumber"),
				"purpose", "Fraud scoring needs the card and its holder"));
		assertThat(consumer.status()).as(String.valueOf(consumer.body())).isEqualTo(201);
		long consumerId = consumer.body().get("id").asLong();
		assertThat(consumer.body().get("status").asString()).isEqualTo("PENDING");
		assertThat(consumer.body().get("sensitive").size()).isEqualTo(2);

		// The same request again is refused while the first is open.
		assertThat(user.post("/api/registrations", Map.of("app", "fraud-service", "event", "card-swipe", "version", 2,
				"direction", "CONSUMER", "fields", List.of("cardNumber"), "purpose", "Fraud scoring again")).status())
			.isEqualTo(409);

		// Producer must send every required field.
		assertThat(user.post("/api/registrations", Map.of("app", "pos-gateway", "event", "card-swipe", "version", 2,
				"direction", "PRODUCER", "fields", List.of("cardNumber"), "purpose", "Terminals publish swipes")).status())
			.isEqualTo(400);
		var producer = user.post("/api/registrations", Map.of("app", "pos-gateway", "event", "card-swipe", "version", 2,
				"direction", "PRODUCER", "fields", List.of("eventId", "cardNumber", "amount", "currency", "merchant",
						"holderName"),
				"purpose", "Terminals publish swipes"));
		assertThat(producer.status()).isEqualTo(201);
		long producerId = producer.body().get("id").asLong();

		// No key before approval; users cannot approve.
		assertThat(user.post("/api/registrations/" + consumerId + "/key", null).status()).isEqualTo(409);
		assertThat(user.post("/api/registrations/" + consumerId + "/approve", null).status()).isEqualTo(403);
		assertThat(admin.post("/api/registrations/" + consumerId + "/approve", Map.of("note", "ok")).status()).isEqualTo(200);
		assertThat(admin.post("/api/registrations/" + producerId + "/approve", null).status()).isEqualTo(200);

		// Approved: a live consumer joins the registration's group, before the application ever calls.
		String group = "ers.fraud-service." + consumerId;
		await().atMost(java.time.Duration.ofSeconds(30)).untilAsserted(() -> assertThat(members(group)).containsExactly("ers-fraud-service-" + consumerId));
		assertThat(user.get("/api/registrations/" + consumerId + "/consumer").body().get("group").asString()).isEqualTo(group);

		String consumerKey = user.post("/api/registrations/" + consumerId + "/key", null).body().get("key").asString();
		String producerKey = user.post("/api/registrations/" + producerId + "/key", null).body().get("key").asString();
		assertThat(consumerKey).startsWith("ers_");

		// Producer: a field outside its registration, and a wrong type, are refused.
		Map<String, Object> event = new java.util.LinkedHashMap<>(Map.of("eventId", "e-1", "cardNumber", "4111111111111111",
				"amount", 99.5, "currency", "INR", "merchant", "Cafe Mocha", "holderName", "Asha Verma"));
		var extra = new java.util.HashMap<>(event);
		extra.put("terminalId", "T-1");
		assertThat(user.withKey("POST", "/api/v1/events", producerKey, extra).status()).isEqualTo(400);
		var badType = new java.util.HashMap<>(event);
		badType.put("amount", "lots");
		assertThat(user.withKey("POST", "/api/v1/events", producerKey, badType).status()).isEqualTo(400);
		assertThat(user.withKey("POST", "/api/v1/events", producerKey, event).status()).isEqualTo(200);
		// And a v1-style event written straight to the topic (as EDS's generator does).
		kafka.send("card-swipes", "k", """
				{"eventId":"e-2","cardNumber":"5500000000000004","amount":10,"currency":"INR","merchant":"Book Nook"}""").get();

		// Consumer: both events, only the two fields; holderName null where the event had none.
		var batch = user.withKey("GET", "/api/v1/events?max=10&waitMs=8000", consumerKey, null);
		assertThat(batch.status()).as(String.valueOf(batch.body())).isEqualTo(200);
		var records = batch.body().get("records");
		int got = records.size();
		if (got < 2) {
			got += user.withKey("GET", "/api/v1/events?max=10&waitMs=8000", consumerKey, null).body().get("count").asInt();
		}
		assertThat(got).isEqualTo(2);
		JsonNode first = records.get(0).get("data");
		assertThat(first.propertyNames()).containsExactly("cardNumber", "holderName");
		// Committed: nothing new on the next call.
		assertThat(user.withKey("GET", "/api/v1/events?waitMs=500", consumerKey, null).body().get("count").asInt()).isZero();

		// Keys are tied to their direction.
		assertThat(user.withKey("POST", "/api/v1/events", consumerKey, event).status()).isEqualTo(403);
		assertThat(user.withKey("GET", "/api/v1/events", producerKey, null).status()).isEqualTo(403);
		assertThat(user.withKey("GET", "/api/v1/events", null, null).status()).isEqualTo(401);

		// Revoked: the key stops working.
		assertThat(admin.post("/api/registrations/" + consumerId + "/revoke", Map.of()).status()).isEqualTo(400);
		assertThat(admin.post("/api/registrations/" + consumerId + "/revoke", Map.of("note", "no longer needed")).status())
			.isEqualTo(200);
		assertThat(user.withKey("GET", "/api/v1/events", consumerKey, null).status()).isEqualTo(401);
		// ...and its consumer leaves the group.
		await().atMost(java.time.Duration.ofSeconds(30)).untilAsserted(() -> assertThat(members(group)).isEmpty());

		// Report: the user sees their own three requests (one refused at 400 never existed).
		JsonNode report = user.get("/api/reports/summary?days=7").body();
		assertThat(report.get("total").asInt()).isEqualTo(2);
		assertThat(report.get("byStatus").get("APPROVED").asInt()).isEqualTo(1);
		assertThat(report.get("byStatus").get("REVOKED").asInt()).isEqualTo(1);
		assertThat(report.get("published").asInt()).isEqualTo(1);
		assertThat(report.get("delivered").asInt()).isEqualTo(2);
		assertThat(user.text("/api/reports/requests.csv")).contains("fraud-service").contains("pos-gateway");

		// Another user's registration is invisible.
		assertThat(admin.createUser("other", "other-test-password", "user").status()).isEqualTo(201);
		var other = new ApiClient(port, json);
		other.login("other", "other-test-password");
		assertThat(other.get("/api/registrations/" + producerId).status()).isEqualTo(404);
		assertThat(other.get("/api/registrations").body().size()).isZero();
	}
}
