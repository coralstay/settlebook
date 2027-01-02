# ---
# title: infra/terraform/tests/gcp_stack
# description: 'Settlebook Google Cloud Platform Terraform 오프라인 목(mock) 단위 테스트 — 서버리스 비용 게이트·내부 격리·GKE 토글·음성 경계 검증'
# authors: [coralstay]
# license: Apache-2.0
# status: draft
# created_date: '2026-12-18'
# updated_date: '2026-12-28'
# ---
# [왜] 클라우드 자격 증명이나 실제 과금 없이 deploy_mode 토글(serverless/gke), Cloud Run 0대 축소·내부 전용 격리,
#   Cloud SQL 비공개·시점 복구·연결 예산, 드리프트 감지 최소 읽기 권한, 잘못된 변수 입력 차단을 CI마다 자동 검증한다.
# [동작] Terraform 1.10+ mock_provider와 override_data로 5가지 시나리오(정상 3종 + expect_failures 음성 2종)의 plan 결과를 단언한다.
# [확인] terraform -chdir=infra/terraform test 및 .github/workflows/ci.yml 통과로 검증한다.
# [한계] 실제 GCP API 권한·할당량·라이브 HTTPS 응답은 drift-check.yml과 scripts/ops/check_deploy_status.py가 검증한다.

mock_provider "google" {}
mock_provider "google-beta" {}
mock_provider "random" {}
mock_provider "tls" {}

override_data {
  target = data.google_project.current
  values = {
    number = "521402389757"
  }
}

override_resource {
  target          = google_service_account.ci_drift_readonly
  override_during = plan
  values = {
    email = "settlebook-ci-drift-ro@settlebook-test.iam.gserviceaccount.com"
    name  = "projects/settlebook-test/serviceAccounts/settlebook-ci-drift-ro@settlebook-test.iam.gserviceaccount.com"
  }
}

override_resource {
  target          = google_compute_security_policy.settlebook_waf
  override_during = plan
  values = {
    id = "projects/settlebook-test/global/securityPolicies/settlebook-waf-policy"
  }
}

override_resource {
  target          = google_sql_database_instance.postgres
  override_during = plan
  values = {
    private_ip_address = "10.50.0.10"
  }
}

override_resource {
  target          = google_service_account.pubsub_push_invoker
  override_during = plan
  values = {
    email = "settlebook-pubsub-push@settlebook-test.iam.gserviceaccount.com"
    name  = "projects/settlebook-test/serviceAccounts/settlebook-pubsub-push@settlebook-test.iam.gserviceaccount.com"
  }
}

variables {
  project_id = "settlebook-test"
  region     = "asia-northeast3"
}

