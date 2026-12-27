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
  deletion_protection = var.db_deletion_protection

  settings {
    edition               = local.effective_db_edition
    tier                  = local.effective_db_tier
    availability_type     = local.effective_db_availability_type
    disk_type             = "PD_SSD"
    disk_size             = local.effective_db_disk_size_gb
    disk_autoresize       = true
    disk_autoresize_limit = local.effective_db_disk_autoresize_limit_gb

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

    dynamic "connection_pool_config" {
      for_each = local.active_capacity_profile.db_connection_pooling ? [1] : []
      content {
        connection_pooling_enabled = true

        flags {
          name  = "max_client_connections"
          value = tostring(local.active_capacity_profile.db_max_connections_budget)
        }
      }
    }

    dynamic "data_cache_config" {
      for_each = local.active_capacity_profile.db_data_cache ? [1] : []
      content {
        data_cache_enabled = true
      }
    }

    insights_config {
      query_insights_enabled  = true
      record_application_tags = true
    }

    # Cloud SQL PostgreSQL 18 supported instance-level timeout flags (statement_timeout is rejected with invalidFlagName
    # at instance scope and is enforced per-role in Flyway V22 ALTER ROLE settlebook_app SET statement_timeout = '15000'
    # and per-transaction in JdbcTenantTransactionExecutor).
    database_flags {
      name  = "lock_timeout"
      value = "5000"
    }
    database_flags {
      name  = "idle_in_transaction_session_timeout"
      value = "30000"
    }
  }

  lifecycle {
    postcondition {
      condition     = !self.settings[0].ip_configuration[0].ipv4_enabled && self.private_ip_address != ""
      error_message = "Cloud SQL must remain private-IP-only (ipv4_enabled = false) with an assigned private IP."
    }

    postcondition {
      condition     = self.settings[0].backup_configuration[0].point_in_time_recovery_enabled
      error_message = "Cloud SQL point-in-time recovery (PITR) must remain enabled for ledger durability."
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

# Optional Tier 2 Enterprise Plus Read Pool (single immutable read endpoint, 2..20 nodes).
# Intended strictly for explicitly designated analytics/closed-history reads (never open financial Read-Your-Writes).
resource "google_sql_database_instance" "postgres_read_pool" {
  count                = local.enable_sql_read_pool ? 1 : 0
  name                 = "settlebook-pg-read-pool-${random_id.sql_suffix.hex}"
  database_version     = "POSTGRES_18"
  region               = var.region
  master_instance_name = google_sql_database_instance.postgres.name
  instance_type        = "READ_POOL_INSTANCE"
  node_count           = local.effective_db_read_pool_node_count
  # Stateless ephemeral read replicas keep deletion_protection = false so tier2 -> tier1 scale-down works without a 2-PR unlock.
  deletion_protection = false

  settings {
    edition               = "ENTERPRISE_PLUS"
    tier                  = local.effective_db_tier
    disk_type             = "PD_SSD"
    disk_size             = local.effective_db_disk_size_gb
    disk_autoresize       = true
    disk_autoresize_limit = local.effective_db_disk_autoresize_limit_gb

    ip_configuration {
      ipv4_enabled    = false
      private_network = google_compute_network.vpc.id
      ssl_mode        = "ENCRYPTED_ONLY"
    }

    connection_pool_config {
      connection_pooling_enabled = true

      flags {
        name  = "max_client_connections"
        value = tostring(local.active_capacity_profile.db_max_connections_budget)
      }
    }

    data_cache_config {
      data_cache_enabled = true
    }

    insights_config {
      query_insights_enabled  = true
      record_application_tags = true
    }

    # Cloud SQL PostgreSQL 18 supported instance-level timeout flags (statement_timeout enforced per-role via Flyway V22).
    database_flags {
      name  = "lock_timeout"
      value = "5000"
    }
    database_flags {
      name  = "idle_in_transaction_session_timeout"
      value = "30000"
    }
  }

  lifecycle {
    postcondition {
      condition     = !self.settings[0].ip_configuration[0].ipv4_enabled && self.private_ip_address != ""
      error_message = "Cloud SQL read pool must remain private-IP-only (ipv4_enabled = false)."
    }
  }

  depends_on = [google_sql_database_instance.postgres]
}
