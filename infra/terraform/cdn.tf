# Optional Tier 1 Frontend Static Asset Bucket + Google Cloud CDN Edge Layer (default: enable_frontend_cdn = false -> $0).
# When enabled, routes /_next/static/* to Cloud Storage (immutable hashed bundles) and public routes to settlebook-web
# with USE_ORIGIN_HEADERS and include_query_string = false (prevents utm_* tracking params from fragmenting CDN hit ratio).

locals {
  enable_serverless_cdn       = var.deploy_mode == "serverless" && (var.enable_frontend_cdn || local.active_capacity_profile.enable_cdn)
  enable_serverless_cdn_https = local.enable_serverless_cdn && var.frontend_cdn_host != ""
  frontend_cdn_url_map_name   = "settlebook-frontend-cdn-map"
}

resource "google_storage_bucket" "frontend_static_assets" {
  # checkov:skip=CKV_GCP_62:Separate GCS access log bucket omitted under budget guardrail; Cloud CDN LB logs record edge access
  # checkov:skip=CKV_GCP_78:Next.js content-hashed static bundles are immutable and do not require object versioning
  # checkov:skip=CKV_GCP_114:Public read is strictly restricted to non-sensitive hashed Next.js _next/static bundles served behind Cloud CDN
  count                       = local.enable_serverless_cdn ? 1 : 0
  name                        = "${var.project_id}-frontend-static-cdn"
  location                    = var.region
  storage_class               = "STANDARD"
  uniform_bucket_level_access = true
  force_destroy               = false
  labels                      = local.common_labels

  cors {
    origin          = ["*"]
    method          = ["GET", "HEAD"]
    response_header = ["Content-Type", "Cache-Control"]
    max_age_seconds = 3600
  }

  depends_on = [google_project_service.required]
}

resource "google_storage_bucket_iam_member" "frontend_static_public_read" {
  # checkov:skip=CKV_GCP_28:Public read is strictly limited to non-sensitive hashed Next.js _next/static bundles served via Cloud CDN
  count  = local.enable_serverless_cdn ? 1 : 0
  bucket = google_storage_bucket.frontend_static_assets[0].name
  role   = "roles/storage.objectViewer"
  # trivy:ignore:AVD-GCP-0001
  member = "allUsers"
}

resource "google_storage_bucket_iam_member" "ci_deployer_static_writer" {
  count  = local.enable_serverless_cdn ? 1 : 0
  bucket = google_storage_bucket.frontend_static_assets[0].name
  role   = "roles/storage.objectUser"
  member = "serviceAccount:${google_service_account.ci_deployer.email}"
}

resource "google_storage_bucket_iam_member" "ci_drift_readonly_static_viewer" {
  count  = local.enable_serverless_cdn ? 1 : 0
  bucket = google_storage_bucket.frontend_static_assets[0].name
  role   = "roles/storage.legacyBucketReader"
  member = "serviceAccount:${google_service_account.ci_drift_readonly.email}"
}

resource "google_compute_backend_bucket" "frontend_static_cdn" {
  count       = local.enable_serverless_cdn ? 1 : 0
  name        = "settlebook-frontend-static-cdn"
  bucket_name = google_storage_bucket.frontend_static_assets[0].name
  enable_cdn  = true

  cdn_policy {
    cache_mode        = "USE_ORIGIN_HEADERS"
    serve_while_stale = 86400
    negative_caching  = false
  }

  depends_on = [google_project_service.required]
}

resource "google_compute_region_network_endpoint_group" "web_serverless_neg" {
  count                 = local.enable_serverless_cdn ? 1 : 0
  name                  = "settlebook-web-serverless-neg"
  region                = var.region
  network_endpoint_type = "SERVERLESS"

  cloud_run {
    service = google_cloud_run_v2_service.web[0].name
  }

  depends_on = [google_project_service.required]
}

resource "google_compute_backend_service" "web_cdn_origin" {
  count                 = local.enable_serverless_cdn ? 1 : 0
  name                  = "settlebook-web-cdn-origin"
  load_balancing_scheme = "EXTERNAL_MANAGED"
  protocol              = "HTTP"
  enable_cdn            = true
  security_policy       = local.enable_cloud_armor ? google_compute_security_policy.settlebook_waf[0].id : null

  backend {
    group = google_compute_region_network_endpoint_group.web_serverless_neg[0].id
  }

  cdn_policy {
    cache_mode        = "USE_ORIGIN_HEADERS"
    serve_while_stale = 300
    negative_caching  = false

    cache_key_policy {
      include_host         = true
      include_protocol     = true
      include_query_string = false
    }
  }

  log_config {
    enable      = true
    sample_rate = 0.1
  }

  depends_on = [google_project_service.required]
}

