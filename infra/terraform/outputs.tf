output "deploy_mode" {
  value = var.deploy_mode
}

output "capacity_tier" {
  value = var.capacity_tier
}

output "effective_api_scaling" {
  value = {
    min_instances       = local.effective_api_min_instances
    max_instances       = local.effective_api_max_instances
    hikari_max_pool     = local.active_capacity_profile.hikari_max_pool_size
    db_connection_limit = local.active_capacity_profile.db_max_connections_budget
    cpu                 = local.active_capacity_profile.api_cpu
    memory              = local.active_capacity_profile.api_memory
    cpu_idle            = local.active_capacity_profile.cpu_idle
  }
}

output "valkey_instance_name" {
  value = try(google_memorystore_instance.valkey[0].name, null)
}

output "valkey_primary_uri" {
  value = local.valkey_primary_uri != "" ? local.valkey_primary_uri : null
}

output "cloud_sql_read_pool_private_ip" {
  value = try(google_sql_database_instance.postgres_read_pool[0].private_ip_address, null)
}

output "cloud_sql_read_pool_node_count" {
  value = local.enable_sql_read_pool ? local.effective_db_read_pool_node_count : 0
}

output "cloud_run_web_url" {
  value = try(google_cloud_run_v2_service.web[0].uri, null)
}

output "cloud_run_api_url" {
  value = try(google_cloud_run_v2_service.api[0].uri, null)
}

output "cloud_run_simulator_url" {
  value = try(google_cloud_run_v2_service.simulator[0].uri, null)
}

output "gke_cluster_name" {
  value = try(google_container_cluster.autopilot[0].name, null)
}

output "artifact_registry_url" {
  value = "${var.region}-docker.pkg.dev/${var.project_id}/${google_artifact_registry_repository.docker.repository_id}"
}

output "cloud_sql_connection_name" {
  value = google_sql_database_instance.postgres.connection_name
}

output "cloud_sql_private_ip" {
  value = google_sql_database_instance.postgres.private_ip_address
}

output "api_runtime_service_account" {
  value = google_service_account.api_runtime.email
}

output "web_runtime_service_account" {
  value = try(google_service_account.web_runtime[0].email, null)
}

output "sim_runtime_service_account" {
  value = try(google_service_account.sim_runtime[0].email, null)
}

output "github_wif_provider" {
  value = google_iam_workload_identity_pool_provider.github.name
}

output "github_deployer_service_account" {
  value = google_service_account.ci_deployer.email
}

output "github_rollback_watchdog_service_account" {
  value = google_service_account.ci_rollback_watchdog.email
}

output "github_drift_readonly_service_account" {
  value = google_service_account.ci_drift_readonly.email
}

output "cloud_armor_policy" {
  value = try(google_compute_security_policy.settlebook_waf[0].name, null)
}

output "ingress_static_ip" {
  value = try(google_compute_global_address.ingress_ip[0].address, null)
}

output "public_https_domain" {
  value = var.deploy_mode == "gke" ? "settlebook.${replace(google_compute_global_address.ingress_ip[0].address, ".", "-")}.sslip.io" : replace(try(google_cloud_run_v2_service.web[0].uri, ""), "https://", "")
}

output "tls_ssl_policy" {
  value = try(google_compute_ssl_policy.tls_modern[0].name, null)
}

output "secret_manager_ids" {
  value = [
    google_secret_manager_secret.db_admin_password.secret_id,
    google_secret_manager_secret.db_app_password.secret_id,
    google_secret_manager_secret.datasource_url.secret_id,
    google_secret_manager_secret.jwt_private_key.secret_id,
    google_secret_manager_secret.jwt_public_key.secret_id,
    google_secret_manager_secret.webhook_encryption_key.secret_id,
  ]
}

output "monitoring_dashboard_id" {
  value = try(google_monitoring_dashboard.settlebook_ops[0].id, null)
}

output "monitoring_notification_channels" {
  value = local.alert_notification_channels
}

output "frontend_cdn_static_bucket" {
  value = try(google_storage_bucket.frontend_static_assets[0].name, null)
}

output "frontend_cdn_url_map" {
  value = try(google_compute_url_map.frontend_cdn[0].name, null)
}

output "frontend_cdn_static_ip" {
  value = try(google_compute_global_address.frontend_cdn_ip[0].address, null)
}
