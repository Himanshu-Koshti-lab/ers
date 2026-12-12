package dev.ers.kafka;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import dev.ers.config.ErsProperties;
import dev.ers.web.HttpProblem;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads and writes events for registrations.
 * <ul>
 * <li>{@link #consume}: the next records for a consumer registration. Each registration has its own consumer group
 * (ers.&lt;app&gt;.&lt;id&gt;); ERS commits after handing records out, so the next call continues where this one
 * stopped and two registrations never steal each other's records.</li>
 * <li>{@link #preview}: the latest records of a topic, read without a group (nothing is committed).</li>
 * <li>{@link #publish}: one record, with ers-event, ers-version and ers-producer headers.</li>
 * </ul>
 * The consumer is opened for each call (partitions assigned, no group rebalancing), which keeps ERS stateless between
 * calls at the price of a short connect per call: fine for the volumes this console is for.
 */
@Service
public class EventGateway {

	public record Published(String topic, int partition, long offset) {
	}

	private final ConsumerFactory<String, String> consumers;
	private final KafkaTemplate<String, String> kafka;
	private final JsonMapper json;
	private final ErsProperties.Consume config;
	/** One call at a time per consumer group: two at once would hand out the same records. */
	private final Map<String, Object> locks = new ConcurrentHashMap<>();

	EventGateway(ConsumerFactory<String, String> consumers, KafkaTemplate<String, String> kafka, JsonMapper json,
			ErsProperties props) {
		this.consumers = consumers;
		this.kafka = kafka;
		this.json = json;
		this.config = props.consume();
	}

	public int maxRecords() {
		return config.maxRecords();
	}

	/** Up to max records after the group's committed position, shaped by project; their positions are committed. */
	public List<EventRecord> consume(String topic, String group, int max, Duration wait,
			Function<JsonNode, JsonNode> project) {
		int limit = Math.max(1, Math.min(max, config.maxRecords()));
		long waitMs = Math.max(0, Math.min(wait.toMillis(), config.maxWaitMs()));
		synchronized (locks.computeIfAbsent(group, g -> new Object())) {
			try (Consumer<String, String> c = open(group, limit)) {
				var partitions = partitions(c, topic);
				c.assign(partitions);
				var committed = c.committed(new java.util.HashSet<>(partitions), Duration.ofSeconds(5));
				Map<TopicPartition, Long> next = new HashMap<>();
				for (TopicPartition tp : partitions) {
					OffsetAndMetadata at = committed.get(tp);
					if (at != null) {
						c.seek(tp, at.offset());
					}
					else if ("latest".equalsIgnoreCase(config.start())) {
						c.seekToEnd(List.of(tp));
					}
					else {
						c.seekToBeginning(List.of(tp));
					}
					next.put(tp, c.position(tp, Duration.ofSeconds(5)));
				}

				List<EventRecord> out = new ArrayList<>();
				long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMs);
				do {
					long left = Math.max(0, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()));
					for (ConsumerRecord<String, String> r : c.poll(Duration.ofMillis(Math.max(left, 100)))) {
						if (out.size() >= limit) {
							break;
						}
						out.add(shape(r, project));
						next.put(new TopicPartition(r.topic(), r.partition()), r.offset() + 1);
					}
				}
				while (out.size() < limit && out.isEmpty() && System.nanoTime() < deadline);

				// Commit every partition: the delivered ones move on; untouched ones keep their (first-call) start, so
				// "latest" means from the first call, not from every call.
				Map<TopicPartition, OffsetAndMetadata> commit = new HashMap<>();
				next.forEach((tp, off) -> commit.put(tp, new OffsetAndMetadata(off)));
				c.commitSync(commit, Duration.ofSeconds(5));
				return out;
			}
			catch (KafkaException e) {
				throw HttpProblem.unavailable("Kafka: " + e.getMessage());
			}
		}
	}

	/** The latest records of the topic (up to limit, newest first), shaped by project. Commits nothing. */
	public List<EventRecord> preview(String topic, int limit, Function<JsonNode, JsonNode> project) {
		int n = Math.max(1, Math.min(limit, 50));
		try (Consumer<String, String> c = open(null, 500)) {
			var partitions = partitions(c, topic);
			c.assign(partitions);
			var begin = c.beginningOffsets(partitions, Duration.ofSeconds(5));
			var end = c.endOffsets(partitions, Duration.ofSeconds(5));
			long remaining = 0;
			for (TopicPartition tp : partitions) {
				long from = Math.max(begin.get(tp), end.get(tp) - n);
				c.seek(tp, from);
				remaining += end.get(tp) - from;
			}
			List<ConsumerRecord<String, String>> got = new ArrayList<>();
			long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
			while (got.size() < remaining && System.nanoTime() < deadline) {
				c.poll(Duration.ofMillis(200)).forEach(got::add);
			}
			got.sort(java.util.Comparator.comparingLong((ConsumerRecord<String, String> r) -> r.timestamp()).reversed());
			return got.stream().limit(n).map(r -> shape(r, project)).toList();
		}
		catch (KafkaException e) {
			throw HttpProblem.unavailable("Kafka: " + e.getMessage());
		}
	}

	public Published publish(String topic, String key, String event, int version, String producer, JsonNode body) {
		var record = new ProducerRecord<String, String>(topic, null, key, json.writeValueAsString(body));
		record.headers().add(new RecordHeader(Headers.EVENT, event.getBytes(StandardCharsets.UTF_8)));
		record.headers().add(new RecordHeader(Headers.VERSION, String.valueOf(version).getBytes(StandardCharsets.UTF_8)));
		record.headers().add(new RecordHeader(Headers.PRODUCER, producer.getBytes(StandardCharsets.UTF_8)));
		try {
			var meta = kafka.send(record).get(10, TimeUnit.SECONDS).getRecordMetadata();
			return new Published(meta.topic(), meta.partition(), meta.offset());
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw HttpProblem.unavailable("Interrupted");
		}
		catch (ExecutionException | java.util.concurrent.TimeoutException e) {
			throw HttpProblem.unavailable("Kafka did not take the event: "
					+ (e.getCause() != null ? e.getCause().getMessage() : "no answer in 10 s"));
		}
	}

	private Consumer<String, String> open(String group, int maxPoll) {
		var p = new Properties();
		p.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
		p.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, String.valueOf(maxPoll));
		p.put(ConsumerConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, "8000");
		p.put(ConsumerConfig.REQUEST_TIMEOUT_MS_CONFIG, "6000");
		return consumers.createConsumer(group, "ers-", group == null ? "preview" : group, p);
	}

	private static List<TopicPartition> partitions(Consumer<String, String> c, String topic) {
		var infos = c.partitionsFor(topic, Duration.ofSeconds(5));
		if (infos == null || infos.isEmpty()) {
			throw HttpProblem.unavailable("Topic " + topic + " does not exist in Kafka");
		}
		return infos.stream().map(i -> new TopicPartition(topic, i.partition())).toList();
	}

	private EventRecord shape(ConsumerRecord<String, String> r, Function<JsonNode, JsonNode> project) {
		JsonNode data = null;
		try {
			JsonNode root = r.value() == null ? null : json.readTree(r.value());
			if (root != null && root.isObject()) {
				data = project.apply(root);
			}
		}
		catch (JacksonException e) {
			// not JSON: handed out as malformed
		}
		return new EventRecord(r.partition(), r.offset(), Instant.ofEpochMilli(r.timestamp()), r.key(),
				Headers.readInt(r.headers(), Headers.VERSION), Headers.read(r.headers(), Headers.PRODUCER), data,
				data == null);
	}
}
