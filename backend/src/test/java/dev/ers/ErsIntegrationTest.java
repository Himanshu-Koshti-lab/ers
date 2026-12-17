package dev.ers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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

import dev.ers.auth.Role;
import dev.ers.auth.UserStore;
import dev.ers.web.HttpProblem;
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

	@Autowired
	UserStore users;

	@Test
	void heimdallAccountsGetALoginWithoutAPassword() {
		String name = users.heimdallSignIn("sub-rhea", "Rhea.Winter@admin.com", "rhea", Role.admin);
		assertThat(name).isEqualTo("rhea.winter@admin.com");
		assertThat(users.isHeimdall(name)).isTrue();
		assertThat(users.verify(name, "!")).isEmpty(); // no password matches, not even the marker
		assertThatThrownBy(() -> users.setPassword(name, "a-long-enough-password")).isInstanceOf(HttpProblem.class);
		// The role follows the lists at every sign-in; the name stays.
		assertThat(users.heimdallSignIn("sub-rhea", "other@admin.com", null, Role.user)).isEqualTo(name);
		assertThat(users.role(name)).contains(Role.user);
		// A password login keeps its name.
		assertThatThrownBy(() -> users.heimdallSignIn("sub-x", "admin", null, Role.user)).isInstanceOf(HttpProblem.class);
		users.forgetHeimdall("sub-rhea");
		assertThat(users.exists(name)).isFalse();
	}

	/** Client ids of the members of a consumer group, as Kafka tools (Hawkeye) show them. */
	private List<String> members(String group) throws Exception {
		try {
			var d = kafkaAdmin.describeConsumerGroups(List.of(group)).all().get().get(group);
			return d.members().stream().map(m -> m.clientId()).toList();
		}
		catch (java.util.concurrent.ExecutionException e) {
			// Kafka 4 answers "not found" for a group that has no members and no offsets.
			if (e.getCause() instanceof org.apache.kafka.common.errors.GroupIdNotFoundException) {
				return List.of();
			}
			throw e;
		}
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

	/**
	 * DIRECT delivery: ERS approves and hands out where to read or write Kafka, but never joins the group or passes the
	 * events through its API. Progress comes from Kafka's own offsets.
	 */
	@Test
	void directDelivery() throws Exception {
		var admin = new ApiClient(port, json);
		assertThat(admin.login("admin", ADMIN_PASSWORD).status()).isEqualTo(200);
		assertThat(admin.createUser("streamer", "streamer-test-password", "user").status()).isEqualTo(201);
		var user = new ApiClient(port, json);
		assertThat(user.login("streamer", "streamer-test-password").status()).isEqualTo(200);

		// The seeded card-swipe-approved event, on its own topic.
		assertThat(user.get("/api/events/card-swipe-approved").body().get("topic").asString())
			.isEqualTo("card-swipes-approved");

		var producer = user.post("/api/registrations", Map.of("app", "eds", "event", "card-swipe-approved", "version", 1,
				"direction", "PRODUCER", "delivery", "DIRECT",
				"fields", List.of("swipeId", "eventId", "cardLast4", "amount", "currency", "merchant", "swipedAt",
						"approvedAt"),
				"purpose", "EDS publishes every swipe it approves"));
		assertThat(producer.status()).as(String.valueOf(producer.body())).isEqualTo(201);
		assertThat(producer.body().get("delivery").asString()).isEqualTo("DIRECT");
		long producerId = producer.body().get("id").asLong();
		var consumer = user.post("/api/registrations", Map.of("app", "falcon-application", "event", "card-swipe-approved",
				"version", 1, "direction", "CONSUMER", "delivery", "DIRECT",
				"fields", List.of("swipeId", "cardLast4", "amount", "currency", "merchant"),
				"purpose", "Falcon stores approved swipes for its dashboard"));
		assertThat(consumer.status()).isEqualTo(201);
		long consumerId = consumer.body().get("id").asLong();
		String group = "ers.falcon-application." + consumerId;

		assertThat(admin.post("/api/registrations/" + producerId + "/approve", null).status()).isEqualTo(200);
		assertThat(admin.post("/api/registrations/" + consumerId + "/approve", null).status()).isEqualTo(200);
		String producerKey = user.post("/api/registrations/" + producerId + "/key", null).body().get("key").asString();
		String consumerKey = user.post("/api/registrations/" + consumerId + "/key", null).body().get("key").asString();

		// What each key may do, and where.
		JsonNode p = user.withKey("GET", "/api/v1/registration", producerKey, null).body();
		assertThat(p.get("delivery").asString()).isEqualTo("DIRECT");
		assertThat(p.get("status").asString()).isEqualTo("APPROVED");
		assertThat(p.get("topic").asString()).isEqualTo("card-swipes-approved");
		assertThat(p.get("bootstrapServers").asString()).isEqualTo(KAFKA.getBootstrapServers());
		assertThat(p.get("headers").get("ers-producer").asString()).isEqualTo("eds");
		assertThat(p.get("headers").get("ers-event").asString()).isEqualTo("card-swipe-approved");
		assertThat(p.get("headers").get("ers-version").asString()).isEqualTo("1");
		assertThat(p.get("consumerGroup").isNull()).isTrue();
		JsonNode c = user.withKey("GET", "/api/v1/registration", consumerKey, null).body();
		assertThat(c.get("consumerGroup").asString()).isEqualTo(group);
		assertThat(c.get("fields").size()).isEqualTo(5);
		assertThat(user.get("/api/registrations/" + consumerId).body().get("lastUsedAt").isNull()).isFalse();

		// The events never pass through ERS's API.
		assertThat(user.withKey("GET", "/api/v1/events?waitMs=0", consumerKey, null).status()).isEqualTo(409);
		assertThat(user.withKey("POST", "/api/v1/events", producerKey, Map.of("swipeId", "1")).status()).isEqualTo(409);

		// ERS keeps out of the group: the application is its only member.
		Thread.sleep(2000);
		assertThat(members(group)).isEmpty();

		// Lag from Kafka: three records, the group committed two.
		for (int i = 0; i < 3; i++) {
			kafka.send("card-swipes-approved", 0, "k" + i, "{\"swipeId\":\"" + i + "\"}").get();
		}
		JsonNode before = user.get("/api/registrations/" + consumerId + "/group").body();
		assertThat(before.get("end").asLong()).isEqualTo(3);
		assertThat(before.get("lag").asLong()).isEqualTo(3);
		kafkaAdmin.alterConsumerGroupOffsets(group, Map.of(new org.apache.kafka.common.TopicPartition(
				"card-swipes-approved", 0), new org.apache.kafka.clients.consumer.OffsetAndMetadata(2))).all().get();
		JsonNode after = user.get("/api/registrations/" + consumerId + "/group").body();
		assertThat(after.get("committed").asLong()).isEqualTo(2);
		assertThat(after.get("lag").asLong()).isEqualTo(1);
		assertThat(after.get("members").asInt()).isZero();

		// Revoked: the application's next check gets 401 and must stop.
		assertThat(admin.post("/api/registrations/" + consumerId + "/revoke", Map.of("note", "test over")).status())
			.isEqualTo(200);
		assertThat(user.withKey("GET", "/api/v1/registration", consumerKey, null).status()).isEqualTo(401);
	}
}
