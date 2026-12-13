package dev.ers.registration;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.GroupIdNotFoundException;
import org.springframework.stereotype.Service;

/**
 * How far a DIRECT consumer is behind, read from Kafka: ERS does not hand out its records, so it cannot count them.
 * The group's state and members come from the group coordinator, its committed offsets from the group, the end of each
 * partition from the brokers.
 */
@Service
public class GroupLag {

	/** members: how many consumers are in the group now; committed and lag summed over the topic's partitions. */
	public record Status(String group, String topic, String state, int members, long committed, long end, long lag,
			String error) {
	}

	private final Admin admin;

	GroupLag(Admin admin) {
		this.admin = admin;
	}

	public Status of(String group, String topic) {
		try {
			String state;
			int members;
			try {
				var description = admin.describeConsumerGroups(List.of(group)).describedGroups().get(group)
					.get(5, TimeUnit.SECONDS);
				state = description.groupState().toString();
				members = description.members().size();
			}
			catch (ExecutionException e) {
				// Kafka 4 answers "not found" until the application first joins or commits.
				if (!(e.getCause() instanceof GroupIdNotFoundException)) {
					throw e;
				}
				state = "NOT_STARTED";
				members = 0;
			}
			var partitions = admin.describeTopics(Set.of(topic)).allTopicNames().get(5, TimeUnit.SECONDS).get(topic)
				.partitions().stream().map(p -> new TopicPartition(topic, p.partition())).toList();
			var ends = admin.listOffsets(partitions.stream().collect(Collectors.toMap(p -> p, p -> OffsetSpec.latest())))
				.all().get(5, TimeUnit.SECONDS);
			Map<TopicPartition, OffsetAndMetadata> committed;
			try {
				committed = admin.listConsumerGroupOffsets(group).partitionsToOffsetAndMetadata().get(5, TimeUnit.SECONDS);
			}
			catch (ExecutionException e) {
				if (!(e.getCause() instanceof GroupIdNotFoundException)) {
					throw e;
				}
				committed = Map.of();
			}
			long end = 0;
			long done = 0;
			for (TopicPartition p : partitions) {
				long e = ends.get(p).offset();
				OffsetAndMetadata c = committed.get(p);
				end += e;
				// A partition the group never committed counts from the start of the topic.
				done += c == null ? 0 : Math.min(c.offset(), e);
			}
			return new Status(group, topic, state, members, done, end, end - done, null);
		}
		catch (ExecutionException e) {
			return failed(group, topic, e.getCause().getMessage());
		}
		catch (TimeoutException e) {
			return failed(group, topic, "Kafka did not answer");
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return failed(group, topic, "Interrupted");
		}
	}

	private static Status failed(String group, String topic, String error) {
		return new Status(group, topic, null, 0, 0, 0, 0, error);
	}

}
