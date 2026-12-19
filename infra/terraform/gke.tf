resource "google_artifact_registry_repository" "docker" {
  # checkov:skip=CKV_GCP_84:Google-managed encryption kept to stay within $10 monthly budget guardrail
  location      = var.region
  repository_id = "settlebook"
  description   = "Container images for settlebook-api, external-simulator, and settlebook-web"
  format        = "DOCKER"
  labels        = local.common_labels

  cleanup_policies {
    id     = "delete-older-than-14d"
    action = "DELETE"
    condition {
      older_than = "1209600s"
      tag_state  = "ANY"
    }
  }

  cleanup_policies {
    id     = "keep-recent-5"
    action = "KEEP"
    most_recent_versions {
      keep_count = 5
    }
  }

  depends_on = [google_project_service.required]
}

resource "google_container_cluster" "autopilot" {
  count    = var.deploy_mode == "gke" ? 1 : 0
  name     = var.cluster_name
  location = var.region

  enable_autopilot = true
  network          = google_compute_network.vpc.id
  subnetwork       = google_compute_subnetwork.gke_subnet[0].id

  ip_allocation_policy {
    cluster_secondary_range_name  = "gke-pods"
    services_secondary_range_name = "gke-services"
  }

  release_channel {
    channel = "REGULAR"
  }

  monitoring_config {
    enable_components = ["SYSTEM_COMPONENTS"]
    managed_prometheus {
      enabled = true
    }
  }

  master_authorized_networks_config {
    dynamic "cidr_blocks" {
      for_each = var.authorized_control_plane_cidrs
      content {
        cidr_block   = cidr_blocks.value.cidr_block
        display_name = cidr_blocks.value.display_name
      }
    }
  }

  deletion_protection = false

  depends_on = [google_project_service.required]
}
