package dev.ers.catalog;

import java.util.regex.Pattern;

import dev.ers.web.HttpProblem;

/**
 * One field of an event version. name is the JSON property; a dot reaches into an object ("card.holder").
 * sensitive marks personal or card data, so admins see it when deciding on a request that asks for it.
 */
public record FieldSpec(String name, FieldType type, boolean required, boolean sensitive, String description) {

	private static final Pattern NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,63}(\\.[A-Za-z_][A-Za-z0-9_]{0,63}){0,3}");

	public FieldSpec {
		if (name == null || !NAME.matcher(name).matches()) {
			throw HttpProblem.badRequest("Field name '" + name
					+ "': letters, digits and _, starting with a letter; a dot reaches into an object (card.holder)");
		}
		if (type == null) {
			throw HttpProblem.badRequest("Field " + name + ": type is missing");
		}
		description = description == null ? "" : description.strip();
		if (description.length() > 200) {
			throw HttpProblem.badRequest("Field " + name + ": description at most 200 characters");
		}
	}
}