run "serverless_defaults_and_isolation" {
  command = plan

  assert {
    condition = (
      length(google_cloud_run_v2_service.web) == 1
      && length(google_cloud_run_v2_service.api) == 1
      && length(google_cloud_run_v2_service.simulator) == 1
      && length(google_container_cluster.autopilot) == 0
      && length(google_compute_global_address.ingress_ip) == 0
      && length(google_compute_security_policy.settlebook_waf) == 0
      && length(google_pubsub_topic.vouchers_created) == 0
      && length(google_pubsub_topic.webhooks_raw) == 1
      && length(google_pubsub_topic.webhooks_raw_dlt) == 1
      && length(google_pubsub_subscription.webhooks_raw_push) == 1
      && length(google_pubsub_subscription.webhooks_raw_dlt_sub) == 1
      && length(google_service_account.pubsub_push_invoker) == 1
      && one([for e in google_cloud_run_v2_service.web[0].template[0].containers[0].env : e.value if e.name == "WEBHOOK_PUBSUB_INGEST_ENABLED"]) == "true"
      && one([for e in google_cloud_run_v2_service.api[0].template[0].containers[0].env : e.value if e.name == "SETTLEBOOK_PUBSUB_PUSH_AUTH_MODE"]) == "google_oidc"
    )
    error_message = "기본 deploy_mode=serverless는 Cloud Run 3종과 $0/mo 원시 웹훅 Pub/Sub 버퍼(토픽·DLT·OIDC Push)만 생성하고 GKE·고정 IP·WAF·GKE 전표 Pub/Sub은 만들지 않아야 합니다."
  }

  assert {
    condition = (
      google_cloud_run_v2_service.web[0].ingress == "INGRESS_TRAFFIC_ALL"
      && google_cloud_run_v2_service.api[0].ingress == "INGRESS_TRAFFIC_INTERNAL_ONLY"
      && google_cloud_run_v2_service.simulator[0].ingress == "INGRESS_TRAFFIC_INTERNAL_ONLY"
    )
    error_message = "settlebook-web만 공개(ALL)이고 settlebook-api·external-simulator는 내부 전용(INTERNAL_ONLY)이어야 합니다."
  }

  assert {
    condition = (
      google_cloud_run_v2_service.web[0].template[0].scaling[0].min_instance_count == 0
      && google_cloud_run_v2_service.api[0].template[0].scaling[0].min_instance_count == 0
      && google_cloud_run_v2_service.simulator[0].template[0].scaling[0].min_instance_count == 0
      && google_cloud_run_v2_service.api[0].template[0].scaling[0].max_instance_count <= 2
      && google_cloud_run_v2_service.api[0].template[0].max_instance_request_concurrency == 16
      && google_cloud_run_v2_service.web[0].template[0].containers[0].resources[0].cpu_idle
      && google_cloud_run_v2_service.api[0].template[0].containers[0].resources[0].cpu_idle
      && google_cloud_run_v2_service.simulator[0].template[0].containers[0].resources[0].cpu_idle
    )
    error_message = "Cloud Run 3종은 모두 min_instance_count=0, cpu_idle=true, max<=2 비용 게이트를 지켜야 합니다."
  }

  assert {
    condition = (
      google_sql_database_instance.postgres.settings[0].tier == "db-f1-micro"
      && google_sql_database_instance.postgres.settings[0].availability_type == "ZONAL"
      && !google_sql_database_instance.postgres.settings[0].ip_configuration[0].ipv4_enabled
      && google_sql_database_instance.postgres.settings[0].ip_configuration[0].ssl_mode == "ENCRYPTED_ONLY"
      && google_sql_database_instance.postgres.settings[0].backup_configuration[0].point_in_time_recovery_enabled
      && google_sql_database_instance.postgres.settings[0].disk_size <= 20
      && google_sql_database_instance.postgres.settings[0].disk_autoresize_limit <= 20
      && !google_sql_database_instance.postgres.deletion_protection
      && one([for e in google_cloud_run_v2_service.api[0].template[0].containers[0].env : e.value if e.name == "OTEL_TRACING_PROBABILITY"]) == "0.1"
      && one([for e in google_cloud_run_v2_service.api[0].template[0].containers[0].env : e.value if e.name == "SETTLEBOOK_SECURITY_PUBLIC_DOCS_ENABLED"]) == "true"
      && one([for e in google_cloud_run_v2_service.web[0].template[0].containers[0].env : e.value if e.name == "SIM_MUTATION_REQUIRE_AUTH"]) == "true"
    )
    error_message = "Cloud SQL 불변식(db-f1-micro·ZONAL·비공개·TLS·PITR·20GB·deletion_protection 기본 false)과 Cloud Run SRE 환경변수(OTEL 0.1·SIM_MUTATION_REQUIRE_AUTH=true)를 지켜야 합니다."
  }

  assert {
    condition = (
      google_cloud_run_v2_service.web[0].template[0].session_affinity
      && length(google_monitoring_alert_policy.cloudrun_5xx_spike) == 1
      && length(google_monitoring_alert_policy.cloudrun_high_latency) == 1
      && length(google_monitoring_alert_policy.erp_circuit_breaker_open) == 1
      && length(google_monitoring_alert_policy.api_severe_errors) == 1
      && length(google_monitoring_alert_policy.auth_security_anomalies) == 1
      && length(google_monitoring_alert_policy.cache_hit_ratio_degraded) == 1
      && length(google_monitoring_alert_policy.cloudrun_scaleout_pressure) == 1
      && length(google_logging_metric.erp_circuit_breaker_events) == 1
      && length(google_logging_metric.api_severe_errors) == 1
      && length(google_logging_metric.auth_security_anomalies) == 1
      && length(google_logging_metric.cache_hit_ratio_degraded) == 1
      && length(google_compute_url_map.frontend_cdn) == 0
      && length(google_storage_bucket.frontend_static_assets) == 0
      && length(google_compute_global_forwarding_rule.frontend_cdn_https) == 0
      && length(google_secret_manager_secret_iam_member.api_secret_accessor) == 6
      && length(google_secret_manager_secret_iam_member.ci_drift_secret_versions) == 6
      && anytrue([for e in google_cloud_run_v2_service.api[0].template[0].containers[0].env : e.name == "SETTLEBOOK_SECURITY_WEBHOOK_ENCRYPTION_KEY_BASE64"])
      && length(google_monitoring_dashboard.settlebook_ops) == 1
      && length(google_monitoring_notification_channel.email) == 0
      && length(google_monitoring_notification_channel.webhook) == 0
      && length(google_monitoring_alert_policy.gke_container_restarts) == 0
      && contains(keys(google_project_iam_member.ci_drift_readonly_roles), "roles/logging.viewer")
      && contains(keys(google_project_iam_member.ci_drift_readonly_roles), "roles/memorystore.viewer")
      && contains(keys(google_project_iam_member.ci_drift_readonly_roles), "roles/networkconnectivity.viewer")
      && contains(keys(google_project_iam_member.ci_drift_readonly_roles), "roles/pubsub.viewer")
      && contains(keys(google_service_account_iam_member.github_wif_drift_workflow_bindings), "terraform-ref-rollback.yml")
      && length([for f in google_sql_database_instance.postgres.settings[0].database_flags : f if f.name == "statement_timeout"]) == 0
      && length([for f in google_sql_database_instance.postgres.settings[0].database_flags : f if f.name == "lock_timeout" && f.value == "5000"]) == 1
      && length([for f in google_sql_database_instance.postgres.settings[0].database_flags : f if f.name == "idle_in_transaction_session_timeout" && f.value == "30000"]) == 1
      && length([for p in google_artifact_registry_repository.docker.cleanup_policies : p if p.action == "KEEP"]) >= 1
      && length([for p in google_artifact_registry_repository.docker.cleanup_policies : p if p.action == "DELETE"]) >= 1
      && alltrue([for p in google_artifact_registry_repository.docker.cleanup_policies : p.most_recent_versions[0].keep_count <= 5 if p.action == "KEEP"])
    )
    error_message = "서버리스 모드에서는 웹 세션 고정, Cloud Monitoring 경보 6종·로그 메트릭 2종·대시보드 1종, ci_drift_readonly logging.viewer, Artifact Registry 정리 정책이 활성화되어야 합니다."
  }

  assert {
    condition = (
      google_service_account.api_runtime.account_id != google_service_account.ci_deployer.account_id
      && google_service_account.web_runtime[0].account_id != google_service_account.api_runtime.account_id
      && google_service_account.sim_runtime[0].account_id != google_service_account.api_runtime.account_id
      && google_service_account.ci_deployer.account_id != google_service_account.ci_rollback_watchdog.account_id
      && google_service_account.ci_deployer.account_id != google_service_account.ci_drift_readonly.account_id
      && google_service_account.ci_rollback_watchdog.account_id != google_service_account.ci_drift_readonly.account_id
      && lookup(google_iam_workload_identity_pool_provider.github.attribute_mapping, "attribute.job_workflow_ref", "") == "assertion.job_workflow_ref"
      && strcontains(lookup(google_iam_workload_identity_pool_provider.github.attribute_mapping, "attribute.repo_env", ""), "has(assertion.environment)")
      && !contains(google_project_iam_custom_role.cloudrun_traffic_operator[0].permissions, "run.services.delete")
      && !contains(google_project_iam_custom_role.cloudrun_traffic_operator[0].permissions, "run.services.create")
      && !contains(google_project_iam_custom_role.cloudrun_traffic_operator[0].permissions, "run.services.setIamPolicy")
      && length(google_storage_bucket_iam_member.ci_tfstate_reader) == 0
      && length(google_billing_budget.monthly_guard) == 0
    )
    error_message = "배포·롤백/워치독·읽기전용 드리프트 서비스 계정 3종과 런타임 계정이 분리되어야 하며, 롤백 사용자 지정 역할은 생성/삭제/IAM 변조 권한을 포함하지 않아야 합니다."
  }
}

