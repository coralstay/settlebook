# Optional Tier 1/Tier 2 Central Valkey Single-Tier Cache Authority (Memorystore for Valkey 8.0)
# and Capacity Tier Profile Single Source of Truth (default: capacity_tier = "tier0" -> $10/month guardrail).
# When capacity_tier = "tier0", enable_valkey_cache = false so zero Memorystore/PSC resources are created ($0).

locals {
  capacity_tier_profiles = {
    tier0 = {
      api_min_instances         = 0
      api_max_instances         = 2
      web_min_instances         = 0
      web_max_instances         = 2
      api_cpu                   = "1"
      api_memory                = "1Gi"
      web_cpu                   = "1"
      web_memory                = "512Mi"
      cpu_idle                  = true
      hikari_max_pool_size      = 4
      enable_cdn                = false
      enable_cloud_armor        = false
      enable_valkey             = false
      valkey_mode               = "CLUSTER_DISABLED"
      valkey_node_type          = "STANDARD_SMALL"
      valkey_shard_count        = 1
      valkey_replica_count      = 1
      db_edition                = "ENTERPRISE"
      db_tier                   = "db-f1-micro"
      db_availability_type      = "ZONAL"
      db_disk_size_gb           = 20
      db_disk_autoresize_limit  = 20
      db_max_connections_budget = 25
      db_connection_pooling     = false
      db_data_cache             = false
      db_read_pool_node_count   = 0
      monthly_cost_ceiling_usd  = 10
    }
    tier1 = {
      api_min_instances         = 2
      api_max_instances         = 10
      web_min_instances         = 2
      web_max_instances         = 10
      api_cpu                   = "2"
      api_memory                = "2Gi"
      web_cpu                   = "1"
      web_memory                = "1Gi"
      cpu_idle                  = false
      hikari_max_pool_size      = 8
      enable_cdn                = true
      enable_cloud_armor        = true
      enable_valkey             = true
      valkey_mode               = "CLUSTER_DISABLED"
      valkey_node_type          = "STANDARD_SMALL"
      valkey_shard_count        = 1
      valkey_replica_count      = 1
      db_edition                = "ENTERPRISE"
      db_tier                   = "db-custom-2-8192"
      db_availability_type      = "REGIONAL"
      db_disk_size_gb           = 100
      db_disk_autoresize_limit  = 500
      db_max_connections_budget = 100
      db_connection_pooling     = false
      db_data_cache             = false
      db_read_pool_node_count   = 0
      monthly_cost_ceiling_usd  = 400
    }
    tier2 = {
      api_min_instances         = 4
      api_max_instances         = 30
      web_min_instances         = 4
      web_max_instances         = 20
      api_cpu                   = "2"
      api_memory                = "4Gi"
      web_cpu                   = "2"
      web_memory                = "2Gi"
      cpu_idle                  = false
      hikari_max_pool_size      = 8
      enable_cdn                = true
      enable_cloud_armor        = true
      enable_valkey             = true
      valkey_mode               = "CLUSTER"
      valkey_node_type          = "HIGHMEM_MEDIUM"
      valkey_shard_count        = 2
      valkey_replica_count      = 2
      db_edition                = "ENTERPRISE_PLUS"
      db_tier                   = "db-perf-optimized-N-4"
      db_availability_type      = "REGIONAL"
      db_disk_size_gb           = 200
      db_disk_autoresize_limit  = 1000
      db_max_connections_budget = 1000
      db_connection_pooling     = true
      db_data_cache             = true
      db_read_pool_node_count   = 2
      monthly_cost_ceiling_usd  = 1800
    }
  }

  active_capacity_profile = local.capacity_tier_profiles[var.capacity_tier]

  effective_api_min_instances = local.active_capacity_profile.api_min_instances
  effective_api_max_instances = (
    var.capacity_tier == "tier0"
    ? var.cloud_run_max_instances
    : local.active_capacity_profile.api_max_instances
  )
  effective_web_min_instances = local.active_capacity_profile.web_min_instances
  effective_web_max_instances = (
    var.capacity_tier == "tier0"
    ? var.cloud_run_max_instances
    : local.active_capacity_profile.web_max_instances
  )

  effective_db_edition           = local.active_capacity_profile.db_edition
  effective_db_availability_type = local.active_capacity_profile.db_availability_type
  effective_db_tier = (
    var.capacity_tier == "tier0"
    ? var.db_tier
    : local.active_capacity_profile.db_tier
  )
  effective_db_disk_size_gb = (
    var.db_disk_size_gb_override != null
    ? var.db_disk_size_gb_override
    : local.active_capacity_profile.db_disk_size_gb
  )
  effective_db_disk_autoresize_limit_gb = max(
    local.effective_db_disk_size_gb,
    local.active_capacity_profile.db_disk_autoresize_limit
  )
  effective_db_read_pool_node_count = (
    var.db_read_pool_node_count_override != null
    ? var.db_read_pool_node_count_override
    : local.active_capacity_profile.db_read_pool_node_count
  )
  enable_sql_read_pool = (
    local.effective_db_edition == "ENTERPRISE_PLUS"
    && local.effective_db_read_pool_node_count > 0
  )

  enable_valkey_cache = (
    var.deploy_mode == "serverless"
    && (
      var.enable_valkey_cache_override != null
      ? var.enable_valkey_cache_override
      : local.active_capacity_profile.enable_valkey
    )
  )
  effective_valkey_shard_count = (
    var.valkey_shard_count_override != null
    ? var.valkey_shard_count_override
    : local.active_capacity_profile.valkey_shard_count
  )
  enable_cloud_armor = (
    var.deploy_mode == "gke"
    || (local.enable_serverless_cdn && local.active_capacity_profile.enable_cloud_armor)
  )

  valkey_expected_connection_type = (
    local.active_capacity_profile.valkey_mode == "CLUSTER"
    ? "CONNECTION_TYPE_DISCOVERY"
    : "CONNECTION_TYPE_PRIMARY"
  )
  valkey_psc_connections = local.enable_valkey_cache ? flatten([
    for ep in try(google_memorystore_instance.valkey[0].endpoints, []) : [
      for conn in try(ep.connections, []) : [
        for psc in try(conn.psc_auto_connection, []) : psc
      ]
    ]
  ]) : []
  valkey_matching_connections = [
    for psc in local.valkey_psc_connections : psc
    if try(psc.connection_type, "") == local.valkey_expected_connection_type
  ]
  valkey_selected_connection = try(
    local.valkey_matching_connections[0],
    local.valkey_psc_connections[0],
    null
  )
  valkey_primary_host = try(local.valkey_selected_connection.ip_address, "")
  valkey_primary_port = try(local.valkey_selected_connection.port, 6379)
  valkey_primary_uri = (
    local.enable_valkey_cache && local.valkey_primary_host != ""
    ? "rediss://${local.valkey_primary_host}:${local.valkey_primary_port}"
    : ""
  )
  valkey_ca_cert_pem = local.enable_valkey_cache ? join("\n", flatten([
    for ca in try(google_memorystore_instance.valkey[0].managed_server_ca, []) : [
      for cert_group in try(ca.ca_certs, []) : try(cert_group.certificates, [])
    ]
  ])) : ""
}

