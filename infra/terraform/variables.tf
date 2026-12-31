variable "project_id" {
  description = "Google Cloud Platform project ID"
  type        = string
}

variable "region" {
  description = "Google Cloud region (Seoul)"
  type        = string
  default     = "asia-northeast3"
}

variable "deploy_mode" {
  description = "Infrastructure runtime mode: serverless (100% GCP Cloud Run scale-to-zero + Direct VPC Egress + Cloud SQL) or gke (always-on GKE Autopilot + Cloud SQL)"
  type        = string
  default     = "serverless"

  validation {
    condition     = contains(["serverless", "gke"], var.deploy_mode)
    error_message = "deploy_mode must be either 'serverless' or 'gke'."
  }
}

variable "capacity_tier" {
  description = "End-to-end capacity and cost guardrail tier across CDN, Cloud Armor, Cloud Run, Memorystore for Valkey, and Cloud SQL (tier0: <=$10/mo demo; tier1: single-region commercial HA; tier2: Enterprise Plus managed pooling + read pool + Valkey cluster)"
  type        = string
  default     = "tier0"

  validation {
    condition     = contains(["tier0", "tier1", "tier2"], var.capacity_tier)
    error_message = "capacity_tier must be one of 'tier0', 'tier1', or 'tier2'."
  }
}

variable "enable_valkey_cache_override" {
  description = "Optional override to explicitly enable or disable Memorystore for Valkey 8.0 independently of capacity_tier (null follows capacity_tier profile)"
  type        = bool
  default     = null
}

variable "valkey_shard_count_override" {
  description = "Optional Memorystore for Valkey shard count override (1..16) for online horizontal scale-out or scale-in in CLUSTER mode (null follows capacity_tier profile)"
  type        = number
  default     = null

  validation {
    condition     = var.valkey_shard_count_override == null || (var.valkey_shard_count_override >= 1 && var.valkey_shard_count_override <= 16)
    error_message = "valkey_shard_count_override must be null or between 1 and 16."
  }
}

variable "db_disk_size_gb_override" {
  description = "Optional Cloud SQL disk size override in GB (null follows capacity_tier profile; preserve current disk size during compute scale-down to avoid Cloud SQL disk-shrink downtime)"
  type        = number
  default     = null

  validation {
    condition     = var.db_disk_size_gb_override == null || (var.db_disk_size_gb_override >= 20 && var.db_disk_size_gb_override <= 10000)
    error_message = "db_disk_size_gb_override must be null or between 20 and 10000 GB."
  }
}

variable "db_read_pool_node_count_override" {
  description = "Optional Cloud SQL Enterprise Plus Read Pool node count override (0..20) for horizontal read scale-out or scale-in (null follows capacity_tier profile)"
  type        = number
  default     = null

  validation {
    condition     = var.db_read_pool_node_count_override == null || (var.db_read_pool_node_count_override >= 0 && var.db_read_pool_node_count_override <= 20)
    error_message = "db_read_pool_node_count_override must be null or between 0 and 20."
  }
}

variable "cloud_run_max_instances" {
  description = "Upper scaling cap per Cloud Run service under the monthly cost guardrail"
  type        = number
  default     = 2

  validation {
    condition     = var.cloud_run_max_instances >= 1 && var.cloud_run_max_instances <= 3
    error_message = "cloud_run_max_instances must be between 1 and 3."
  }
}

variable "api_max_concurrency" {
  description = "Maximum concurrent requests per settlebook-api Cloud Run instance (aligned to HikariCP pool=4 to prevent head-of-line queuing and trigger clean scale-out)"
  type        = number
  default     = 16

  validation {
    condition     = var.api_max_concurrency >= 4 && var.api_max_concurrency <= 40
    error_message = "api_max_concurrency must be between 4 and 40 to align with HikariCP connection pool sizing."
  }
}

variable "api_image" {
  description = "Initial container image for settlebook-api on Cloud Run (subsequent deploys managed by GitHub Actions)"
  type        = string
  default     = "asia-northeast3-docker.pkg.dev/settlebook-coralstay/settlebook/settlebook-api:v1.0.0"
}

variable "simulator_image" {
  description = "Initial container image for external-simulator on Cloud Run (subsequent deploys managed by GitHub Actions)"
  type        = string
  default     = "asia-northeast3-docker.pkg.dev/settlebook-coralstay/settlebook/external-simulator:v1.0.0"
}

variable "web_image" {
  description = "Initial container image for settlebook-web on Cloud Run (subsequent deploys managed by GitHub Actions)"
  type        = string
  default     = "asia-northeast3-docker.pkg.dev/settlebook-coralstay/settlebook/settlebook-web:v1.0.0"
}

variable "github_repository" {
  description = "GitHub owner/repo permitted to authenticate via Workload Identity Federation"
  type        = string
  default     = "coralstay/settlebook"
}

variable "cluster_name" {
  description = "Google Kubernetes Engine Autopilot cluster name"
  type        = string
  default     = "settlebook-autopilot"
}

variable "db_tier" {
  description = "Cloud SQL PostgreSQL 18 machine tier"
  type        = string
  default     = "db-f1-micro"
}

variable "db_deletion_protection" {
  description = "Protect Cloud SQL PostgreSQL 18 instance against accidental deletion (set true for live customer production)"
  type        = bool
  default     = false
}