run "billing_budget_and_drift_tfstate_iam" {
  command = plan

  variables {
    billing_account_id    = "011993-8376E4-60BCF2"
    budget_currency       = "KRW"
    monthly_budget_amount = 15000
    tfstate_bucket        = "settlebook-test-tfstate"
  }

  assert {
    condition = (
      length(google_billing_budget.monthly_guard) == 1
      && google_billing_budget.monthly_guard[0].budget_filter[0].credit_types_treatment == "INCLUDE_ALL_CREDITS"
      && google_billing_budget.monthly_guard[0].amount[0].specified_amount[0].currency_code == "KRW"
      && google_billing_budget.monthly_guard[0].amount[0].specified_amount[0].units == "15000"
      && length(google_billing_account_iam_member.ci_billing_viewer) == 1
      && google_billing_account_iam_member.ci_billing_viewer[0].role == "roles/billing.viewer"
      && strcontains(google_billing_account_iam_member.ci_billing_viewer[0].member, google_service_account.ci_drift_readonly.account_id)
      && length(google_storage_bucket_iam_member.ci_tfstate_reader) == 1
      && google_storage_bucket_iam_member.ci_tfstate_reader[0].role == "roles/storage.objectViewer"
      && strcontains(google_storage_bucket_iam_member.ci_tfstate_reader[0].member, google_service_account.ci_drift_readonly.account_id)
    )
    error_message = "결제 계정과 상태 버킷 지정 시 예산 경보(INCLUDE_ALL_CREDITS)와 드리프트 전용 계정(ci_drift_readonly)의 읽기 전용 권한이 생성되어야 합니다."
  }
}

