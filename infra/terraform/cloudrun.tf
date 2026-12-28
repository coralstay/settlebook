# 100% Google Cloud Platform Scale-to-Zero Serverless Stack (default deploy_mode = "serverless")
# Request-based billing on Cloud Run v2 + $0 Direct VPC Egress to private Cloud SQL PostgreSQL 18.
# settlebook-web is the single public HTTPS gateway; settlebook-api & external-simulator stay internal-only.

locals {
  web_hash_host = try(
    replace(trimprefix(google_cloud_run_v2_service.simulator[0].uri, "https://"), "external-simulator-", "settlebook-web-"),
    ""
  )
  web_project_number_host = "settlebook-web-${data.google_project.current.number}.${var.region}.run.app"
  web_cors_base_patterns = local.web_hash_host != "" ? [
    "https://${local.web_hash_host}",
    "https://*---${local.web_hash_host}",
    "https://${local.web_project_number_host}",
    "https://*---${local.web_project_number_host}",
    ] : [
    "https://${local.web_project_number_host}",
    "https://*---${local.web_project_number_host}",
  ]
  web_cors_allowed_origin_patterns = join(",", concat(
    local.web_cors_base_patterns,
    local.enable_serverless_cdn && var.frontend_cdn_host != "" ? ["https://${var.frontend_cdn_host}"] : [],
  ))
  # Lock settlebook-web behind the External HTTPS Load Balancer + Cloud Armor WAF whenever both are enabled.
  effective_web_ingress = (
    local.enable_serverless_cdn_https && local.enable_cloud_armor
    ? "INGRESS_TRAFFIC_INTERNAL_LOAD_BALANCER"
    : "INGRESS_TRAFFIC_ALL"
  )
  normalized_otlp_endpoint = trimsuffix(var.otlp_endpoint_url, "/")
  api_deterministic_url    = "https://settlebook-api-${data.google_project.current.number}.${var.region}.run.app"
}

resource "google_cloud_run_v2_service" "simulator" {
  count               = var.deploy_mode == "serverless" ? 1 : 0
  name                = "external-simulator"
  location            = var.region
  ingress             = "INGRESS_TRAFFIC_INTERNAL_ONLY"
  deletion_protection = var.cloud_run_deletion_protection
  labels              = local.common_labels

  template {
    service_account = google_service_account.sim_runtime[0].email
    timeout         = "60s"

    scaling {
      min_instance_count = 0
      max_instance_count = var.cloud_run_max_instances
    }

    vpc_access {
      network_interfaces {
        network    = google_compute_network.vpc.id
        subnetwork = google_compute_subnetwork.run_subnet[0].id
      }
      egress = "ALL_TRAFFIC"
    }

    containers {
      image = var.simulator_image

      ports {
        container_port = 8081
      }

      resources {
        limits = {
          cpu    = "1"
          memory = "512Mi"
        }
        cpu_idle          = true
        startup_cpu_boost = true
      }

      env {
        name  = "SIMULATOR_TARGET_API_BASE_URL"
        value = local.api_deterministic_url
      }
      env {
        name  = "SIMULATOR_INTERNAL_IAM_AUTH_ENABLED"
        value = tostring(var.restrict_internal_run_invoker)
      }
      env {
        name  = "LOG_STRUCTURED_FORMAT"
        value = "ecs"
      }
      env {
        name  = "OTEL_TRACING_PROBABILITY"
        value = var.otel_tracing_probability
      }
      env {
        name  = "MANAGEMENT_OTLP_METRICS_EXPORT_ENABLED"
        value = tostring(var.enable_otlp_export)
      }
      env {
        name  = "MANAGEMENT_TRACING_EXPORT_ENABLED"
        value = tostring(var.enable_otlp_export)
      }
      dynamic "env" {
        for_each = var.enable_otlp_export && local.normalized_otlp_endpoint != "" ? [
          { name = "MANAGEMENT_OTLP_METRICS_EXPORT_URL", value = "${local.normalized_otlp_endpoint}/v1/metrics" },
          { name = "MANAGEMENT_OPENTELEMETRY_TRACING_EXPORT_OTLP_ENDPOINT", value = "${local.normalized_otlp_endpoint}/v1/traces" },
        ] : []
        content {
          name  = env.value.name
          value = env.value.value
        }
      }

      startup_probe {
        http_get {
          path = "/actuator/health/liveness"
        }
        initial_delay_seconds = 8
        period_seconds        = 5
        failure_threshold     = 18
      }

      liveness_probe {
        http_get {
          path = "/actuator/health/liveness"
        }
      }
    }
  }

  lifecycle {
    ignore_changes = [
      client,
      client_version,
      template[0].revision,
      template[0].containers[0].image,
      scaling,
      traffic,
    ]

    postcondition {
      condition     = self.ingress == "INGRESS_TRAFFIC_INTERNAL_ONLY"
      error_message = "external-simulator must stay INGRESS_TRAFFIC_INTERNAL_ONLY (never publicly exposed)."
    }
  }

  depends_on = [google_project_service.required]
}

