output "gke_cluster_name" {
  value = google_container_cluster.autopilot.name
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

output "github_wif_provider" {
  value = google_iam_workload_identity_pool_provider.github.name
}

output "github_deployer_service_account" {
  value = google_service_account.ci_deployer.email
}

output "cloud_armor_policy" {
  value = google_compute_security_policy.settlebook_waf.name
}

output "ingress_static_ip" {
  value = google_compute_global_address.ingress_ip.address
}

output "public_https_domain" {
  value = "settlebook.${replace(google_compute_global_address.ingress_ip.address, ".", "-")}.sslip.io"
}

output "tls_ssl_policy" {
  value = google_compute_ssl_policy.tls_modern.name
}

output "secret_manager_ids" {
  value = [
    google_secret_manager_secret.db_admin_password.secret_id,
    google_secret_manager_secret.db_app_password.secret_id,
    google_secret_manager_secret.datasource_url.secret_id,
    google_secret_manager_secret.jwt_private_key.secret_id,
    google_secret_manager_secret.jwt_public_key.secret_id,
  ]
}
