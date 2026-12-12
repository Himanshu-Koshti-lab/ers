package dev.ers.registration;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import dev.ers.catalog.FieldSpec;
import dev.ers.catalog.FieldType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * The structure a registration asked for: a subset of one event version's fields.
 * <ul>
 * <li>Consumers: {@link #project} keeps only those fields, in the same nesting ("card.holder" stays under "card").
 * A field the record does not have comes out as null, so every record has the same keys.</li>
 * <li>Producers: {@link #check} refuses an event with a field outside the registration, a required field missing,
 * or a value of the wrong type.</li>
 * </ul>
 */
public final class EventShape {

	private final List<FieldSpec> fields;
	private final Map<String, FieldSpec> byName;

	public EventShape(List<FieldSpec> versionFields, List<String> chosen) {
		Set<String> keep = Set.copyOf(chosen);
		this.fields = versionFields.stream().filter(f -> keep.contains(f.name())).toList();
		this.byName = fields.stream().collect(Collectors.toMap(FieldSpec::name, f -> f));
	}

	public List<FieldSpec> fields() {
		return fields;
	}

	public Function<JsonNode, JsonNode> projector() {
		return this::project;
	}

	public JsonNode project(JsonNode event) {
		ObjectNode out = JsonNodeFactory.instance.objectNode();
		for (FieldSpec f : fields) {
			JsonNode v = at(event, f.name());
			put(out, f.name(), v == null || v.isMissingNode() ? JsonNodeFactory.instance.nullNode() : v);
		}
		return out;
	}

	/** Problems with an event a producer wants to publish; empty when it is fine. */
	public List<String> check(JsonNode event) {
		var problems = new ArrayList<String>();
		if (event == null || !event.isObject()) {
			problems.add("The event must be a JSON object");
			return problems;
		}
		var present = new ArrayList<String>();
		leaves(event, "", present);
		for (String path : present) {
			if (!byName.containsKey(path)) {
				problems.add("Field " + path + " is not part of this registration");
			}
		}
		for (FieldSpec f : fields) {
			JsonNode v = at(event, f.name());
			boolean missing = v == null || v.isMissingNode() || v.isNull();
			if (missing) {
				if (f.required()) {
					problems.add("Field " + f.name() + " is required");
				}
			}
			else if (!f.type().accepts(v)) {
				problems.add("Field " + f.name() + " must be " + describe(f.type()));
			}
		}
		return problems;
	}

	/** An example event with these fields, for the UI's "send a test event" and the API examples. */
	public JsonNode example() {
		ObjectNode out = JsonNodeFactory.instance.objectNode();
		for (FieldSpec f : fields) {
			put(out, f.name(), sample(f));
		}
		return out;
	}

	/** Leaf paths of an object. An object stops the walk where the registration has an OBJECT field of that name. */
	private void leaves(JsonNode node, String prefix, List<String> out) {
		for (var e : node.properties()) {
			String path = prefix.isEmpty() ? e.getKey() : prefix + "." + e.getKey();
			FieldSpec spec = byName.get(path);
			if (e.getValue().isObject() && (spec == null || spec.type() != FieldType.OBJECT)) {
				leaves(e.getValue(), path, out);
			}
			else {
				out.add(path);
			}
		}
	}

	private static JsonNode at(JsonNode root, String path) {
		JsonNode cur = root;
		for (String part : path.split("\\.")) {
			if (cur == null || !cur.isObject()) {
				return null;
			}
			cur = cur.get(part);
		}
		return cur;
	}

	private static void put(ObjectNode root, String path, JsonNode value) {
		String[] parts = path.split("\\.");
		ObjectNode cur = root;
		for (int i = 0; i < parts.length - 1; i++) {
			cur = cur.get(parts[i]) instanceof ObjectNode o ? o : cur.putObject(parts[i]);
		}
		cur.set(parts[parts.length - 1], value);
	}

	private static String describe(FieldType t) {
		return switch (t) {
			case STRING -> "a string";
			case NUMBER -> "a number";
			case INTEGER -> "a whole number";
			case BOOLEAN -> "true or false";
			case TIMESTAMP -> "an ISO-8601 time such as 2026-12-12T10:15:00Z";
			case OBJECT -> "an object";
		};
	}

	private static JsonNode sample(FieldSpec f) {
		var n = JsonNodeFactory.instance;
		String name = f.name().toLowerCase();
		return switch (f.type()) {
			case NUMBER -> n.numberNode(new java.math.BigDecimal("1250.00"));
			case INTEGER -> n.numberNode(1);
			case BOOLEAN -> n.booleanNode(true);
			case OBJECT -> n.objectNode();
			case TIMESTAMP -> n.stringNode(java.time.Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString());
			case STRING -> n.stringNode(name.contains("cardnumber") ? "4111111111111111"
					: name.contains("currency") ? "INR"
					: name.contains("expiry") ? "08/29"
					: name.contains("name") || name.contains("holder") ? "Asha Verma"
					: name.endsWith("id") ? java.util.UUID.randomUUID().toString()
					: "example");
		};
	}
}
