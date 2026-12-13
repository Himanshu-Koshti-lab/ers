package dev.ers.registration;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.ers.catalog.CatalogService;
import dev.ers.catalog.FieldSpec;
import dev.ers.catalog.Fields;
import dev.ers.catalog.VersionStatus;
import dev.ers.web.Caller;
import dev.ers.web.HttpProblem;

/**
 * Registration requests and what follows: a user asks to produce or consume one version of an event with the fields
 * they want, an admin approves or rejects, the owner issues an access key for the application.
 *
 * Users see and act on their own registrations; admins see all of them.
 */
@Service
public class RegistrationService {

	private static final Pattern APP = Pattern.compile("[a-z][a-z0-9-]{2,39}");
	private static final Set<Status> OPEN = Set.of(Status.PENDING, Status.APPROVED);

	public record View(long id, String app, String event, String topic, int version, Direction direction,
			Delivery delivery, List<FieldSpec> fields, List<String> sensitive, String purpose, Status status, String requestedBy,
			Instant createdAt, String decidedBy, Instant decidedAt, String decisionNote, String keyPrefix,
			Instant keyIssuedAt, long delivered, long published, Instant lastUsedAt, String consumerGroup,
			VersionStatus versionStatus, int latestVersion) {
	}

	/** The key in clear text: returned once, when it is issued. ERS keeps only its SHA-256. */
	public record IssuedKey(long registrationId, String key, String keyPrefix, Instant issuedAt) {
	}

	/** An approved registration found by its key, with the shape it asked for. */
	public record Access(Registration registration, CatalogService.Resolved event, EventShape shape) {
	}

	private final RegistrationRepository registrations;
	private final CatalogService catalog;
	private final Fields fields;
	private final Clock clock;
	private final String groupPrefix;
	private final SecureRandom random = new SecureRandom();

	public RegistrationService(RegistrationRepository registrations, CatalogService catalog, Fields fields, Clock clock,
			dev.ers.config.ErsProperties props) {
		this.registrations = registrations;
		this.catalog = catalog;
		this.fields = fields;
		this.clock = clock;
		this.groupPrefix = props.consume().groupPrefix();
	}

	/** The consumer group of a registration. */
	public String group(Registration r) {
		return r.group(groupPrefix);
	}

	/**
	 * Every approved consumer registration that reads through ERS, with its shape: the consumers ERS keeps running. A
	 * DIRECT registration reads Kafka itself in its group, so ERS must not join that group.
	 */
	@Transactional(readOnly = true)
	public List<Access> approvedConsumers() {
		return registrations.findByStatusAndDirection(Status.APPROVED, Direction.CONSUMER).stream()
			.filter(r -> r.getDelivery() == Delivery.ERS)
			.map(this::access)
			.toList();
	}

	@Transactional
	public View request(Caller caller, String app, String event, Integer version, Direction direction,
			Delivery delivery, List<String> chosen, String purpose) {
		if (app == null || !APP.matcher(app).matches()) {
			throw HttpProblem.badRequest("Application: 3-40 characters, lowercase letters, digits and '-', starting with a letter");
		}
		if (direction == null) {
			throw HttpProblem.badRequest("Say whether the application is a PRODUCER or a CONSUMER");
		}
		if (version == null) {
			throw HttpProblem.badRequest("Pick a version of the event");
		}
		var resolved = catalog.resolve(event == null ? "" : event, version);
		if (resolved.version().getStatus() != VersionStatus.ACTIVE) {
			throw HttpProblem.badRequest(event + " v" + version + " is deprecated: request a newer version");
		}
		var names = new LinkedHashSet<>(chosen == null ? List.<String>of() : chosen);
		if (names.isEmpty()) {
			throw HttpProblem.badRequest("Pick at least one field");
		}
		for (String n : names) {
			if (resolved.field(n).isEmpty()) {
				throw HttpProblem.badRequest(event + " v" + version + " has no field " + n);
			}
		}
		if (direction == Direction.PRODUCER) {
			var missing = resolved.fields().stream().filter(FieldSpec::required).map(FieldSpec::name)
				.filter(n -> !names.contains(n)).toList();
			if (!missing.isEmpty()) {
				throw HttpProblem.badRequest("A producer must send every required field; add " + String.join(", ", missing));
			}
		}
		String why = purpose == null ? "" : purpose.strip();
		if (why.length() < 10 || why.length() > 500) {
			throw HttpProblem.badRequest("Purpose: say in 10-500 characters what the application does with the event");
		}
		long eventId = resolved.event().getId();
		if (registrations.existsByAppAndEventIdAndVersionAndDirectionAndStatusIn(app, eventId, version, direction, OPEN)) {
			throw HttpProblem.conflict(app + " already has an open " + direction.name().toLowerCase() + " registration for "
					+ event + " v" + version);
		}
		// Keep the version's field order, so every consumer of a version sees the same key order.
		var ordered = resolved.fields().stream().map(FieldSpec::name).filter(names::contains).toList();
		var r = registrations.save(new Registration(app, eventId, version, direction,
				delivery == null ? Delivery.ERS : delivery, fields.writeNames(ordered), why, caller.username(),
				clock.instant()));
		return view(r);
	}

