# Google Cloud Secret Manager: versioned storage for database credentials and JDBC DSN
resource "google_secret_manager_secret" "db_admin_password" {
  count     = var.deploy_mode == "gke" ? 1 : 0
  secret_id = "settlebook-db-admin-password"
  labels    = local.common_labels
  replication {
    auto {}
  }
  depends_on = [google_project_service.required]
}

resource "google_secret_manager_secret_version" "db_admin_password" {
  count       = var.deploy_mode == "gke" ? 1 : 0
  secret      = google_secret_manager_secret.db_admin_password[0].id
  secret_data = random_password.db_admin_password[0].result
}

resource "google_secret_manager_secret" "db_app_password" {
  count     = var.deploy_mode == "gke" ? 1 : 0
  secret_id = "settlebook-db-app-password"
  labels    = local.common_labels
  replication {
    auto {}
  }
  depends_on = [google_project_service.required]
}

resource "google_secret_manager_secret_version" "db_app_password" {
  count       = var.deploy_mode == "gke" ? 1 : 0
  secret      = google_secret_manager_secret.db_app_password[0].id
  secret_data = random_password.db_app_password[0].result
}

resource "google_secret_manager_secret" "datasource_url" {
  count     = var.deploy_mode == "gke" ? 1 : 0
  secret_id = "settlebook-datasource-url"
  labels    = local.common_labels
  replication {
    auto {}
  }
  depends_on = [google_project_service.required]
}

resource "google_secret_manager_secret_version" "datasource_url" {
  count       = var.deploy_mode == "gke" ? 1 : 0
  secret      = google_secret_manager_secret.datasource_url[0].id
  secret_data = "jdbc:postgresql://${google_sql_database_instance.postgres[0].private_ip_address}:5432/settlebook_settlement?sslmode=require"
}

# Neon Serverless PostgreSQL secret containers (values are injected out-of-band via `gcloud secrets versions add` so Terraform state never stores external DB credentials)
resource "google_secret_manager_secret" "neon_datasource_url" {
  count     = var.deploy_mode == "serverless" ? 1 : 0
  secret_id = "settlebook-neon-datasource-url"
  labels    = local.common_labels
  replication {
    auto {}
  }
  depends_on = [google_project_service.required]
}

resource "google_secret_manager_secret" "neon_admin_user" {
  count     = var.deploy_mode == "serverless" ? 1 : 0
  secret_id = "settlebook-neon-admin-user"
  labels    = local.common_labels
  replication {
    auto {}
  }
  depends_on = [google_project_service.required]
}

resource "google_secret_manager_secret" "neon_admin_password" {
  count     = var.deploy_mode == "serverless" ? 1 : 0
  secret_id = "settlebook-neon-admin-password"
  labels    = local.common_labels
  replication {
    auto {}
  }
  depends_on = [google_project_service.required]
}

resource "google_secret_manager_secret" "neon_app_password" {
  count     = var.deploy_mode == "serverless" ? 1 : 0
  secret_id = "settlebook-neon-app-password"
  labels    = local.common_labels
  replication {
    auto {}
  }
  depends_on = [google_project_service.required]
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
