output "deploy_mode" {
  value = var.deploy_mode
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
  value = try(google_sql_database_instance.postgres[0].connection_name, null)
}

output "cloud_sql_private_ip" {
  value = try(google_sql_database_instance.postgres[0].private_ip_address, null)
}

output "api_runtime_service_account" {
  value = google_service_account.api_runtime.email
}

output "edge_runtime_service_account" {
  value = try(google_service_account.edge_runtime[0].email, null)
}

output "github_wif_provider" {
  value = google_iam_workload_identity_pool_provider.github.name
}

output "github_deployer_service_account" {
  value = google_service_account.ci_deployer.email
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
  value = compact([
    try(google_secret_manager_secret.db_admin_password[0].secret_id, ""),
    try(google_secret_manager_secret.db_app_password[0].secret_id, ""),
    try(google_secret_manager_secret.datasource_url[0].secret_id, ""),
    try(google_secret_manager_secret.neon_datasource_url[0].secret_id, ""),
    try(google_secret_manager_secret.neon_admin_user[0].secret_id, ""),
    try(google_secret_manager_secret.neon_admin_password[0].secret_id, ""),
    try(google_secret_manager_secret.neon_app_password[0].secret_id, ""),
    google_secret_manager_secret.jwt_private_key.secret_id,
    google_secret_manager_secret.jwt_public_key.secret_id,
  ])
}
