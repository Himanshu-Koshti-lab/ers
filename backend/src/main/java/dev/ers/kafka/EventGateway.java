package dev.ers.kafka;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import dev.ers.web.HttpProblem;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads and writes events for registrations. (Consumer registrations read through LiveConsumers: one long-running
 * consumer per registration.)
 * <ul>
 * <li>{@link #preview}: the latest records of a topic, read without a group (nothing is committed).</li>
 * <li>{@link #publish}: one record, with ers-event, ers-version and ers-producer headers.</li>
 * </ul>
 */
@Service
public class EventGateway {

	public record Published(String topic, int partition, long offset) {
	}

	private final ConsumerFactory<String, String> consumers;
	private final KafkaTemplate<String, String> kafka;
	private final JsonMapper json;

	EventGateway(ConsumerFactory<String, String> consumers, KafkaTemplate<String, String> kafka, JsonMapper json) {
		this.consumers = consumers;
		this.kafka = kafka;
		this.json = json;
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

	/** A record as ERS hands it out: its position, ERS headers and the projected data. */
	public EventRecord shape(ConsumerRecord<String, String> r, Function<JsonNode, JsonNode> project) {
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
