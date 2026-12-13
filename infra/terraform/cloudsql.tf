resource "random_id" "sql_suffix" {
  byte_length = 3
}

resource "random_password" "db_admin_password" {
  length  = 24
  special = false
}

resource "random_password" "db_app_password" {
  length  = 24
  special = false
}

resource "google_sql_database_instance" "postgres" {
  name                = "settlebook-pg-${random_id.sql_suffix.hex}"
  database_version    = "POSTGRES_18"
  region              = var.region
  deletion_protection = false

  settings {
    edition           = "ENTERPRISE"
    tier              = var.db_tier
    availability_type = "ZONAL"
    disk_type         = "PD_SSD"
    disk_size         = 20
    disk_autoresize   = true

    ip_configuration {
      ipv4_enabled    = false
      private_network = google_compute_network.vpc.id
      ssl_mode        = "ENCRYPTED_ONLY"
    }

    backup_configuration {
      enabled                        = true
      start_time                     = "18:00"
      point_in_time_recovery_enabled = true
      transaction_log_retention_days = 7
    }

    insights_config {
      query_insights_enabled  = true
      record_application_tags = true
    }
  }

  depends_on = [google_service_networking_connection.private_vpc_connection]
}

resource "google_sql_database" "settlement" {
  name     = "settlebook_settlement"
  instance = google_sql_database_instance.postgres.name
}

resource "google_sql_user" "admin" {
  name     = "settlebook_admin"
  instance = google_sql_database_instance.postgres.name
  password = random_password.db_admin_password.result
}

resource "google_sql_user" "app" {
  name     = "settlebook_app"
  instance = google_sql_database_instance.postgres.name
  password = random_password.db_app_password.result
}