variable "otel_tracing_probability" {
  description = "OpenTelemetry W3C trace sampling ratio (0.0..1.0) for Cloud Logging trace correlation across api and simulator"
  type        = string
  default     = "0.1"

  validation {
    condition     = can(tonumber(var.otel_tracing_probability)) && tonumber(var.otel_tracing_probability) >= 0.0 && tonumber(var.otel_tracing_probability) <= 1.0
    error_message = "otel_tracing_probability must be a numeric string between 0.0 and 1.0."
  }
}

variable "sim_mutation_require_auth" {
  description = "Require TENANT_ADMIN or SUPER_ADMIN Bearer JWT verification at settlebook-web proxy for mutating /sim/* requests"
  type        = bool
  default     = true
}

variable "enable_demo_profile" {
  description = "Include the Spring 'demo' profile (LocalDemoDataSeeder) on settlebook-api; set false for live customer production"
  type        = bool
  default     = true
}

variable "cloud_run_deletion_protection" {
  description = "Enable deletion_protection on Cloud Run v2 services (set true for live customer production)"
  type        = bool
  default     = false
}

variable "enable_otlp_export" {
  description = "Enable OpenTelemetry OTLP metric and trace export on Cloud Run api and simulator services"
  type        = bool
  default     = false
}

variable "otlp_endpoint_url" {
  description = "Optional HTTPS/HTTP OpenTelemetry collector base URL used when enable_otlp_export = true (prevents dead localhost:4318 retries on Cloud Run)"
  type        = string
  default     = ""

  validation {
    condition     = var.otlp_endpoint_url == "" || startswith(var.otlp_endpoint_url, "https://") || startswith(var.otlp_endpoint_url, "http://")
    error_message = "otlp_endpoint_url must be empty or start with 'https://' or 'http://'."
  }
}

variable "enable_frontend_cdn" {
  description = "Provision optional Tier 1 Cloud Storage + Cloud CDN edge layer for /_next/static/* and public routes (default false keeps Tier 0 at $0)"
  type        = bool
  default     = false
}

variable "frontend_cdn_host" {
  description = "Optional custom HTTPS FQDN routed by the optional Cloud CDN URL map and managed TLS certificate (empty skips HTTPS LB frontend)"
  type        = string
  default     = ""

  validation {
    condition     = var.frontend_cdn_host == "" || can(regex("^[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+$", var.frontend_cdn_host))
    error_message = "frontend_cdn_host must be empty or a valid DNS fully qualified domain name (e.g. cdn.settlebook.example)."
  }
}

variable "restrict_internal_run_invoker" {
  description = "Restrict internal Cloud Run roles/run.invoker from allUsers to web_runtime/api_runtime service accounts (requires Cloud Run ID token proxy)"
  type        = bool
  default     = false
}

variable "enable_raw_webhook_pubsub_buffer" {
  description = "Provision $0/mo (within 10 GiB/mo free tier) Google Cloud Pub/Sub raw webhook buffer topic, dead-letter topic, and OIDC push subscription so WAS/DB outages incur zero webhook loss"
  type        = bool
  default     = true
}

variable "erp_base_url" {
  description = "Optional customer external ERP HTTPS base URL override; empty uses internal Cloud Run external-simulator with Cloud Run OIDC ID token when restrict_internal_run_invoker is true"
  type        = string
  default     = ""

  validation {
    condition     = var.erp_base_url == "" || startswith(var.erp_base_url, "https://")
    error_message = "erp_base_url must be empty or start with 'https://'."
  }
}

variable "tfstate_bucket" {
  description = "Optional Google Cloud Storage bucket name holding remote Terraform state (grants read-only drift-check access to ci_drift_readonly)"
  type        = string
  default     = ""
}

variable "billing_account_id" {
  description = "Optional Google Cloud billing account ID for monthly budget alert"
  type        = string
  default     = ""
}

variable "budget_currency" {
  description = "Currency code matching the Google Cloud billing account (e.g. KRW or USD)"
  type        = string
  default     = "USD"
}

variable "monthly_budget_amount" {
  description = "Monthly net out-of-pocket spending budget threshold after GCP credits (default $10 USD)"
  type        = number
  default     = 10
}

variable "alert_email" {
  description = "Optional email address for Google Cloud Monitoring and Billing budget alerts (empty disables email channel)"
  type        = string
  default     = ""

  validation {
    condition     = var.alert_email == "" || strcontains(var.alert_email, "@")
    error_message = "alert_email must be empty or a valid email address containing '@'."
  }
}

variable "alert_webhook_url" {
  description = "Optional HTTPS webhook URL compatible with Google Cloud Monitoring webhook_tokenauth JSON payload (empty disables webhook channel)"
  type        = string
  default     = ""
  sensitive   = true

  validation {
    condition     = var.alert_webhook_url == "" || startswith(var.alert_webhook_url, "https://")
    error_message = "alert_webhook_url must be empty or start with 'https://'."
  }
}

variable "authorized_control_plane_cidrs" {
  description = "CIDR blocks authorized to reach the GKE control plane endpoint"
  type = list(object({
    cidr_block   = string
    display_name = string
  }))
  default = [
    {
      cidr_block   = "10.10.0.0/20"
      display_name = "gke-internal-subnet"
    }
  ]
}