resource "google_cloud_run_v2_service_iam_member" "simulator_internal_invoker" {
  count    = var.deploy_mode == "serverless" ? 1 : 0
  project  = google_cloud_run_v2_service.simulator[0].project
  location = google_cloud_run_v2_service.simulator[0].location
  name     = google_cloud_run_v2_service.simulator[0].name
  role     = "roles/run.invoker"
  member   = var.restrict_internal_run_invoker ? "serviceAccount:${google_service_account.web_runtime[0].email}" : "allUsers"
}

resource "google_cloud_run_v2_service_iam_member" "simulator_internal_invoker_api" {
  count    = var.deploy_mode == "serverless" && var.restrict_internal_run_invoker ? 1 : 0
  project  = google_cloud_run_v2_service.simulator[0].project
  location = google_cloud_run_v2_service.simulator[0].location
  name     = google_cloud_run_v2_service.simulator[0].name
  role     = "roles/run.invoker"
  member   = "serviceAccount:${google_service_account.api_runtime.email}"
}

resource "google_cloud_run_v2_service" "api" {
  count               = var.deploy_mode == "serverless" ? 1 : 0
  name                = "settlebook-api"
  location            = var.region
  ingress             = "INGRESS_TRAFFIC_INTERNAL_ONLY"
  deletion_protection = var.cloud_run_deletion_protection
  labels              = local.common_labels

  template {
    service_account                  = google_service_account.api_runtime.email
    timeout                          = "60s"
    max_instance_request_concurrency = var.api_max_concurrency

    scaling {
      min_instance_count = local.effective_api_min_instances
      max_instance_count = local.effective_api_max_instances
    }

    vpc_access {
      network_interfaces {
        network    = google_compute_network.vpc.id
        subnetwork = google_compute_subnetwork.run_subnet[0].id
      }
      egress = "ALL_TRAFFIC"
    }

    containers {
      image = var.api_image

      ports {
        container_port = 8080
      }

      resources {
        limits = {
          cpu    = local.active_capacity_profile.api_cpu
          memory = local.active_capacity_profile.api_memory
        }
        cpu_idle          = local.active_capacity_profile.cpu_idle
        startup_cpu_boost = true
      }

      env {
        name  = "HIKARI_MAX_POOL_SIZE"
        value = tostring(local.active_capacity_profile.hikari_max_pool_size)
      }

      env {
        name  = "SPRING_PROFILES_ACTIVE"
        value = var.enable_demo_profile ? "serverless,demo" : "serverless"
      }
      env {
        name  = "SETTLEBOOK_SECURITY_PUBLIC_DOCS_ENABLED"
        value = var.enable_demo_profile ? "true" : "false"
      }
      env {
        name  = "SETTLEBOOK_ENVIRONMENT"
        value = "prod"
      }
      env {
        name  = "GCP_PROJECT_ID"
        value = var.project_id
      }
      env {
        name  = "SETTLEBOOK_ERP_BASE_URL"
        value = var.erp_base_url != "" ? var.erp_base_url : google_cloud_run_v2_service.simulator[0].uri
      }
      env {
        name  = "SETTLEBOOK_ERP_INTERNAL_IAM_AUTH_ENABLED"
        value = var.restrict_internal_run_invoker && var.erp_base_url == "" ? "true" : "false"
      }
      env {
        name  = "SETTLEBOOK_CORS_ALLOWED_ORIGIN_PATTERNS"
        value = local.web_cors_allowed_origin_patterns
      }
      env {
        name  = "SETTLEBOOK_SECURITY_COOKIE_SECURE"
        value = "true"
      }
      env {
        name  = "SPRING_DATASOURCE_USERNAME"
        value = "settlebook_app"
      }
      env {
        name  = "SPRING_FLYWAY_USER"
        value = "settlebook_admin"
      }
      dynamic "env" {
        for_each = local.active_capacity_profile.db_connection_pooling ? [
          {
            name  = "SPRING_FLYWAY_URL"
            value = "jdbc:postgresql://${google_sql_database_instance.postgres.private_ip_address}:5432/settlebook_settlement?sslmode=require"
          }
        ] : []
        content {
          name  = env.value.name
          value = env.value.value
        }
      }
      env {
        name  = "LOG_STRUCTURED_FORMAT"
        value = "ecs"
      }
      env {
        name  = "OTEL_TRACING_PROBABILITY"
        value = var.otel_tracing_probability
      }
      env {
        name  = "MANAGEMENT_OTLP_METRICS_EXPORT_ENABLED"
        value = tostring(var.enable_otlp_export)
      }
      env {
        name  = "MANAGEMENT_TRACING_EXPORT_ENABLED"
        value = tostring(var.enable_otlp_export)
      }
      dynamic "env" {
        for_each = var.enable_otlp_export && local.normalized_otlp_endpoint != "" ? [
          { name = "MANAGEMENT_OTLP_METRICS_EXPORT_URL", value = "${local.normalized_otlp_endpoint}/v1/metrics" },
          { name = "MANAGEMENT_OPENTELEMETRY_TRACING_EXPORT_OTLP_ENDPOINT", value = "${local.normalized_otlp_endpoint}/v1/traces" },
        ] : []
        content {
          name  = env.value.name
          value = env.value.value
        }
      }
      dynamic "env" {
        for_each = local.enable_serverless_cdn ? [
          { name = "SETTLEBOOK_CACHE_CDN_PROVIDER", value = "cloud_cdn" },
          { name = "SETTLEBOOK_CACHE_CDN_PROJECT_ID", value = var.project_id },
          { name = "SETTLEBOOK_CACHE_CDN_URL_MAP", value = local.frontend_cdn_url_map_name },
          { name = "SETTLEBOOK_CACHE_CDN_HOST", value = var.frontend_cdn_host },
        ] : []
        content {
          name  = env.value.name
          value = env.value.value
        }
      }
      dynamic "env" {
        for_each = local.enable_valkey_cache ? [
          { name = "SETTLEBOOK_CACHE_L2_PROVIDER", value = "valkey" },
          { name = "SETTLEBOOK_CACHE_L2_URI", value = local.valkey_primary_uri },
          { name = "SETTLEBOOK_CACHE_L2_CLUSTER_ENABLED", value = tostring(local.active_capacity_profile.valkey_mode == "CLUSTER") },
          { name = "SETTLEBOOK_CACHE_L2_CA_CERT_PEM", value = local.valkey_ca_cert_pem },
        ] : []
        content {
          name  = env.value.name
          value = env.value.value
        }
      }
      dynamic "env" {
        for_each = local.enable_raw_webhook_pubsub_buffer ? [
          { name = "SETTLEBOOK_PUBSUB_PUSH_AUTH_MODE", value = "google_oidc" },
          { name = "SETTLEBOOK_PUBSUB_PUSH_EXPECTED_SA", value = google_service_account.pubsub_push_invoker[0].email },
          { name = "SETTLEBOOK_PUBSUB_PUSH_EXPECTED_AUDIENCE", value = local.api_deterministic_url },
        ] : []
        content {
          name  = env.value.name
          value = env.value.value
        }
      }

      env {
        name = "SPRING_DATASOURCE_URL"
        value_source {
          secret_key_ref {
            secret  = google_secret_manager_secret.datasource_url.secret_id
            version = "latest"
          }
        }
      }
      env {
        name = "SPRING_DATASOURCE_PASSWORD"
        value_source {
          secret_key_ref {
            secret  = google_secret_manager_secret.db_app_password.secret_id
            version = "latest"
          }
        }
      }
      env {
        name = "SPRING_FLYWAY_PASSWORD"
        value_source {
          secret_key_ref {
            secret  = google_secret_manager_secret.db_admin_password.secret_id
            version = "latest"
          }
        }
      }
      env {
        name = "SETTLEBOOK_SECURITY_JWT_PRIVATE_KEY_PEM"
        value_source {
          secret_key_ref {
            secret  = google_secret_manager_secret.jwt_private_key.secret_id
            version = "latest"
          }
        }
      }
      env {
        name = "SETTLEBOOK_SECURITY_JWT_PUBLIC_KEY_PEM"
        value_source {
          secret_key_ref {
            secret  = google_secret_manager_secret.jwt_public_key.secret_id
            version = "latest"
          }
        }
      }
      env {
        name = "SETTLEBOOK_SECURITY_WEBHOOK_ENCRYPTION_KEY_BASE64"
        value_source {
          secret_key_ref {
            secret  = google_secret_manager_secret.webhook_encryption_key.secret_id
            version = "latest"
          }
        }
      }

      startup_probe {
        http_get {
          path = "/actuator/health/liveness"
        }
        initial_delay_seconds = 10
        period_seconds        = 5
        failure_threshold     = 24
      }

      liveness_probe {
        http_get {
          path = "/actuator/health/liveness"
        }
      }
    }
  }

  lifecycle {
    ignore_changes = [
      client,
      client_version,
      template[0].revision,
      template[0].containers[0].image,
      scaling,
      traffic,
    ]

    precondition {
      condition     = (local.effective_api_max_instances * local.active_capacity_profile.hikari_max_pool_size + 2) <= local.active_capacity_profile.db_max_connections_budget
      error_message = "Cloud Run api max_instances * HikariCP pool + 2 (Flyway/headroom) exceeds active capacity tier Cloud SQL connection budget."
    }

    postcondition {
      condition     = self.ingress == "INGRESS_TRAFFIC_INTERNAL_ONLY"
      error_message = "settlebook-api must stay INGRESS_TRAFFIC_INTERNAL_ONLY (only settlebook-web may be public)."
    }
  }

  depends_on = [
    google_project_service.required,
    google_secret_manager_secret_iam_member.api_secret_accessor,
    google_secret_manager_secret_version.datasource_url,
    google_secret_manager_secret_version.db_app_password,
    google_secret_manager_secret_version.db_admin_password,
    google_secret_manager_secret_version.jwt_private_key,
    google_secret_manager_secret_version.jwt_public_key,
    google_secret_manager_secret_version.webhook_encryption_key,
  ]
}

