package dev.ers.catalog;

import java.util.HashSet;
import java.util.List;

import org.springframework.stereotype.Component;

import dev.ers.web.HttpProblem;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Field lists to and from the JSON kept in the database, and the checks every version's list must pass. */
@Component
public class Fields {

	private static final TypeReference<List<FieldSpec>> SPECS = new TypeReference<>() {
	};

	private static final TypeReference<List<String>> NAMES = new TypeReference<>() {
	};

	private final JsonMapper json;

	public Fields(JsonMapper json) {
		this.json = json;
	}

	public List<FieldSpec> read(String text) {
		return json.readValue(text, SPECS);
	}

	public String write(List<FieldSpec> fields) {
		return json.writeValueAsString(fields);
	}

	public List<String> readNames(String text) {
		return json.readValue(text, NAMES);
	}

	public String writeNames(List<String> names) {
		return json.writeValueAsString(names);
	}

	/** At least one field, at most 100, unique names, and no field that is also an object holding another. */
	static void check(List<FieldSpec> fields) {
		if (fields == null || fields.isEmpty()) {
			throw HttpProblem.badRequest("An event version needs at least one field");
		}
		if (fields.size() > 100) {
			throw HttpProblem.badRequest("At most 100 fields per version");
		}
		var names = new HashSet<String>();
		for (FieldSpec f : fields) {
			if (!names.add(f.name())) {
				throw HttpProblem.badRequest("Field " + f.name() + " is listed twice");
			}
		}
		for (String n : names) {
			for (String other : names) {
				if (other.startsWith(n + ".")) {
					throw HttpProblem.badRequest("Field " + n + " cannot be a value and also hold " + other
							+ ": list only the inner fields");
				}
			}
		}
	}
}
