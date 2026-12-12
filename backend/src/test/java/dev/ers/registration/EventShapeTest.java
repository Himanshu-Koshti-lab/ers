package dev.ers.registration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.ers.catalog.FieldSpec;
import dev.ers.catalog.FieldType;
import tools.jackson.databind.json.JsonMapper;

class EventShapeTest {

	private final JsonMapper json = JsonMapper.builder().build();

	private final List<FieldSpec> version = List.of(
			new FieldSpec("id", FieldType.STRING, true, false, ""),
			new FieldSpec("amount", FieldType.NUMBER, true, false, ""),
			new FieldSpec("card.number", FieldType.STRING, false, true, ""),
			new FieldSpec("card.holder", FieldType.STRING, false, true, ""),
			new FieldSpec("at", FieldType.TIMESTAMP, false, false, ""));

	@Test
	void projectsOnlyChosenFieldsKeepingNesting() {
		var shape = new EventShape(version, List.of("card.holder", "amount"));
		var out = shape.project(json.readTree("""
				{"id":"1","amount":5,"card":{"number":"4111","holder":"Asha"},"extra":true}"""));
		assertThat(out.toString()).isEqualTo("{\"amount\":5,\"card\":{\"holder\":\"Asha\"}}");
	}

	@Test
	void missingFieldsComeOutAsNull() {
		var shape = new EventShape(version, List.of("id", "card.holder"));
		assertThat(shape.project(json.readTree("{\"id\":\"1\"}")).toString()).isEqualTo("{\"id\":\"1\",\"card\":{\"holder\":null}}");
	}

	@Test
	void checksProducerEvents() {
		var shape = new EventShape(version, List.of("id", "amount", "card.number", "at"));
		assertThat(shape.check(json.readTree("{\"id\":\"1\",\"amount\":2.5,\"card\":{\"number\":\"4111\"},\"at\":\"2026-12-12T10:00:00Z\"}"))).isEmpty();
		assertThat(shape.check(json.readTree("{\"amount\":2.5}"))).containsExactly("Field id is required");
		assertThat(shape.check(json.readTree("{\"id\":\"1\",\"amount\":\"x\"}"))).containsExactly("Field amount must be a number");
		assertThat(shape.check(json.readTree("{\"id\":\"1\",\"amount\":1,\"card\":{\"holder\":\"A\"}}")))
			.containsExactly("Field card.holder is not part of this registration");
		assertThat(shape.check(json.readTree("{\"id\":\"1\",\"amount\":1,\"at\":\"yesterday\"}"))).hasSize(1);
		assertThat(shape.check(json.readTree("[1]"))).containsExactly("The event must be a JSON object");
	}
}