resource "google_cloud_run_v2_service_iam_member" "api_internal_invoker" {
  count    = var.deploy_mode == "serverless" ? 1 : 0
  project  = google_cloud_run_v2_service.api[0].project
  location = google_cloud_run_v2_service.api[0].location
  name     = google_cloud_run_v2_service.api[0].name
  role     = "roles/run.invoker"
  member   = var.restrict_internal_run_invoker ? "serviceAccount:${google_service_account.web_runtime[0].email}" : "allUsers"
}

resource "google_cloud_run_v2_service_iam_member" "api_internal_invoker_sim" {
  count    = var.deploy_mode == "serverless" && var.restrict_internal_run_invoker ? 1 : 0
  project  = google_cloud_run_v2_service.api[0].project
  location = google_cloud_run_v2_service.api[0].location
  name     = google_cloud_run_v2_service.api[0].name
  role     = "roles/run.invoker"
  member   = "serviceAccount:${google_service_account.sim_runtime[0].email}"
}

resource "google_cloud_run_v2_service_iam_member" "api_internal_invoker_pubsub_push" {
  count    = local.enable_raw_webhook_pubsub_buffer ? 1 : 0
  project  = google_cloud_run_v2_service.api[0].project
  location = google_cloud_run_v2_service.api[0].location
  name     = google_cloud_run_v2_service.api[0].name
  role     = "roles/run.invoker"
  member   = "serviceAccount:${google_service_account.pubsub_push_invoker[0].email}"
}

