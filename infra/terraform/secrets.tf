# Google Cloud Secret Manager: versioned storage for Cloud SQL credentials and RS256 JWT keys
resource "google_secret_manager_secret" "db_admin_password" {
  secret_id = "settlebook-db-admin-password"
  labels    = local.common_labels
  replication {
    auto {}
  }
  depends_on = [google_project_service.required]
}

resource "google_secret_manager_secret_version" "db_admin_password" {
  secret      = google_secret_manager_secret.db_admin_password.id
  secret_data = random_password.db_admin_password.result
}

resource "google_secret_manager_secret" "db_app_password" {
  secret_id = "settlebook-db-app-password"
  labels    = local.common_labels
  replication {
    auto {}
  }
  depends_on = [google_project_service.required]
}

resource "google_secret_manager_secret_version" "db_app_password" {
  secret      = google_secret_manager_secret.db_app_password.id
  secret_data = random_password.db_app_password.result
}

resource "google_secret_manager_secret" "datasource_url" {
  secret_id = "settlebook-datasource-url"
  labels    = local.common_labels
  replication {
    auto {}
  }
  depends_on = [google_project_service.required]
}

resource "google_secret_manager_secret_version" "datasource_url" {
  secret      = google_secret_manager_secret.datasource_url.id
  secret_data = "jdbc:postgresql://${google_sql_database_instance.postgres.private_ip_address}:5432/settlebook_settlement?sslmode=require"
}

# Persistent RS256 asymmetric RSA keypair for multi-replica JWT signing/verification (OWASP A02)
resource "tls_private_key" "jwt_signing" {
  algorithm = "RSA"
  rsa_bits  = 2048
}

resource "google_secret_manager_secret" "jwt_private_key" {
  secret_id = "settlebook-jwt-private-key"
  labels    = local.common_labels
  replication {
    auto {}
  }
  depends_on = [google_project_service.required]
}

resource "google_secret_manager_secret_version" "jwt_private_key" {
  secret      = google_secret_manager_secret.jwt_private_key.id
  secret_data = tls_private_key.jwt_signing.private_key_pem_pkcs8
}

resource "google_secret_manager_secret" "jwt_public_key" {
  secret_id = "settlebook-jwt-public-key"
  labels    = local.common_labels
  replication {
    auto {}
  }
  depends_on = [google_project_service.required]
}

resource "google_secret_manager_secret_version" "jwt_public_key" {
  secret      = google_secret_manager_secret.jwt_public_key.id
  secret_data = tls_private_key.jwt_signing.public_key_pem
}

resource "google_project_iam_member" "api_secret_accessor" {
  project = var.project_id
  role    = "roles/secretmanager.secretAccessor"
  member  = "serviceAccount:${google_service_account.api_runtime.email}"
}
