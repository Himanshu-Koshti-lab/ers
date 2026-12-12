package dev.ers.report;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.springframework.stereotype.Service;

import dev.ers.registration.Direction;
import dev.ers.registration.RegistrationService;
import dev.ers.registration.Status;
import dev.ers.web.Caller;

/**
 * The request report: how many registration requests there are, how they were decided, how fast, per event and per
 * day, and how much approved registrations are used. Admins get every request, users their own.
 */
@Service
public class ReportService {

	public record EventRow(String event, long total, long pending, long approved, long rejected, long revoked,
			long cancelled, long producers, long consumers, long delivered, long published) {
	}

	public record AppRow(String app, long total, long approved, long pending, long delivered, long published) {
	}

	public record Day(LocalDate day, long requested, long approved, long rejected) {
	}

	public record Summary(int days, long total, Map<Status, Long> byStatus, Map<Direction, Long> byDirection,
			double approvalRate, Double avgDecisionMinutes, Instant oldestPending, long delivered, long published,
			long sensitiveRequests, List<EventRow> events, List<AppRow> apps, List<Day> perDay) {
	}

	private final RegistrationService registrations;
	private final Clock clock;

	public ReportService(RegistrationService registrations, Clock clock) {
		this.registrations = registrations;
		this.clock = clock;
	}

	public Summary summary(Caller caller, int days) {
		int span = Math.max(1, Math.min(days, 365));
		var all = registrations.list(caller);

		Map<Status, Long> byStatus = new EnumMap<>(Status.class);
		for (Status s : Status.values()) {
			byStatus.put(s, 0L);
		}
		Map<Direction, Long> byDirection = new EnumMap<>(Direction.class);
		for (Direction d : Direction.values()) {
			byDirection.put(d, 0L);
		}
		Map<String, long[]> events = new TreeMap<>();
		Map<String, long[]> apps = new TreeMap<>();
		long decided = 0;
		long decisionSeconds = 0;
		long approvedOrRejected = 0;
		long delivered = 0;
		long published = 0;
		long sensitive = 0;
		Instant oldestPending = null;

		LocalDate today = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
		LocalDate first = today.minusDays(span - 1L);
		Map<LocalDate, long[]> perDay = new LinkedHashMap<>();
		for (LocalDate d = first; !d.isAfter(today); d = d.plusDays(1)) {
			perDay.put(d, new long[3]);
		}

		for (var r : all) {
			byStatus.merge(r.status(), 1L, Long::sum);
			byDirection.merge(r.direction(), 1L, Long::sum);
			delivered += r.delivered();
			published += r.published();
			if (!r.sensitive().isEmpty()) {
				sensitive++;
			}
			// event: total pending approved rejected revoked cancelled producers consumers delivered published
			long[] e = events.computeIfAbsent(r.event(), k -> new long[10]);
			e[0]++;
			e[1 + r.status().ordinal()]++;
			e[r.direction() == Direction.PRODUCER ? 6 : 7]++;
			e[8] += r.delivered();
			e[9] += r.published();
			// app: total approved pending delivered published
			long[] a = apps.computeIfAbsent(r.app(), k -> new long[5]);
			a[0]++;
			if (r.status() == Status.APPROVED) {
				a[1]++;
			}
			if (r.status() == Status.PENDING) {
				a[2]++;
			}
			a[3] += r.delivered();
			a[4] += r.published();

			if (r.status() == Status.PENDING && (oldestPending == null || r.createdAt().isBefore(oldestPending))) {
				oldestPending = r.createdAt();
			}
			boolean decision = r.decidedAt() != null && r.status() != Status.CANCELLED;
			if (decision) {
				// Revoked ones were approved first; the time to that first decision is not kept, so leave them out.
				if (r.status() == Status.APPROVED || r.status() == Status.REJECTED) {
					decided++;
					decisionSeconds += Duration.between(r.createdAt(), r.decidedAt()).toSeconds();
				}
				approvedOrRejected++;
			}
			long[] day = perDay.get(LocalDate.ofInstant(r.createdAt(), ZoneOffset.UTC));
			if (day != null) {
				day[0]++;
			}
			if (r.decidedAt() != null) {
				long[] dd = perDay.get(LocalDate.ofInstant(r.decidedAt(), ZoneOffset.UTC));
				if (dd != null && r.status() != Status.CANCELLED) {
					dd[r.status() == Status.REJECTED ? 2 : 1]++;
				}
			}
		}
		long yes = byStatus.get(Status.APPROVED) + byStatus.get(Status.REVOKED);
		double rate = approvedOrRejected == 0 ? 0 : (double) yes / approvedOrRejected;

		var eventRows = new ArrayList<EventRow>();
		events.forEach((k, v) -> eventRows.add(new EventRow(k, v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], v[9])));
		var appRows = new ArrayList<AppRow>();
		apps.forEach((k, v) -> appRows.add(new AppRow(k, v[0], v[1], v[2], v[3], v[4])));
		appRows.sort(Comparator.comparingLong(AppRow::total).reversed().thenComparing(AppRow::app));
		var dayRows = new ArrayList<Day>();
		perDay.forEach((k, v) -> dayRows.add(new Day(k, v[0], v[1], v[2])));

		return new Summary(span, all.size(), byStatus, byDirection, rate,
				decided == 0 ? null : decisionSeconds / 60.0 / decided, oldestPending, delivered, published, sensitive,
				eventRows, appRows.size() > 20 ? appRows.subList(0, 20) : appRows, dayRows);
	}

	/** Every request the caller may see, as CSV for a spreadsheet. */
	public String csv(Caller caller) {
		var out = new StringBuilder(
				"id,app,event,version,direction,fields,sensitive_fields,status,requested_by,requested_at,decided_by,decided_at,decision_note,purpose,delivered,published,last_used_at\n");
		for (var r : registrations.list(caller)) {
			out.append(r.id()).append(',')
				.append(cell(r.app())).append(',')
				.append(cell(r.event())).append(',')
				.append(r.version()).append(',')
				.append(r.direction()).append(',')
				.append(cell(String.join(" ", r.fields().stream().map(f -> f.name()).toList()))).append(',')
				.append(cell(String.join(" ", r.sensitive()))).append(',')
				.append(r.status()).append(',')
				.append(cell(r.requestedBy())).append(',')
				.append(r.createdAt()).append(',')
				.append(cell(r.decidedBy())).append(',')
				.append(r.decidedAt() == null ? "" : r.decidedAt()).append(',')
				.append(cell(r.decisionNote())).append(',')
				.append(cell(r.purpose())).append(',')
				.append(r.delivered()).append(',')
				.append(r.published()).append(',')
				.append(r.lastUsedAt() == null ? "" : r.lastUsedAt())
				.append('\n');
		}
		return out.toString();
	}

	/** Quotes a CSV cell, and defuses spreadsheet formulas (=, +, -, @ at the start). */
	static String cell(String v) {
		if (v == null) {
			return "";
		}
		String s = v;
		if (!s.isEmpty() && "=+-@\t\r".indexOf(s.charAt(0)) >= 0) {
			s = "'" + s;
		}
		return "\"" + s.replace("\"", "\"\"") + "\"";
	}
}
