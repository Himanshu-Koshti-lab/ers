package dev.ers.catalog;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The event catalogue: anyone signed in reads it, admins change it (SecurityConfig). */
@RestController
class CatalogController {

	record NewEvent(String name, String topic, String description, List<FieldSpec> fields, String notes) {
	}

	record NewVersion(List<FieldSpec> fields, String notes) {
	}

	record EventChange(String description) {
	}

	record StatusChange(VersionStatus status) {
	}

	private final CatalogService catalog;

	CatalogController(CatalogService catalog) {
		this.catalog = catalog;
	}

	@GetMapping("/api/events")
	List<CatalogService.EventView> list() {
		return catalog.list();
	}

	@GetMapping("/api/events/{name}")
	CatalogService.EventView get(@PathVariable String name) {
		return catalog.get(name);
	}

	@PostMapping("/api/events")
	@ResponseStatus(HttpStatus.CREATED)
	CatalogService.EventView create(@RequestBody NewEvent body, Authentication auth) {
		return catalog.create(body.name(), body.topic(), body.description(), body.fields(), body.notes(), auth.getName());
	}

	@PatchMapping("/api/events/{name}")
	CatalogService.EventView change(@PathVariable String name, @RequestBody EventChange body) {
		return catalog.describe(name, body.description());
	}

	@PostMapping("/api/events/{name}/versions")
	@ResponseStatus(HttpStatus.CREATED)
	CatalogService.EventView addVersion(@PathVariable String name, @RequestBody NewVersion body, Authentication auth) {
		return catalog.addVersion(name, body.fields(), body.notes(), auth.getName());
	}

	@PatchMapping("/api/events/{name}/versions/{version}")
	CatalogService.EventView setStatus(@PathVariable String name, @PathVariable int version,
			@RequestBody StatusChange body) {
		return catalog.setStatus(name, version, body.status());
	}
}
