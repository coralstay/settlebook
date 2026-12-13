// ---
// title: settlebook-api/config/GcpEmulatorConfig
// description: '로컬 및 테스트 Google Cloud Pub/Sub 에뮬레이터용 익명 자격 증명 설정'
// authors: [coralstay]
// license: Apache-2.0
// status: draft
// created_date: '2026-12-13'
// updated_date: '2026-12-13'
// ---
// [왜] 로컬 개발과 Testcontainers 통합 테스트에서 실제 Google Cloud 서비스 계정 인증 파일 없이
//   Pub/Sub 에뮬레이터에 연결할 수 있어야 한다.
// [동작] spring.cloud.gcp.pubsub.emulator-host 속성이 비어 있지 않은 값을 가질 때만(@ConditionalOnExpression)
//   활성화되어 NoCredentialsProvider.create()를 CredentialsProvider 빈으로 등록하고, dev 프로필에서는
//   로컬 에뮬레이터에 전표 토픽(settlebook.vouchers.created)과 구독(settlebook.vouchers.created.sub)을
//   멱등 생성한다. 운영 Google Kubernetes Engine Autopilot 환경에서는 emulator-host가 선언되지 않으므로
//   기본 워크로드 아이덴티티 자격 증명을 사용한다.
// [확인] M3PubSubEmulatorIntegrationTest에서 PubSubEmulatorContainer와
//   spring.cloud.gcp.pubsub.emulator-host 동적 속성으로 실제 메시지 발행·수신이 검증되었으며,
//   SettlebookApiApplicationTests 및 ArchitectureBoundaryTest로 빈 로딩과 계층 경계가 확인됨.
// [한계] 운영 환경의 실제 Google Cloud 워크로드 아이덴티티 인증 경로는 로컬 테스트가 아니라 실운영
//   Google Kubernetes Engine Autopilot 배포 시점에 최종 검증된다.

package com.settlebook.api.config;

import com.google.api.gax.core.CredentialsProvider;
import com.google.api.gax.core.NoCredentialsProvider;
import com.google.cloud.spring.pubsub.PubSubAdmin;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;

/**
 * Provides anonymous credentials when talking to the local/Testcontainers Google Cloud Pub/Sub Emulator.
 * In production GKE Autopilot, emulator-host is unset and Workload Identity credentials are used.
 */
@Configuration
@ConditionalOnExpression("!'${spring.cloud.gcp.pubsub.emulator-host:}'.isBlank()")
public class GcpEmulatorConfig {

	private static final Logger log = LoggerFactory.getLogger(GcpEmulatorConfig.class);

	@Bean
	CredentialsProvider googleCredentialsProvider() {
		return NoCredentialsProvider.create();
	}

	@Bean
	@Profile("dev")
	@Order(0)
	ApplicationRunner pubSubEmulatorTopicBootstrapper(
		PubSubAdmin pubSubAdmin,
		@Value("${settlebook.pubsub.voucher-subscription:settlebook.vouchers.created.sub}") String subscriptionName
	) {
		return args -> {
			String topicName = "settlebook.vouchers.created";
			if (pubSubAdmin.getTopic(topicName) == null) {
				pubSubAdmin.createTopic(topicName);
				log.info("Bootstrapped local Pub/Sub emulator topic={}", topicName);
			}
			if (pubSubAdmin.getSubscription(subscriptionName) == null) {
				pubSubAdmin.createSubscription(subscriptionName, topicName);
				log.info("Bootstrapped local Pub/Sub emulator subscription={}", subscriptionName);
			}
		};
	}
}