run "gke_mode_toggle" {
  command = plan

  variables {
    deploy_mode = "gke"
  }

  assert {
    condition = (
      length(google_container_cluster.autopilot) == 1
      && length(google_compute_subnetwork.gke_subnet) == 1
      && length(google_compute_global_address.ingress_ip) == 1
      && length(google_compute_security_policy.settlebook_waf) == 1
      && length(google_pubsub_topic.vouchers_created) == 1
      && length(google_cloud_run_v2_service.web) == 0
      && length(google_cloud_run_v2_service.api) == 0
      && length(google_cloud_run_v2_service.simulator) == 0
    )
    error_message = "deploy_mode=gke 토글 시 GKE·서브넷·WAF·Pub/Sub이 생성되고 Cloud Run은 0개여야 합니다."
  }
}

run "reject_excessive_cloud_run_max_instances" {
  command = plan

  variables {
    cloud_run_max_instances = 5
  }

  expect_failures = [
    var.cloud_run_max_instances,
  ]
}

run "reject_excessive_api_max_concurrency" {
  command = plan

  variables {
    api_max_concurrency = 80
  }

  expect_failures = [
    var.api_max_concurrency,
  ]
}

run "monitoring_notification_channels_and_budget_routing" {
  command = plan

  variables {
    billing_account_id    = "011993-8376E4-60BCF2"
    budget_currency       = "KRW"
    monthly_budget_amount = 15000
    alert_email           = "ops@example.com"
    alert_webhook_url     = "https://hooks.example.com/services/settlebook"
  }

  assert {
    condition = (
      length(google_monitoring_notification_channel.email) == 1
      && google_monitoring_notification_channel.email[0].type == "email"
      && length(google_monitoring_notification_channel.webhook) == 1
      && google_monitoring_notification_channel.webhook[0].type == "webhook_tokenauth"
      && length(google_monitoring_alert_policy.cloudrun_5xx_spike[0].notification_channels) == 2
      && length(google_monitoring_alert_policy.cloudsql_disk_and_connections.notification_channels) == 2
      && length(google_billing_budget.monthly_guard[0].all_updates_rule) == 1
    )
    error_message = "alert_email과 alert_webhook_url 지정 시 알림 채널 2종이 생성되어 모든 경보 정책과 예산 규칙에 연결되어야 합니다."
  }
}

