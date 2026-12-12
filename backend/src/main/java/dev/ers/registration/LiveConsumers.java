package dev.ers.registration;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;

import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRebalanceListener;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.WakeupException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import dev.ers.config.ErsProperties;
import dev.ers.kafka.EventGateway;
import dev.ers.kafka.EventRecord;
import dev.ers.web.HttpProblem;
import jakarta.annotation.PreDestroy;

/**
 * One long-running Kafka consumer per approved consumer registration.
 *
 * Each consumer is a real member of the registration's consumer group (client id ers-&lt;app&gt;-&lt;id&gt;), so
 * Kafka tools such as Hawkeye show the group with its member, its partitions and its lag. It reads ahead into a small
 * buffer; {@link #take} hands the application records from that buffer and commits exactly what it handed out, so the
 * next call continues there. Records read ahead but not handed out are not committed: after a restart they are read
 * again.
 *
 * The set of consumers follows the registrations: started at start-up, on approval and every 15 seconds for any
 * approved consumer registration without one; stopped when a registration is no longer approved (revoked).
 */
@Service
public class LiveConsumers {

	private static final Logger log = LoggerFactory.getLogger(LiveConsumers.class);

	public enum State {
		STARTING, RUNNING, ERROR, STOPPED
	}

	/** What the UI shows about a registration's live consumer. */
	public record Status(String group, String clientId, State state, List<Integer> partitions, int buffered,
			String error, Instant since) {
	}

	private final RegistrationService registrations;
	private final ConsumerFactory<String, String> factory;
	private final EventGateway gateway;
	private final ErsProperties.Consume config;
	private final Map<Long, Session> sessions = new ConcurrentHashMap<>();
	private volatile boolean shuttingDown;

	LiveConsumers(RegistrationService registrations, ConsumerFactory<String, String> factory, EventGateway gateway,
			ErsProperties props) {
		this.registrations = registrations;
		this.factory = factory;
		this.gateway = gateway;
		this.config = props.consume();
	}

	@EventListener(ApplicationReadyEvent.class)
	void started() {
		reconcile();
	}

	/** Starts a consumer for every approved consumer registration without one, stops the ones no longer approved. */
	@Scheduled(fixedDelay = 15, initialDelay = 15, timeUnit = TimeUnit.SECONDS)
	public synchronized void reconcile() {
		if (shuttingDown) {
			return;
		}
		Map<Long, RegistrationService.Access> wanted;
		try {
			wanted = registrations.approvedConsumers().stream()
				.collect(Collectors.toMap(a -> a.registration().getId(), a -> a));
		}
		catch (RuntimeException e) {
			log.warn("Could not read the approved consumer registrations: {}", e.getMessage());
			return;
		}
		for (var id : List.copyOf(sessions.keySet())) {
			if (!wanted.containsKey(id)) {
				sessions.remove(id).stop();
			}
		}
		wanted.forEach((id, access) -> {
			Session s = sessions.get(id);
			if (s == null || !s.alive()) {
				Session fresh = new Session(access);
				sessions.put(id, fresh);
				fresh.start();
			}
		});
	}

	/** Up to max records for this registration, waiting up to wait for the first; committed before returning. */
	public List<EventRecord> take(RegistrationService.Access access, int max, Duration wait) {
		long id = access.registration().getId();
		Session s = sessions.get(id);
		if (s == null) {
			reconcile();
			s = sessions.get(id);
		}
		if (s == null) {
			throw HttpProblem.unavailable("The consumer for this registration is not running yet: try again in a moment");
		}
		int limit = Math.max(1, Math.min(max, config.maxRecords()));
		long waitMs = Math.max(0, Math.min(wait.toMillis(), config.maxWaitMs()));
		var shape = access.shape();
		return s.take(limit, waitMs).stream().map(r -> gateway.shape(r, shape.projector())).toList();
	}

	public Optional<Status> status(long registrationId) {
		return Optional.ofNullable(sessions.get(registrationId)).map(Session::status);
	}

	@PreDestroy
	void stopAll() {
		shuttingDown = true;
		sessions.values().forEach(Session::stop);
		sessions.clear();
	}

	/** A request from an API call to commit what it handed out; done once the consumer thread committed it. */
	private record Commit(Map<TopicPartition, OffsetAndMetadata> offsets, CompletableFuture<Void> done) {
	}

	/** One registration's consumer: a thread that owns the KafkaConsumer (it is not thread-safe) and a buffer. */
	private final class Session implements Runnable {

		private final long id;
		private final String topic;
		private final String group;
		private final String clientId;
		private final int capacity;
		private final ArrayDeque<ConsumerRecord<String, String>> buffer = new ArrayDeque<>();
		private final ReentrantLock takeLock = new ReentrantLock();
		private final ConcurrentLinkedQueue<Commit> commits = new ConcurrentLinkedQueue<>();
		private volatile boolean running = true;
		private volatile Consumer<String, String> consumer;
		private volatile Thread thread;
		private volatile State state = State.STARTING;
		private volatile String error;
		private volatile List<Integer> partitions = List.of();
		private volatile Instant since = Instant.now();

		Session(RegistrationService.Access access) {
			var r = access.registration();
			this.id = r.getId();
			this.topic = access.event().event().getTopic();
			this.group = registrations.group(r);
			this.clientId = "ers-" + r.getApp() + "-" + r.getId();
			this.capacity = Math.max(config.maxRecords(), config.buffer());
		}

		void start() {
			thread = Thread.ofPlatform().daemon().name("ers-consumer-" + id).start(this);
		}

