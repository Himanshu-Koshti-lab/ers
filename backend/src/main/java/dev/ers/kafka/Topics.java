package dev.ers.kafka;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.errors.TopicExistsException;
import org.apache.kafka.common.errors.UnknownTopicOrPartitionException;
import org.springframework.stereotype.Service;

import dev.ers.config.ErsProperties;
import dev.ers.web.HttpProblem;

/** Topics for events, and whether Kafka answers. */
@Service
public class Topics {

	public record KafkaStatus(String bootstrapServers, boolean reachable, Integer brokers, String error) {
	}

	private final Admin admin;
	private final ErsProperties props;
	private final String bootstrap;

	Topics(Admin admin, ErsProperties props, org.springframework.kafka.core.KafkaAdmin kafkaAdmin) {
		this.admin = admin;
		this.props = props;
		this.bootstrap = String.valueOf(kafkaAdmin.getConfigurationProperties().get("bootstrap.servers"))
			.replaceAll("[\\[\\]]", "");
	}

	/** The Kafka address ERS uses: what a DIRECT registration connects to. */
	public String bootstrapServers() {
		return bootstrap;
	}

	/** Creates the topic when it does not exist (replication capped at the number of brokers); else leaves it alone. */
	public void ensure(String topic) {
		try {
			try {
				admin.describeTopics(Set.of(topic)).allTopicNames().get(5, TimeUnit.SECONDS);
				return;
			}
			catch (ExecutionException e) {
				if (!(e.getCause() instanceof UnknownTopicOrPartitionException)) {
					throw e;
				}
			}
			int brokers = admin.describeCluster().nodes().get(5, TimeUnit.SECONDS).size();
			short rf = (short) Math.max(1, Math.min(props.topics().replicationFactor(), brokers));
			admin.createTopics(List.of(new NewTopic(topic, props.topics().partitions(), rf))).all().get(10, TimeUnit.SECONDS);
		}
		catch (ExecutionException e) {
			if (e.getCause() instanceof TopicExistsException) {
				return;
			}
			throw HttpProblem.unavailable("Kafka could not create topic " + topic + ": " + e.getCause().getMessage());
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw HttpProblem.unavailable("Interrupted");
		}
		catch (java.util.concurrent.TimeoutException e) {
			throw HttpProblem.unavailable("Kafka at " + bootstrap + " did not answer");
		}
	}

	public KafkaStatus status() {
		try {
			int n = admin.describeCluster().nodes().get(3, TimeUnit.SECONDS).size();
			return new KafkaStatus(bootstrap, true, n, null);
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return new KafkaStatus(bootstrap, false, null, "interrupted");
		}
		catch (ExecutionException | java.util.concurrent.TimeoutException e) {
			return new KafkaStatus(bootstrap, false, null, e.getCause() != null ? e.getCause().getMessage() : "no answer");
		}
	}
}