run "reject_plaintext_alert_webhook_url" {
  command = plan

  variables {
    alert_webhook_url = "http://insecure.example.com/hook"
  }

  expect_failures = [
    var.alert_webhook_url,
  ]
}

run "reject_unknown_deploy_mode" {
  command = plan

  variables {
    deploy_mode = "unknown_mode"
  }

  expect_failures = [
    var.deploy_mode,
  ]
}

run "prod_cutover_toggles_and_simulator_alert_exclusion" {
  command = plan

  variables {
    enable_demo_profile           = false
    cloud_run_deletion_protection = true
    enable_otlp_export            = true
    otlp_endpoint_url             = "https://otel.customer.example"
    erp_base_url                  = "https://erp.customer.example"
    restrict_internal_run_invoker = true
  }

  assert {
    condition = (
      one([for e in google_cloud_run_v2_service.api[0].template[0].containers[0].env : e.value if e.name == "SPRING_PROFILES_ACTIVE"]) == "serverless"
      && one([for e in google_cloud_run_v2_service.api[0].template[0].containers[0].env : e.value if e.name == "SETTLEBOOK_SECURITY_PUBLIC_DOCS_ENABLED"]) == "false"
      && one([for e in google_cloud_run_v2_service.api[0].template[0].containers[0].env : e.value if e.name == "MANAGEMENT_OTLP_METRICS_EXPORT_ENABLED"]) == "true"
      && one([for e in google_cloud_run_v2_service.api[0].template[0].containers[0].env : e.value if e.name == "MANAGEMENT_TRACING_EXPORT_ENABLED"]) == "true"
      && one([for e in google_cloud_run_v2_service.api[0].template[0].containers[0].env : e.value if e.name == "MANAGEMENT_OTLP_METRICS_EXPORT_URL"]) == "https://otel.customer.example/v1/metrics"
      && one([for e in google_cloud_run_v2_service.api[0].template[0].containers[0].env : e.value if e.name == "MANAGEMENT_OPENTELEMETRY_TRACING_EXPORT_OTLP_ENDPOINT"]) == "https://otel.customer.example/v1/traces"
      && one([for e in google_cloud_run_v2_service.simulator[0].template[0].containers[0].env : e.value if e.name == "MANAGEMENT_OTLP_METRICS_EXPORT_ENABLED"]) == "true"
      && one([for e in google_cloud_run_v2_service.simulator[0].template[0].containers[0].env : e.value if e.name == "MANAGEMENT_OTLP_METRICS_EXPORT_URL"]) == "https://otel.customer.example/v1/metrics"
      && one([for e in google_cloud_run_v2_service.simulator[0].template[0].containers[0].env : e.value if e.name == "SIMULATOR_INTERNAL_IAM_AUTH_ENABLED"]) == "true"
      && length(google_compute_router.run_nat_router) == 1
      && length(google_compute_router_nat.run_egress_nat) == 1
      && google_cloud_run_v2_service.web[0].deletion_protection
      && google_cloud_run_v2_service.api[0].deletion_protection
      && google_cloud_run_v2_service.simulator[0].deletion_protection
    )
    error_message = "상용 전환 토글 활성화 시 non-demo serverless 프로필, OTLP 엔드포인트, 외부 ERP용 Cloud NAT, Cloud Run 3종 삭제 보호가 모두 적용되어야 합니다."
  }

  assert {
    condition = (
      google_cloud_run_v2_service_iam_member.api_internal_invoker[0].member != "allUsers"
      && length(google_cloud_run_v2_service_iam_member.api_internal_invoker_sim) == 1
      && google_cloud_run_v2_service_iam_member.simulator_internal_invoker[0].member != "allUsers"
      && length(google_cloud_run_v2_service_iam_member.simulator_internal_invoker_api) == 1
      && one([for e in google_cloud_run_v2_service.web[0].template[0].containers[0].env : e.value if e.name == "INTERNAL_IAM_AUTH_ENABLED"]) == "true"
      && strcontains(google_monitoring_alert_policy.cloudrun_5xx_spike[0].conditions[0].condition_threshold[0].filter, "service_name != \"external-simulator\"")
      && strcontains(google_monitoring_alert_policy.cloudrun_high_latency[0].conditions[0].condition_threshold[0].filter, "service_name != \"external-simulator\"")
    )
    error_message = "restrict_internal_run_invoker=true 시 allUsers 대신 서비스 계정 IAM 바인딩(api<->simulator 포함)이 적용되고, 5xx·지연 경보는 external-simulator를 제외해야 합니다."
  }
}