		boolean alive() {
			return running && thread != null && thread.isAlive();
		}

		void stop() {
			running = false;
			var c = consumer;
			if (c != null) {
				c.wakeup();
			}
			synchronized (buffer) {
				buffer.notifyAll();
			}
			try {
				if (thread != null) {
					thread.join(5000);
				}
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			state = State.STOPPED;
		}

		Status status() {
			int buffered;
			synchronized (buffer) {
				buffered = buffer.size();
			}
			return new Status(group, clientId, state, partitions, buffered, error, since);
		}

		@Override
		public void run() {
			while (running) {
				var props = new Properties();
				props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
				props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "latest".equalsIgnoreCase(config.start()) ? "latest" : "earliest");
				props.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, String.valueOf(Math.min(500, capacity)));
				try (Consumer<String, String> c = factory.createConsumer(group, clientId, "", props)) {
					consumer = c;
					c.subscribe(List.of(topic), new ConsumerRebalanceListener() {
						@Override
						public void onPartitionsRevoked(Collection<TopicPartition> parts) {
							commitPending(c);
							dropBuffered(parts);
						}

						@Override
						public void onPartitionsAssigned(Collection<TopicPartition> parts) {
							partitions = c.assignment().stream().map(TopicPartition::partition).sorted().toList();
						}
					});
					loop(c);
				}
				catch (WakeupException e) {
					// stop() woke the consumer up
				}
				catch (RuntimeException e) {
					if (running) {
						state = State.ERROR;
						error = e.getMessage();
						log.warn("Consumer for registration {} ({}) failed, retrying in 5 s: {}", id, group, e.getMessage());
					}
				}
				finally {
					consumer = null;
					partitions = List.of();
					failPending(new IllegalStateException("The consumer restarted"));
				}
				if (running) {
					sleep(5000);
				}
			}
		}

		private void loop(Consumer<String, String> c) {
			while (running) {
				commitPending(c);
				int size;
				synchronized (buffer) {
					size = buffer.size();
				}
				// Read ahead only up to the buffer size; paused partitions keep the group membership alive.
				if (size >= capacity) {
					c.pause(c.assignment());
				}
				else if (!c.paused().isEmpty()) {
					c.resume(c.paused());
				}
				var records = c.poll(Duration.ofMillis(300));
				if (state != State.RUNNING) {
					state = State.RUNNING;
					error = null;
					since = Instant.now();
				}
				if (!records.isEmpty()) {
					synchronized (buffer) {
						records.forEach(buffer::addLast);
						buffer.notifyAll();
					}
				}
			}
		}

		/** Called by API threads, one at a time per registration so commits never go backwards. */
		List<ConsumerRecord<String, String>> take(int limit, long waitMs) {
			takeLock.lock();
			try {
				List<ConsumerRecord<String, String>> out = new ArrayList<>();
				synchronized (buffer) {
					long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMs);
					while (buffer.isEmpty() && running) {
						long left = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
						if (left <= 0) {
							break;
						}
						buffer.wait(left);
					}
					while (out.size() < limit && !buffer.isEmpty()) {
						out.add(buffer.pollFirst());
					}
				}
				if (out.isEmpty()) {
					return out;
				}
				Map<TopicPartition, OffsetAndMetadata> offsets = new HashMap<>();
				for (var r : out) {
					offsets.merge(new TopicPartition(r.topic(), r.partition()), new OffsetAndMetadata(r.offset() + 1),
							(a, b) -> a.offset() >= b.offset() ? a : b);
				}
				var commit = new Commit(offsets, new CompletableFuture<>());
				commits.add(commit);
				try {
					commit.done().get(10, TimeUnit.SECONDS);
					return out;
				}
				catch (Exception e) {
					// Not committed: put the records back so the next call hands them out again.
					synchronized (buffer) {
						for (int i = out.size() - 1; i >= 0; i--) {
							buffer.addFirst(out.get(i));
						}
					}
					throw HttpProblem.unavailable("Kafka did not take the new position: " + rootMessage(e));
				}
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw HttpProblem.unavailable("Interrupted");
			}
			finally {
				takeLock.unlock();
			}
		}

		private void commitPending(Consumer<String, String> c) {
			Commit next;
			while ((next = commits.poll()) != null) {
				try {
					// Only partitions this member still owns can be committed by it.
					var mine = new HashMap<>(next.offsets());
					mine.keySet().retainAll(c.assignment());
					if (mine.size() != next.offsets().size()) {
						throw new IllegalStateException("partitions moved while the records were handed out");
					}
					c.commitSync(mine, Duration.ofSeconds(5));
					next.done().complete(null);
				}
				catch (RuntimeException e) {
					next.done().completeExceptionally(e);
				}
			}
		}

		private void dropBuffered(Collection<TopicPartition> parts) {
			Set<TopicPartition> gone = Set.copyOf(parts);
			synchronized (buffer) {
				buffer.removeIf(r -> gone.contains(new TopicPartition(r.topic(), r.partition())));
			}
		}

		private void failPending(Exception e) {
			Commit next;
			while ((next = commits.poll()) != null) {
				next.done().completeExceptionally(e);
			}
			synchronized (buffer) {
				buffer.clear();
			}
		}

		private void sleep(long ms) {
			try {
				Thread.sleep(ms);
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				running = false;
			}
		}
	}

	private static String rootMessage(Throwable e) {
		Throwable t = e;
		while (t.getCause() != null) {
			t = t.getCause();
		}
		return t.getMessage();
	}
}
