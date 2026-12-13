package dev.ers.registration;

import java.util.List;
import java.util.Map;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import dev.ers.kafka.EventGateway;
import dev.ers.kafka.EventRecord;
import dev.ers.web.Caller;
import dev.ers.web.HttpProblem;
import tools.jackson.databind.JsonNode;

/** Registration requests in the UI. Admin-only paths (approve, reject, revoke) are in SecurityConfig. */
@RestController
class RegistrationController {

	record NewRequest(String app, String event, Integer version, Direction direction, Delivery delivery, List<String> fields,
			String purpose) {
	}

	record Decision(String note) {
	}

	record Preview(List<EventRecord> records, JsonNode example) {
	}

	private final RegistrationService registrations;
	private final EventGateway gateway;
	private final LiveConsumers live;
	private final GroupLag lag;

	RegistrationController(RegistrationService registrations, EventGateway gateway, LiveConsumers live, GroupLag lag) {
		this.registrations = registrations;
		this.gateway = gateway;
		this.live = live;
		this.lag = lag;
	}

	@GetMapping("/api/registrations")
	List<RegistrationService.View> list(Authentication auth) {
		return registrations.list(Caller.of(auth));
	}

	@GetMapping("/api/registrations/{id}")
	RegistrationService.View get(@PathVariable long id, Authentication auth) {
		return registrations.get(Caller.of(auth), id);
	}

	@PostMapping("/api/registrations")
	@ResponseStatus(HttpStatus.CREATED)
	RegistrationService.View request(@RequestBody NewRequest body, Authentication auth) {
		return registrations.request(Caller.of(auth), body.app(), body.event(), body.version(), body.direction(), body.delivery(),
				body.fields(), body.purpose());
	}

	@PostMapping("/api/registrations/{id}/approve")
	RegistrationService.View approve(@PathVariable long id, @RequestBody(required = false) Decision body,
			Authentication auth) {
		var view = registrations.approve(Caller.of(auth), id, body == null ? null : body.note());
		live.reconcile();
		return view;
	}

	@PostMapping("/api/registrations/{id}/reject")
	RegistrationService.View reject(@PathVariable long id, @RequestBody(required = false) Decision body,
			Authentication auth) {
		return registrations.reject(Caller.of(auth), id, body == null ? null : body.note());
	}

	@PostMapping("/api/registrations/{id}/revoke")
	RegistrationService.View revoke(@PathVariable long id, @RequestBody(required = false) Decision body,
			Authentication auth) {
		var view = registrations.revoke(Caller.of(auth), id, body == null ? null : body.note());
		live.reconcile();
		return view;
	}

	@PostMapping("/api/registrations/{id}/cancel")
	RegistrationService.View cancel(@PathVariable long id, Authentication auth) {
		return registrations.cancel(Caller.of(auth), id);
	}

	/** The registration's live consumer (approved consumer registrations): its group member, partitions, buffer. */
	@GetMapping("/api/registrations/{id}/consumer")
	ResponseEntity<LiveConsumers.Status> consumer(@PathVariable long id, Authentication auth) {
		registrations.get(Caller.of(auth), id);
		return live.status(id).map(ResponseEntity::ok).orElse(ResponseEntity.noContent().build());
	}

	/**
	 * A consumer registration's group as Kafka sees it: state, members, committed offsets and lag. For DIRECT consumers
	 * this is the only view ERS has of their progress.
	 */
	@GetMapping("/api/registrations/{id}/group")
	ResponseEntity<GroupLag.Status> group(@PathVariable long id, Authentication auth) {
		var v = registrations.get(Caller.of(auth), id);
		if (v.consumerGroup() == null || v.status() != Status.APPROVED) {
			return ResponseEntity.noContent().build();
		}
		return ResponseEntity.ok(lag.of(v.consumerGroup(), v.topic()));
	}

	/** The key is in this response only: never cached, never shown again. */
	@PostMapping("/api/registrations/{id}/key")
	ResponseEntity<RegistrationService.IssuedKey> issueKey(@PathVariable long id, Authentication auth) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(registrations.issueKey(Caller.of(auth), id));
	}

	/**
	 * The latest events of the topic in the registration's shape, read without moving its consumer group. For a
	 * consumer: exactly what its application will get. Also an example event for producers.
	 */
	@GetMapping("/api/registrations/{id}/preview")
	Preview preview(@PathVariable long id, @RequestParam(defaultValue = "10") int limit, Authentication auth) {
		var access = registrations.forPreview(Caller.of(auth), id);
		var shape = access.shape();
		List<EventRecord> records = access.registration().getDirection() == Direction.CONSUMER
				? gateway.preview(access.event().event().getTopic(), limit, shape.projector()) : List.of();
		return new Preview(records, shape.example());
	}

	/** Publishes one event as the registration's producer (the same checks as the API). */
	@PostMapping("/api/registrations/{id}/test-event")
	Map<String, Object> testEvent(@PathVariable long id, @RequestBody JsonNode event, Authentication auth) {
		var access = registrations.forTestPublish(Caller.of(auth), id);
		var problems = access.shape().check(event);
		if (!problems.isEmpty()) {
			throw HttpProblem.badRequest(String.join("; ", problems));
		}
		var r = access.registration();
		var at = gateway.publish(access.event().event().getTopic(), null, access.event().event().getName(),
				r.getVersion(), r.getApp(), event);
		registrations.recordUse(r.getId(), 0, 1);
		return Map.of("topic", at.topic(), "partition", at.partition(), "offset", at.offset());
	}

}