run "optional_frontend_cdn_tier1_toggle" {
  command = plan

  variables {
    enable_frontend_cdn = true
    frontend_cdn_host   = "cdn.settlebook.example"
  }

  assert {
    condition = (
      length(google_storage_bucket.frontend_static_assets) == 1
      && google_storage_bucket.frontend_static_assets[0].uniform_bucket_level_access
      && length(google_compute_backend_bucket.frontend_static_cdn) == 1
      && google_compute_backend_bucket.frontend_static_cdn[0].enable_cdn
      && google_compute_backend_bucket.frontend_static_cdn[0].cdn_policy[0].cache_mode == "USE_ORIGIN_HEADERS"
      && length(google_compute_backend_service.web_cdn_origin) == 1
      && google_compute_backend_service.web_cdn_origin[0].enable_cdn
      && google_compute_backend_service.web_cdn_origin[0].cdn_policy[0].cache_mode == "USE_ORIGIN_HEADERS"
      && !google_compute_backend_service.web_cdn_origin[0].cdn_policy[0].cache_key_policy[0].include_query_string
      && length(google_compute_url_map.frontend_cdn) == 1
      && length(google_compute_global_address.frontend_cdn_ip) == 1
      && length(google_compute_managed_ssl_certificate.frontend_cdn_cert) == 1
      && length(google_compute_target_https_proxy.frontend_cdn_proxy) == 1
      && length(google_compute_global_forwarding_rule.frontend_cdn_https) == 1
      && google_compute_ssl_policy.frontend_cdn_tls[0].min_tls_version == "TLS_1_2"
      && google_storage_bucket_iam_member.ci_deployer_static_writer[0].role == "roles/storage.objectUser"
      && length(google_storage_bucket_iam_member.ci_drift_readonly_static_viewer) == 1
      && one([for e in google_cloud_run_v2_service.api[0].template[0].containers[0].env : e.value if e.name == "SETTLEBOOK_CACHE_CDN_PROVIDER"]) == "cloud_cdn"
      && one([for e in google_cloud_run_v2_service.api[0].template[0].containers[0].env : e.value if e.name == "SETTLEBOOK_CACHE_CDN_URL_MAP"]) == "settlebook-frontend-cdn-map"
      && one([for e in google_cloud_run_v2_service.api[0].template[0].containers[0].env : e.value if e.name == "SETTLEBOOK_CACHE_CDN_HOST"]) == "cdn.settlebook.example"
      && one([for e in google_cloud_run_v2_service.web[0].template[0].containers[0].env : e.value if e.name == "NEXT_PUBLIC_CDN_ASSET_PREFIX"]) == "https://cdn.settlebook.example"
      && contains(google_project_iam_custom_role.cdn_cache_invalidator[0].permissions, "compute.urlMaps.invalidateCache")
      && !contains(google_project_iam_custom_role.cdn_cache_invalidator[0].permissions, "compute.urlMaps.delete")
    )
    error_message = "enable_frontend_cdn=true 시 USE_ORIGIN_HEADERS, 쿼리 스트링 캐시 키 제외, HTTPS 프런트엔드, 최소 권한 objectUser/invalidateCache 및 Cloud Run CDN 환경변수가 구성되어야 합니다."
  }
}

run "reject_malformed_frontend_cdn_host" {
  command = plan

  variables {
    enable_frontend_cdn = true
    frontend_cdn_host   = "..invalid-host.."
  }

  expect_failures = [
    var.frontend_cdn_host,
  ]
}