	@Transactional(readOnly = true)
	public List<View> list(Caller caller) {
		var rows = caller.admin() ? registrations.findAllByOrderByIdDesc()
				: registrations.findByRequestedByOrderByIdDesc(caller.username());
		return rows.stream().map(this::view).toList();
	}

	@Transactional(readOnly = true)
	public View get(Caller caller, long id) {
		return view(visible(caller, id));
	}

	@Transactional(readOnly = true)
	public long pending(Caller caller) {
		if (caller.admin()) {
			return registrations.countByStatus(Status.PENDING);
		}
		return registrations.findByRequestedByOrderByIdDesc(caller.username()).stream()
			.filter(r -> r.getStatus() == Status.PENDING).count();
	}

	@Transactional
	public View approve(Caller admin, long id, String note) {
		var r = find(id);
		if (r.getStatus() != Status.PENDING) {
			throw HttpProblem.conflict("Only a pending request can be approved; this one is " + r.getStatus());
		}
		r.decide(Status.APPROVED, admin.username(), clean(note, false), clock.instant());
		return view(r);
	}

	@Transactional
	public View reject(Caller admin, long id, String note) {
		var r = find(id);
		if (r.getStatus() != Status.PENDING) {
			throw HttpProblem.conflict("Only a pending request can be rejected; this one is " + r.getStatus());
		}
		r.decide(Status.REJECTED, admin.username(), clean(note, true), clock.instant());
		return view(r);
	}

	/** Withdraws an approval: the key stops working at once. */
	@Transactional
	public View revoke(Caller admin, long id, String note) {
		var r = find(id);
		if (r.getStatus() != Status.APPROVED) {
			throw HttpProblem.conflict("Only an approved registration can be revoked; this one is " + r.getStatus());
		}
		r.decide(Status.REVOKED, admin.username(), clean(note, true), clock.instant());
		return view(r);
	}

	@Transactional
	public View cancel(Caller caller, long id) {
		var r = owned(caller, id);
		if (r.getStatus() != Status.PENDING) {
			throw HttpProblem.conflict("Only a pending request can be cancelled; this one is " + r.getStatus());
		}
		r.decide(Status.CANCELLED, caller.username(), "Cancelled by the requester", clock.instant());
		return view(r);
	}

	/** A new access key for an approved registration. An earlier key stops working. Only its owner may do this. */
	@Transactional
	public IssuedKey issueKey(Caller caller, long id) {
		var r = owned(caller, id);
		if (r.getStatus() != Status.APPROVED) {
			throw HttpProblem.conflict("A key can only be issued once the request is approved");
		}
		byte[] raw = new byte[32];
		random.nextBytes(raw);
		String key = "ers_" + Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
		String prefix = key.substring(0, 12);
		Instant now = clock.instant();
		r.issueKey(sha256(key), prefix, now);
		return new IssuedKey(r.getId(), key, prefix, now);
	}