resource "google_cloud_run_v2_service" "web" {
  count               = var.deploy_mode == "serverless" ? 1 : 0
  name                = "settlebook-web"
  location            = var.region
  ingress             = local.effective_web_ingress
  deletion_protection = var.cloud_run_deletion_protection
  labels              = local.common_labels

  template {
    service_account  = google_service_account.web_runtime[0].email
    timeout          = "60s"
    session_affinity = true

    scaling {
      min_instance_count = local.effective_web_min_instances
      max_instance_count = local.effective_web_max_instances
    }

    vpc_access {
      network_interfaces {
        network    = google_compute_network.vpc.id
        subnetwork = google_compute_subnetwork.run_subnet[0].id
      }
      egress = "ALL_TRAFFIC"
    }

    containers {
      image = var.web_image

      ports {
        container_port = 8080
      }

      resources {
        limits = {
          cpu    = local.active_capacity_profile.web_cpu
          memory = local.active_capacity_profile.web_memory
        }
        cpu_idle          = local.active_capacity_profile.cpu_idle
        startup_cpu_boost = true
      }

      env {
        name  = "INTERNAL_API_URL"
        value = google_cloud_run_v2_service.api[0].uri
      }
      env {
        name  = "INTERNAL_SIM_URL"
        value = google_cloud_run_v2_service.simulator[0].uri
      }
      env {
        name  = "SIM_MUTATION_REQUIRE_AUTH"
        value = tostring(var.sim_mutation_require_auth)
      }
      env {
        name  = "INTERNAL_IAM_AUTH_ENABLED"
        value = tostring(var.restrict_internal_run_invoker)
      }
      dynamic "env" {
        for_each = local.enable_raw_webhook_pubsub_buffer ? [
          { name = "WEBHOOK_PUBSUB_INGEST_ENABLED", value = "true" },
          { name = "GCP_PROJECT_ID", value = var.project_id },
          { name = "WEBHOOK_PUBSUB_TOPIC", value = google_pubsub_topic.webhooks_raw[0].name },
        ] : []
        content {
          name  = env.value.name
          value = env.value.value
        }
      }
      dynamic "env" {
        for_each = local.enable_serverless_cdn && var.frontend_cdn_host != "" ? [
          { name = "NEXT_PUBLIC_CDN_ASSET_PREFIX", value = "https://${var.frontend_cdn_host}" },
        ] : []
        content {
          name  = env.value.name
          value = env.value.value
        }
      }

      startup_probe {
        http_get {
          path = "/healthz"
        }
        initial_delay_seconds = 2
        period_seconds        = 5
        failure_threshold     = 12
      }

      liveness_probe {
        http_get {
          path = "/healthz"
        }
      }
    }
  }

  lifecycle {
    ignore_changes = [
      client,
      client_version,
      template[0].revision,
      template[0].containers[0].image,
      scaling,
      traffic,
    ]

    postcondition {
      condition     = startswith(self.uri, "https://")
      error_message = "settlebook-web Cloud Run gateway must expose an HTTPS endpoint."
    }
  }

  depends_on = [google_project_service.required]
}

resource "google_cloud_run_v2_service_iam_member" "web_public_invoker" {
  count    = var.deploy_mode == "serverless" ? 1 : 0
  project  = google_cloud_run_v2_service.web[0].project
  location = google_cloud_run_v2_service.web[0].location
  name     = google_cloud_run_v2_service.web[0].name
  role     = "roles/run.invoker"
  member   = "allUsers"
}
