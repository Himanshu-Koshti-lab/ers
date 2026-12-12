package dev.ers.kafka;

import java.util.HashMap;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaAdmin;

@Configuration
class KafkaConfig {

	/** For topics (create when missing, partitions) and the Kafka status in the UI. Short timeouts: never hang a request. */
	@Bean(destroyMethod = "close")
	Admin ersAdmin(KafkaAdmin kafkaAdmin) {
		var config = new HashMap<>(kafkaAdmin.getConfigurationProperties());
		config.put(AdminClientConfig.CLIENT_ID_CONFIG, "ers-admin");
		config.put(AdminClientConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, 5000);
		config.put(AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG, 4000);
		return Admin.create(config);
	}
}