run "tier1_standard_ha_scale_out_and_valkey" {
  command = plan

  variables {
    capacity_tier                 = "tier1"
    frontend_cdn_host             = "cdn.settlebook.example"
    enable_demo_profile           = false
    restrict_internal_run_invoker = true
    db_deletion_protection        = true
    cloud_run_deletion_protection = true
    monthly_budget_amount         = 400
  }

  assert {
    condition = (
      google_cloud_run_v2_service.api[0].template[0].scaling[0].min_instance_count == 2
      && google_cloud_run_v2_service.api[0].template[0].scaling[0].max_instance_count == 10
      && google_cloud_run_v2_service.api[0].template[0].containers[0].resources[0].limits["cpu"] == "2"
      && google_cloud_run_v2_service.api[0].template[0].containers[0].resources[0].limits["memory"] == "2Gi"
      && !google_cloud_run_v2_service.api[0].template[0].containers[0].resources[0].cpu_idle
      && google_cloud_run_v2_service.web[0].template[0].scaling[0].min_instance_count == 2
      && google_cloud_run_v2_service.web[0].template[0].scaling[0].max_instance_count == 10
      && google_cloud_run_v2_service.web[0].ingress == "INGRESS_TRAFFIC_INTERNAL_LOAD_BALANCER"
      && one([for e in google_cloud_run_v2_service.api[0].template[0].containers[0].env : e.value if e.name == "HIKARI_MAX_POOL_SIZE"]) == "8"
      && one([for e in google_cloud_run_v2_service.api[0].template[0].containers[0].env : e.value if e.name == "SETTLEBOOK_CACHE_L2_PROVIDER"]) == "valkey"
      && one([for e in google_cloud_run_v2_service.api[0].template[0].containers[0].env : e.value if e.name == "SETTLEBOOK_CACHE_L2_CLUSTER_ENABLED"]) == "false"
    )
    error_message = "tier1은 Cloud Run min=2/max=10, 2 vCPU/2 GiB, cpu_idle=false, HIKARI_MAX_POOL_SIZE=8, 중앙 Valkey 단일 계층 환경변수를 구성해야 합니다."
  }

  assert {
    condition = (
      length(google_compute_url_map.frontend_cdn) == 1
      && length(google_compute_security_policy.settlebook_waf) == 1
      && google_compute_backend_service.web_cdn_origin[0].security_policy != null
      && length(google_memorystore_instance.valkey) == 1
      && google_memorystore_instance.valkey[0].engine_version == "VALKEY_8_0"
      && google_memorystore_instance.valkey[0].mode == "CLUSTER_DISABLED"
      && google_memorystore_instance.valkey[0].shard_count == 1
      && google_memorystore_instance.valkey[0].replica_count == 1
      && google_memorystore_instance.valkey[0].engine_configs["maxmemory-policy"] == "volatile-lru"
      && google_memorystore_instance.valkey[0].transit_encryption_mode == "SERVER_AUTHENTICATION"
      && google_memorystore_instance.valkey[0].zone_distribution_config[0].mode == "MULTI_ZONE"
      && length(google_network_connectivity_service_connection_policy.valkey_psc_policy) == 1
    )
    error_message = "tier1은 Cloud CDN + Cloud Armor 부착 및 Memorystore for Valkey 8.0 MULTI_ZONE HA(volatile-lru, TLS)와 PSC 정책을 생성해야 합니다."
  }

  assert {
    condition = (
      google_sql_database_instance.postgres.settings[0].edition == "ENTERPRISE"
      && google_sql_database_instance.postgres.settings[0].tier == "db-custom-2-8192"
      && google_sql_database_instance.postgres.settings[0].availability_type == "REGIONAL"
      && google_sql_database_instance.postgres.settings[0].disk_size == 100
      && google_sql_database_instance.postgres.settings[0].disk_autoresize_limit == 500
      && length(google_sql_database_instance.postgres_read_pool) == 0
      && length(google_monitoring_alert_policy.cost_scale_down_candidate) == 1
    )
    error_message = "tier1은 Cloud SQL db-custom-2-8192 REGIONAL HA(100~500GB)와 비용 스케일다운 경보를 생성하고 Read Pool은 비활성으로 유지해야 합니다."
  }
}

