package com.settlebook.api.config;

import com.google.api.gax.core.CredentialsProvider;
import com.google.api.gax.core.NoCredentialsProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Provides anonymous credentials when talking to the local/Testcontainers Google Cloud Pub/Sub Emulator.
 * In production GKE Autopilot, emulator-host is unset and Workload Identity credentials are used.
 */
@Configuration
@ConditionalOnProperty(prefix = "spring.cloud.gcp.pubsub", name = "emulator-host")
public class GcpEmulatorConfig {

	@Bean
	CredentialsProvider googleCredentialsProvider() {
		return NoCredentialsProvider.create();
	}
}
