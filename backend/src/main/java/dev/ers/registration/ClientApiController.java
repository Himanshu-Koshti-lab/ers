package dev.ers.registration;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import dev.ers.catalog.FieldSpec;
import dev.ers.kafka.EventGateway;
import dev.ers.kafka.Topics;
import dev.ers.kafka.Headers;
import dev.ers.kafka.EventRecord;
import dev.ers.web.HttpProblem;
import tools.jackson.databind.JsonNode;

/**
 * The API applications call, with the access key of an approved registration:
 *
 * <pre>
 * Authorization: Bearer ers_…
 *
 * GET  /api/v1/registration          what this key may do; for a DIRECT registration also where to read or write
 *                                    Kafka (bootstrap servers, topic, consumer group, headers to set)
 * GET  /api/v1/events?max=50&waitMs=2000   consumers: the next events, only the fields they registered for
 * POST /api/v1/events                producers: one event (JSON object); X-Event-Key sets the Kafka key
 * </pre>
 *
 * A revoked registration's key stops working at once; a key that was replaced stops too.
 */
@RestController
class ClientApiController {

	/**
	 * What a key may do. A DIRECT registration uses Kafka itself: consumers read topic in consumerGroup and keep only
	 * fields; producers write topic with the headers below. Applications read this at start-up and again every minute
	 * or so: a 401 means the registration was revoked or the key replaced, and they must stop.
	 */
	record Me(long registration, String app, String event, String topic, int version, Direction direction,
			Delivery delivery, Status status, List<FieldSpec> fields, String bootstrapServers, String consumerGroup,
			Map<String, String> headers) {
	}

	record Batch(String event, int version, int count, List<EventRecord> records) {
	}

	private final RegistrationService registrations;
	private final EventGateway gateway;
	private final LiveConsumers live;
	private final Topics topics;

	ClientApiController(RegistrationService registrations, EventGateway gateway, LiveConsumers live, Topics topics) {
		this.registrations = registrations;
		this.gateway = gateway;
		this.live = live;
		this.topics = topics;
	}

	@GetMapping("/api/v1/registration")
	Me me(@RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
		var a = access(authorization);
		var r = a.registration();
		boolean direct = r.getDelivery() == Delivery.DIRECT;
		if (direct) {
			// A DIRECT application checks in here every minute or so: the UI shows when it last did.
			registrations.recordUse(r.getId(), 0, 0);
		}
		String group = direct && r.getDirection() == Direction.CONSUMER ? registrations.group(r) : null;
		Map<String, String> headers = direct && r.getDirection() == Direction.PRODUCER
				? Map.of(Headers.EVENT, a.event().event().getName(), Headers.VERSION, String.valueOf(r.getVersion()),
						Headers.PRODUCER, r.getApp())
				: Map.of();
		return new Me(r.getId(), r.getApp(), a.event().event().getName(), a.event().event().getTopic(), r.getVersion(),
				r.getDirection(), r.getDelivery(), r.getStatus(), a.shape().fields(),
				direct ? topics.bootstrapServers() : null, group, headers);
	}

	@GetMapping("/api/v1/events")
	Batch consume(@RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization,
			@RequestParam(defaultValue = "50") int max, @RequestParam(defaultValue = "1000") long waitMs) {
		var a = access(authorization);
		var r = a.registration();
		if (r.getDirection() != Direction.CONSUMER) {
			throw HttpProblem.forbidden("This key belongs to a producer registration: it may only POST events");
		}
		direct(r);
		var records = live.take(a, max, Duration.ofMillis(Math.max(0, waitMs)));
		if (!records.isEmpty()) {
			registrations.recordUse(r.getId(), records.size(), 0);
		}
		return new Batch(a.event().event().getName(), r.getVersion(), records.size(), records);
	}

	@PostMapping("/api/v1/events")
	Map<String, Object> publish(@RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization,
			@RequestHeader(name = "X-Event-Key", required = false) String key, @RequestBody JsonNode event) {
		var a = access(authorization);
		var r = a.registration();
		if (r.getDirection() != Direction.PRODUCER) {
			throw HttpProblem.forbidden("This key belongs to a consumer registration: it may only GET events");
		}
		direct(r);
		var problems = a.shape().check(event);
		if (!problems.isEmpty()) {
			throw HttpProblem.badRequest(String.join("; ", problems));
		}
		if (key != null && key.length() > 200) {
			throw HttpProblem.badRequest("X-Event-Key: at most 200 characters");
		}
		var at = gateway.publish(a.event().event().getTopic(), key, a.event().event().getName(), r.getVersion(),
				r.getApp(), event);
		registrations.recordUse(r.getId(), 0, 1);
		return Map.of("topic", at.topic(), "partition", at.partition(), "offset", at.offset(), "version", r.getVersion());
	}

	/** A DIRECT registration moves its events through Kafka itself, never through this API. */
	private static void direct(Registration r) {
		if (r.getDelivery() == Delivery.DIRECT) {
			throw HttpProblem.conflict("This registration uses Kafka directly: read GET /api/v1/registration for the "
					+ "topic" + (r.getDirection() == Direction.CONSUMER ? " and consumer group" : " and headers"));
		}
	}

	private RegistrationService.Access access(String authorization) {
		String key = authorization != null && authorization.startsWith("Bearer ") ? authorization.substring(7).strip()
				: null;
		if (key == null) {
			throw HttpProblem.unauthorized("Send the registration's access key: Authorization: Bearer ers_…");
		}
		return registrations.byKey(key)
			.orElseThrow(() -> HttpProblem.unauthorized("Unknown, replaced or revoked access key"));
	}
}