resource "google_compute_url_map" "frontend_cdn" {
  count           = local.enable_serverless_cdn ? 1 : 0
  name            = local.frontend_cdn_url_map_name
  default_service = google_compute_backend_service.web_cdn_origin[0].id

  host_rule {
    hosts        = var.frontend_cdn_host != "" ? [var.frontend_cdn_host] : ["*"]
    path_matcher = "settlebook-paths"
  }

  path_matcher {
    name            = "settlebook-paths"
    default_service = google_compute_backend_service.web_cdn_origin[0].id

    path_rule {
      paths   = ["/_next/static/*"]
      service = google_compute_backend_bucket.frontend_static_cdn[0].id
    }
  }

  depends_on = [google_project_service.required]
}

# Optional HTTPS Edge Frontend (Global Anycast IP + Managed TLS + Target HTTPS Proxy + Forwarding Rule).
# Provisioned only when enable_frontend_cdn = true AND frontend_cdn_host is configured.
resource "google_compute_global_address" "frontend_cdn_ip" {
  count        = local.enable_serverless_cdn_https ? 1 : 0
  name         = "settlebook-frontend-cdn-ip"
  address_type = "EXTERNAL"
  depends_on   = [google_project_service.required]
}

resource "google_compute_ssl_policy" "frontend_cdn_tls" {
  count           = local.enable_serverless_cdn_https ? 1 : 0
  name            = "settlebook-frontend-cdn-tls"
  description     = "Enforce modern TLS 1.2/1.3 ciphers for Settlebook Cloud CDN HTTPS frontend"
  profile         = "MODERN"
  min_tls_version = "TLS_1_2"
  depends_on      = [google_project_service.required]
}

resource "google_compute_managed_ssl_certificate" "frontend_cdn_cert" {
  count = local.enable_serverless_cdn_https ? 1 : 0
  name  = "settlebook-frontend-cdn-cert"

  managed {
    domains = [var.frontend_cdn_host]
  }

  depends_on = [google_project_service.required]
}

resource "google_compute_target_https_proxy" "frontend_cdn_proxy" {
  count            = local.enable_serverless_cdn_https ? 1 : 0
  name             = "settlebook-frontend-cdn-https-proxy"
  url_map          = google_compute_url_map.frontend_cdn[0].id
  ssl_certificates = [google_compute_managed_ssl_certificate.frontend_cdn_cert[0].id]
  ssl_policy       = google_compute_ssl_policy.frontend_cdn_tls[0].id
  depends_on       = [google_project_service.required]
}

resource "google_compute_global_forwarding_rule" "frontend_cdn_https" {
  count                 = local.enable_serverless_cdn_https ? 1 : 0
  name                  = "settlebook-frontend-cdn-https-rule"
  load_balancing_scheme = "EXTERNAL_MANAGED"
  ip_protocol           = "TCP"
  port_range            = "443"
  ip_address            = google_compute_global_address.frontend_cdn_ip[0].id
  target                = google_compute_target_https_proxy.frontend_cdn_proxy[0].id
  depends_on            = [google_project_service.required]
}

resource "google_project_iam_custom_role" "cdn_cache_invalidator" {
  count       = local.enable_serverless_cdn ? 1 : 0
  project     = var.project_id
  role_id     = "settlebookCdnCacheInvalidator"
  title       = "Settlebook Cloud CDN Cache-Tag Invalidator"
  description = "Least-privilege role granting only Cloud CDN URL map Cache-Tag invalidation (no create/delete/modify)."
  permissions = [
    "compute.urlMaps.get",
    "compute.urlMaps.invalidateCache",
  ]

  depends_on = [google_project_service.required]
}

resource "google_project_iam_member" "api_runtime_cdn_invalidator" {
  count   = local.enable_serverless_cdn ? 1 : 0
  project = var.project_id
  role    = google_project_iam_custom_role.cdn_cache_invalidator[0].name
  member  = "serviceAccount:${google_service_account.api_runtime.email}"
}

resource "google_project_iam_member" "ci_deployer_cdn_invalidator" {
  count   = local.enable_serverless_cdn ? 1 : 0
  project = var.project_id
  role    = google_project_iam_custom_role.cdn_cache_invalidator[0].name
  member  = "serviceAccount:${google_service_account.ci_deployer.email}"
}