resource "google_compute_subnetwork" "valkey_psc_subnet" {
  count                    = local.enable_valkey_cache ? 1 : 0
  name                     = "settlebook-valkey-psc-subnet"
  region                   = var.region
  network                  = google_compute_network.vpc.id
  ip_cidr_range            = "10.41.0.0/24"
  private_ip_google_access = true

  depends_on = [google_project_service.required]
}

resource "google_network_connectivity_service_connection_policy" "valkey_psc_policy" {
  count         = local.enable_valkey_cache ? 1 : 0
  name          = "settlebook-valkey-psc-policy"
  location      = var.region
  service_class = "gcp-memorystore"
  description   = "Private Service Connect policy authorizing Memorystore for Valkey endpoints inside settlebook-vpc"
  network       = google_compute_network.vpc.id

  psc_config {
    subnetworks = [google_compute_subnetwork.valkey_psc_subnet[0].id]
  }

  depends_on = [google_project_service.required]
}

resource "google_memorystore_instance" "valkey" {
  count                       = local.enable_valkey_cache ? 1 : 0
  instance_id                 = "settlebook-valkey"
  location                    = var.region
  mode                        = local.active_capacity_profile.valkey_mode
  node_type                   = local.active_capacity_profile.valkey_node_type
  shard_count                 = local.effective_valkey_shard_count
  replica_count               = local.active_capacity_profile.valkey_replica_count
  engine_version              = "VALKEY_8_0"
  transit_encryption_mode     = "SERVER_AUTHENTICATION"
  authorization_mode          = "AUTH_DISABLED"
  deletion_protection_enabled = var.db_deletion_protection
  labels                      = local.common_labels

  # CRITICAL: volatile-lru preserves persistent sb:v1:gen:* generation keys while evicting TTL-bound entries only.
  engine_configs = {
    "maxmemory-policy" = "volatile-lru"
  }

  zone_distribution_config {
    mode = "MULTI_ZONE"
  }

  desired_auto_created_endpoints {
    network    = google_compute_network.vpc.id
    project_id = var.project_id
  }

  lifecycle {
    precondition {
      condition     = local.effective_valkey_shard_count == 1 || local.active_capacity_profile.valkey_mode == "CLUSTER"
      error_message = "valkey_shard_count > 1 requires CLUSTER mode (capacity_tier = tier2)."
    }
  }

  depends_on = [
    google_project_service.required,
    google_network_connectivity_service_connection_policy.valkey_psc_policy,
  ]
}
