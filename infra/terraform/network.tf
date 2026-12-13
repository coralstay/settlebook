resource "google_project_service" "required" {
  for_each = toset([
    "container.googleapis.com",
    "sqladmin.googleapis.com",
    "servicenetworking.googleapis.com",
    "pubsub.googleapis.com",
    "artifactregistry.googleapis.com",
    "iam.googleapis.com",
    "iamcredentials.googleapis.com",
    "secretmanager.googleapis.com",
    "monitoring.googleapis.com",
    "cloudtrace.googleapis.com",
    "logging.googleapis.com",
    "config.googleapis.com",
    "cloudbuild.googleapis.com",
    "clouddeploy.googleapis.com"
  ])

  service            = each.value
  disable_on_destroy = false
}

resource "google_compute_network" "vpc" {
  name                    = "settlebook-vpc"
  auto_create_subnetworks = false
  depends_on              = [google_project_service.required]
}

resource "google_compute_subnetwork" "gke_subnet" {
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
  name         = "settlebook-ingress-ip"
  address_type = "EXTERNAL"
  depends_on   = [google_project_service.required]
}

# Modern TLS 1.2+ / TLS 1.3 SSL policy enforced on HTTPS FrontendConfig
resource "google_compute_ssl_policy" "tls_modern" {
  name            = "settlebook-tls-policy"
  description     = "Enforce modern TLS 1.2/1.3 ciphers for Settlebook HTTPS Load Balancer"
  profile         = "MODERN"
  min_tls_version = "TLS_1_2"
  depends_on      = [google_project_service.required]
}
