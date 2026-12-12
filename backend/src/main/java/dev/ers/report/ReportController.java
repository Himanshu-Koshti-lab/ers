package dev.ers.report;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import dev.ers.kafka.Topics;
import dev.ers.registration.RegistrationService;
import dev.ers.web.Caller;

@RestController
class ReportController {

	/** For the top bar and sidebar: Kafka, and how many requests wait (all for admins, your own for users). */
	record Status(Topics.KafkaStatus kafka, long pending) {
	}

	private final ReportService reports;
	private final RegistrationService registrations;
	private final Topics topics;

	ReportController(ReportService reports, RegistrationService registrations, Topics topics) {
		this.reports = reports;
		this.registrations = registrations;
		this.topics = topics;
	}

	@GetMapping("/api/status")
	Status status(Authentication auth) {
		return new Status(topics.status(), registrations.pending(Caller.of(auth)));
	}

	@GetMapping("/api/reports/summary")
	ReportService.Summary summary(@RequestParam(defaultValue = "30") int days, Authentication auth) {
		return reports.summary(Caller.of(auth), days);
	}

	@GetMapping("/api/reports/requests.csv")
	ResponseEntity<String> csv(Authentication auth) {
		return ResponseEntity.ok()
			.contentType(new MediaType("text", "csv", java.nio.charset.StandardCharsets.UTF_8))
			.header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"ers-requests.csv\"")
			.cacheControl(CacheControl.noStore())
			.body(reports.csv(Caller.of(auth)));
	}
}
