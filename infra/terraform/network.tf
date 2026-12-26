locals {
  base_gcp_services = [
    "run.googleapis.com",
    "compute.googleapis.com",
    "sqladmin.googleapis.com",
    "servicenetworking.googleapis.com",
    "artifactregistry.googleapis.com",
    "iam.googleapis.com",
    "iamcredentials.googleapis.com",
    "secretmanager.googleapis.com",
    "monitoring.googleapis.com",
    "cloudtrace.googleapis.com",
    "logging.googleapis.com",
  ]
  gke_gcp_services = [
    "container.googleapis.com",
    "pubsub.googleapis.com",
    "config.googleapis.com",
    "cloudbuild.googleapis.com",
    "clouddeploy.googleapis.com",
  ]
  valkey_gcp_services = [
    "memorystore.googleapis.com",
    "networkconnectivity.googleapis.com",
  ]
  common_labels = {
    app         = "settlebook"
    service     = "settlebook"
    environment = "prod"
    managed_by  = "terraform"
  }
}

resource "google_project_service" "required" {
  for_each = toset(concat(
    local.base_gcp_services,
    var.deploy_mode == "gke" ? local.gke_gcp_services : [],
    local.enable_valkey_cache ? local.valkey_gcp_services : [],
  ))

  service            = each.value
  disable_on_destroy = false
}

resource "google_compute_network" "vpc" {
  name                    = "settlebook-vpc"
  auto_create_subnetworks = false
  depends_on              = [google_project_service.required]
}

# $0 Direct VPC Egress subnet for Cloud Run -> private Cloud SQL and internal service-to-service traffic
resource "google_compute_subnetwork" "run_subnet" {
  count                    = var.deploy_mode == "serverless" ? 1 : 0
  name                     = "settlebook-run-subnet"
  region                   = var.region
  network                  = google_compute_network.vpc.id
  ip_cidr_range            = "10.40.0.0/24"
  private_ip_google_access = true
}

resource "google_compute_subnetwork" "gke_subnet" {
  count                    = var.deploy_mode == "gke" ? 1 : 0
  name                     = "settlebook-gke-subnet"
  region                   = var.region
  network                  = google_compute_network.vpc.id
  ip_cidr_range            = "10.10.0.0/20"
  private_ip_google_access = true

  secondary_ip_range {
    range_name    = "gke-pods"
    ip_cidr_range = "10.20.0.0/16"
  }

  secondary_ip_range {
    range_name    = "gke-services"
    ip_cidr_range = "10.30.0.0/20"
  }
}

resource "google_compute_global_address" "private_service_range" {
  name          = "settlebook-private-sql-range"
  purpose       = "VPC_PEERING"
  address_type  = "INTERNAL"
  prefix_length = 20
  network       = google_compute_network.vpc.id
}

resource "google_service_networking_connection" "private_vpc_connection" {
  network                 = google_compute_network.vpc.id
  service                 = "servicenetworking.googleapis.com"
  reserved_peering_ranges = [google_compute_global_address.private_service_range.name]
  depends_on              = [google_project_service.required]
}

# Static global IPv4 for GCE External Application Load Balancer (HTTPS + ManagedCertificate)
resource "google_compute_global_address" "ingress_ip" {
  count        = var.deploy_mode == "gke" ? 1 : 0
  name         = "settlebook-ingress-ip"
  address_type = "EXTERNAL"
  depends_on   = [google_project_service.required]
}

# Modern TLS 1.2+ / TLS 1.3 SSL policy enforced on HTTPS FrontendConfig
resource "google_compute_ssl_policy" "tls_modern" {
  count           = var.deploy_mode == "gke" ? 1 : 0
  name            = "settlebook-tls-policy"
  description     = "Enforce modern TLS 1.2/1.3 ciphers for Settlebook HTTPS Load Balancer"
  profile         = "MODERN"
  min_tls_version = "TLS_1_2"
  depends_on      = [google_project_service.required]
}

# Optional Cloud NAT for serverless Direct VPC Egress (ALL_TRAFFIC) when an external customer ERP URL
# or external OTLP collector endpoint is configured (strictly $0 / 0 resources in Tier 0 default).
resource "google_compute_router" "run_nat_router" {
  count      = var.deploy_mode == "serverless" && (var.erp_base_url != "" || (var.enable_otlp_export && var.otlp_endpoint_url != "")) ? 1 : 0
  name       = "settlebook-run-nat-router"
  region     = var.region
  network    = google_compute_network.vpc.id
  depends_on = [google_project_service.required]
}

resource "google_compute_router_nat" "run_egress_nat" {
  count                              = var.deploy_mode == "serverless" && (var.erp_base_url != "" || (var.enable_otlp_export && var.otlp_endpoint_url != "")) ? 1 : 0
  name                               = "settlebook-run-egress-nat"
  router                             = google_compute_router.run_nat_router[0].name
  region                             = var.region
  nat_ip_allocate_option             = "AUTO_ONLY"
  source_subnetwork_ip_ranges_to_nat = "LIST_OF_SUBNETWORKS"

  subnetwork {
    name                    = google_compute_subnetwork.run_subnet[0].id
    source_ip_ranges_to_nat = ["ALL_IP_RANGES"]
  }

  log_config {
    enable = true
    filter = "ERRORS_ONLY"
  }
}