	/** For previews: the registration (owner: approved only; admins: any, to see what they are approving). */
	@Transactional(readOnly = true)
	public Access forPreview(Caller caller, long id) {
		var r = visible(caller, id);
		if (!caller.admin() && r.getStatus() != Status.APPROVED) {
			throw HttpProblem.conflict("The preview opens once the request is approved");
		}
		return access(r);
	}

	/** For a test event from the UI: the owner's approved producer registration. */
	@Transactional(readOnly = true)
	public Access forTestPublish(Caller caller, long id) {
		var r = owned(caller, id);
		if (r.getStatus() != Status.APPROVED || r.getDirection() != Direction.PRODUCER) {
			throw HttpProblem.conflict("Test events are for approved producer registrations");
		}
		return access(r);
	}

	/** The approved registration this key belongs to, or empty. */
	@Transactional(readOnly = true)
	public Optional<Access> byKey(String key) {
		if (key == null || !key.startsWith("ers_") || key.length() > 100) {
			return Optional.empty();
		}
		return registrations.findByKeyHash(sha256(key)).filter(r -> r.getStatus() == Status.APPROVED).map(this::access);
	}

	@Transactional
	public void recordUse(long id, long delivered, long published) {
		registrations.findById(id).ifPresent(r -> r.used(delivered, published, clock.instant()));
	}

	@Transactional(readOnly = true)
	public List<Registration> all(Caller caller) {
		return caller.admin() ? registrations.findAllByOrderByIdDesc()
				: registrations.findByRequestedByOrderByIdDesc(caller.username());
	}

	@Transactional(readOnly = true)
	public List<View> views(List<Registration> rows) {
		return rows.stream().map(this::view).toList();
	}

	private Access access(Registration r) {
		var resolved = catalog.resolve(r.getEventId(), r.getVersion());
		return new Access(r, resolved, new EventShape(resolved.fields(), fields.readNames(r.getFields())));
	}

	private Registration find(long id) {
		return registrations.findById(id).orElseThrow(() -> HttpProblem.notFound("No registration " + id));
	}

	/** Users only see their own; admins see all. Someone else's is "not found", not "forbidden". */
	private Registration visible(Caller caller, long id) {
		var r = find(id);
		if (!caller.admin() && !r.getRequestedBy().equals(caller.username())) {
			throw HttpProblem.notFound("No registration " + id);
		}
		return r;
	}

	private Registration owned(Caller caller, long id) {
		var r = find(id);
		if (!r.getRequestedBy().equals(caller.username())) {
			throw caller.admin() ? HttpProblem.forbidden("Only " + r.getRequestedBy() + ", who raised it, can do this")
					: HttpProblem.notFound("No registration " + id);
		}
		return r;
	}

	private View view(Registration r) {
		var resolved = catalog.resolve(r.getEventId(), r.getVersion());
		var shape = new EventShape(resolved.fields(), fields.readNames(r.getFields()));
		var sensitive = new ArrayList<String>();
		shape.fields().stream().filter(FieldSpec::sensitive).forEach(f -> sensitive.add(f.name()));
		int latest = catalog.get(resolved.event().getName()).versions().getFirst().version();
		return new View(r.getId(), r.getApp(), resolved.event().getName(), resolved.event().getTopic(), r.getVersion(),
				r.getDirection(), r.getDelivery(), shape.fields(), sensitive, r.getPurpose(), r.getStatus(), r.getRequestedBy(),
				r.getCreatedAt(), r.getDecidedBy(), r.getDecidedAt(), r.getDecisionNote(), r.getKeyPrefix(),
				r.getKeyHash() == null ? null : r.getKeyIssuedAt(), r.getDelivered(), r.getPublished(), r.getLastUsedAt(),
				r.getDirection() == Direction.CONSUMER ? r.group(groupPrefix) : null, resolved.version().getStatus(), latest);
	}

	private static String clean(String note, boolean required) {
		String n = note == null ? "" : note.strip();
		if (required && n.isEmpty()) {
			throw HttpProblem.badRequest("Give a reason: the requester sees it");
		}
		if (n.length() > 500) {
			throw HttpProblem.badRequest("Note: at most 500 characters");
		}
		return n.isEmpty() ? null : n;
	}

	static String sha256(String value) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
