package dev.ers.catalog;

import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.ers.kafka.Topics;
import dev.ers.web.HttpProblem;

/** The event catalogue: events, their topics and their versions. Changes are for admins (see SecurityConfig). */
@Service
public class CatalogService {

	private static final Pattern EVENT_NAME = Pattern.compile("[a-z][a-z0-9-]{2,63}");
	private static final Pattern TOPIC = Pattern.compile("[A-Za-z0-9._-]{1,249}");

	/** What changed from the version before: field names added and removed, and fields whose spec changed. */
	public record Changes(List<String> added, List<String> removed, List<String> changed) {
	}

	public record VersionView(int version, List<FieldSpec> fields, String notes, VersionStatus status, String createdBy,
			java.time.Instant createdAt, Changes changes) {
	}

	public record EventView(long id, String name, String topic, String description, String createdBy,
			java.time.Instant createdAt, List<VersionView> versions) {
	}

	/** One version, resolved: what registrations and the client API work with. */
	public record Resolved(EventType event, EventVersion version, List<FieldSpec> fields) {

		public Optional<FieldSpec> field(String name) {
			return fields.stream().filter(f -> f.name().equals(name)).findFirst();
		}
	}

	private final EventTypeRepository events;
	private final EventVersionRepository versions;
	private final Fields fields;
	private final Topics topics;
	private final Clock clock;

	public CatalogService(EventTypeRepository events, EventVersionRepository versions, Fields fields, Topics topics,
			Clock clock) {
		this.events = events;
		this.versions = versions;
		this.fields = fields;
		this.topics = topics;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public List<EventView> list() {
		return events.findAllByOrderByName().stream().map(this::view).toList();
	}

	@Transactional(readOnly = true)
	public EventView get(String name) {
		return view(find(name));
	}

	@Transactional(readOnly = true)
	public long count() {
		return events.count();
	}

	@Transactional(readOnly = true)
	public Resolved resolve(long eventId, int version) {
		EventType e = events.findById(eventId).orElseThrow(() -> HttpProblem.notFound("No such event"));
		EventVersion v = versions.findByEventIdAndVersion(eventId, version)
			.orElseThrow(() -> HttpProblem.notFound("Event " + e.getName() + " has no version " + version));
		return new Resolved(e, v, fields.read(v.getFields()));
	}

	@Transactional(readOnly = true)
	public Resolved resolve(String name, int version) {
		return resolve(find(name).getId(), version);
	}

	@Transactional(readOnly = true)
	public Optional<String> name(long eventId) {
		return events.findById(eventId).map(EventType::getName);
	}

	/** A new event with its first version. Creates the topic when it does not exist yet. */
	@Transactional
	public EventView create(String name, String topic, String description, List<FieldSpec> specs, String notes,
			String by) {
		if (name == null || !EVENT_NAME.matcher(name).matches()) {
			throw HttpProblem.badRequest("Event name: 3-64 characters, lowercase letters, digits and '-', starting with a letter");
		}
		if (topic == null || !TOPIC.matcher(topic).matches()) {
			throw HttpProblem.badRequest("Topic: letters, digits, '.', '_' and '-' (at most 249)");
		}
		if (events.findByName(name).isPresent()) {
			throw HttpProblem.conflict("Event " + name + " already exists");
		}
		Fields.check(specs);
		topics.ensure(topic);
		EventType e = events.save(new EventType(name, topic, text(description, "Description", true), by, clock.instant()));
		versions.save(new EventVersion(e.getId(), 1, fields.write(specs), text(notes, "Notes", false).isEmpty()
				? "First version" : notes.strip(), by, clock.instant()));
		return view(e);
	}

	/** The next version of an event: a new field list. Earlier versions stay as they were. */
	@Transactional
	public EventView addVersion(String name, List<FieldSpec> specs, String notes, String by) {
		EventType e = find(name);
		Fields.check(specs);
		var all = versions.findByEventIdOrderByVersionDesc(e.getId());
		if (!all.isEmpty() && fields.read(all.getFirst().getFields()).equals(specs)) {
			throw HttpProblem.badRequest("Same fields as v" + all.getFirst().getVersion() + ": change something first");
		}
		int next = all.isEmpty() ? 1 : all.getFirst().getVersion() + 1;
		versions.save(new EventVersion(e.getId(), next, fields.write(specs), text(notes, "Notes", true), by, clock.instant()));
		return view(e);
	}

	@Transactional
	public EventView setStatus(String name, int version, VersionStatus status) {
		EventType e = find(name);
		EventVersion v = versions.findByEventIdAndVersion(e.getId(), version)
			.orElseThrow(() -> HttpProblem.notFound("Event " + name + " has no version " + version));
		if (status == null) {
			throw HttpProblem.badRequest("Status must be ACTIVE or DEPRECATED");
		}
		v.setStatus(status);
		return view(e);
	}

	@Transactional
	public EventView describe(String name, String description) {
		EventType e = find(name);
		e.setDescription(text(description, "Description", true));
		return view(e);
	}

	private EventType find(String name) {
		return events.findByName(name).orElseThrow(() -> HttpProblem.notFound("No event called " + name));
	}

	private EventView view(EventType e) {
		var all = versions.findByEventIdOrderByVersionDesc(e.getId());
		var parsed = all.stream().map(v -> fields.read(v.getFields())).toList();
		var out = new java.util.ArrayList<VersionView>();
		for (int i = 0; i < all.size(); i++) {
			EventVersion v = all.get(i);
			List<FieldSpec> now = parsed.get(i);
			Changes changes = i + 1 < all.size() ? diff(parsed.get(i + 1), now) : null;
			out.add(new VersionView(v.getVersion(), now, v.getNotes(), v.getStatus(), v.getCreatedBy(), v.getCreatedAt(),
					changes));
		}
		return new EventView(e.getId(), e.getName(), e.getTopic(), e.getDescription(), e.getCreatedBy(), e.getCreatedAt(),
				out);
	}

	static Changes diff(List<FieldSpec> before, List<FieldSpec> after) {
		var was = before.stream().collect(Collectors.toMap(FieldSpec::name, f -> f));
		var is = after.stream().collect(Collectors.toMap(FieldSpec::name, f -> f));
		Set<String> names = new java.util.TreeSet<>(Comparator.naturalOrder());
		names.addAll(was.keySet());
		names.addAll(is.keySet());
		var added = new java.util.ArrayList<String>();
		var removed = new java.util.ArrayList<String>();
		var changed = new java.util.ArrayList<String>();
		for (String n : names) {
			if (!was.containsKey(n)) {
				added.add(n);
			}
			else if (!is.containsKey(n)) {
				removed.add(n);
			}
			else if (!was.get(n).equals(is.get(n))) {
				changed.add(n);
			}
		}
		return new Changes(added, removed, changed);
	}

	private static String text(String value, String what, boolean required) {
		String v = value == null ? "" : value.strip();
		if (required && v.isEmpty()) {
			throw HttpProblem.badRequest(what + " is required");
		}
		if (v.length() > 500) {
			throw HttpProblem.badRequest(what + ": at most 500 characters");
		}
		return v;
	}
}