run "tier2_enterprise_plus_pooling_read_pool_and_valkey_cluster" {
  command = plan

  variables {
    capacity_tier                    = "tier2"
    frontend_cdn_host                = "cdn.settlebook.example"
    valkey_shard_count_override      = 4
    db_read_pool_node_count_override = 6
    monthly_budget_amount            = 1800
  }

  assert {
    condition = (
      google_cloud_run_v2_service.api[0].template[0].scaling[0].min_instance_count == 4
      && google_cloud_run_v2_service.api[0].template[0].scaling[0].max_instance_count == 30
      && google_cloud_run_v2_service.api[0].template[0].containers[0].resources[0].limits["memory"] == "4Gi"
      && length(google_memorystore_instance.valkey) == 1
      && google_memorystore_instance.valkey[0].mode == "CLUSTER"
      && google_memorystore_instance.valkey[0].shard_count == 4
      && google_memorystore_instance.valkey[0].replica_count == 2
      && one([for e in google_cloud_run_v2_service.api[0].template[0].containers[0].env : e.value if e.name == "SETTLEBOOK_CACHE_L2_CLUSTER_ENABLED"]) == "true"
      && google_sql_database_instance.postgres.settings[0].edition == "ENTERPRISE_PLUS"
      && google_sql_database_instance.postgres.settings[0].tier == "db-perf-optimized-N-4"
      && google_sql_database_instance.postgres.settings[0].availability_type == "REGIONAL"
      && one(google_sql_database_instance.postgres.settings[0].connection_pool_config).connection_pooling_enabled
      && google_sql_database_instance.postgres.settings[0].data_cache_config[0].data_cache_enabled
      && length(google_sql_database_instance.postgres_read_pool) == 1
      && google_sql_database_instance.postgres_read_pool[0].instance_type == "READ_POOL_INSTANCE"
      && google_sql_database_instance.postgres_read_pool[0].node_count == 6
      && !google_sql_database_instance.postgres_read_pool[0].deletion_protection
      && !google_sql_database_instance.postgres_read_pool[0].settings[0].ip_configuration[0].ipv4_enabled
      && strcontains(google_secret_manager_secret_version.datasource_url.secret_data, ":6432/settlebook_settlement?sslmode=require&prepareThreshold=0")
      && strcontains(one([for e in google_cloud_run_v2_service.api[0].template[0].containers[0].env : e.value if e.name == "SPRING_FLYWAY_URL"]), ":5432/settlebook_settlement?sslmode=require")
      && google_cloud_run_v2_service.web[0].ingress == "INGRESS_TRAFFIC_INTERNAL_LOAD_BALANCER"
    )
    error_message = "tier2는 Cloud Run max=30, WAF 전용 LB 인그레스, Valkey CLUSTER(4샤드), Cloud SQL Enterprise Plus 6432 커넥션 풀링·5432 Flyway 분리·Data Cache·비공개 Read Pool(6노드·deletion_protection=false)을 구성해야 합니다."
  }
}

run "safe_compute_scale_down_preserving_disk_size" {
  command = plan

  variables {
    capacity_tier            = "tier1"
    frontend_cdn_host        = "cdn.settlebook.example"
    db_disk_size_gb_override = 200
    monthly_budget_amount    = 400
  }

  assert {
    condition = (
      google_sql_database_instance.postgres.settings[0].tier == "db-custom-2-8192"
      && google_sql_database_instance.postgres.settings[0].disk_size == 200
      && google_sql_database_instance.postgres.settings[0].disk_autoresize_limit == 500
      && length(google_sql_database_instance.postgres_read_pool) == 0
      && google_cloud_run_v2_service.api[0].template[0].scaling[0].max_instance_count == 10
    )
    error_message = "tier2에서 tier1로 비용 스케일다운 시 db_disk_size_gb_override=200을 유지해 디스크 축소 재기동 없이 컴퓨트·Read Pool만 축소할 수 있어야 합니다."
  }
}

run "reject_unknown_capacity_tier" {
  command = plan

  variables {
    capacity_tier = "tier99"
  }

  expect_failures = [
    var.capacity_tier,
  ]
}

run "reject_multi_shard_in_tier1_non_cluster" {
  command = plan

  variables {
    capacity_tier               = "tier1"
    frontend_cdn_host           = "cdn.settlebook.example"
    valkey_shard_count_override = 2
  }

  expect_failures = [
    google_memorystore_instance.valkey,
  ]
}
