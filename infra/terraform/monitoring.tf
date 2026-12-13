# Google Cloud Monitoring native alert policies for Cloud SQL and GKE Autopilot
resource "google_monitoring_alert_policy" "cloudsql_high_cpu" {
  display_name = "Settlebook Cloud SQL High CPU (>80%)"
  combiner     = "OR"

  conditions {
    display_name = "Cloud SQL CPU utilization above 80% for 5m"
    condition_threshold {
      filter          = "resource.type = \"cloudsql_database\" AND metric.type = \"cloudsql.googleapis.com/database/cpu/utilization\""
      comparison      = "COMPARISON_GT"
      threshold_value = 0.8
      duration        = "300s"
      aggregations {
        alignment_period   = "60s"
        per_series_aligner = "ALIGN_MEAN"
      }
    }
  }

  depends_on = [google_project_service.required]
}

resource "google_monitoring_alert_policy" "gke_container_restarts" {
  display_name = "Settlebook GKE Container CrashLoop Alert"
  combiner     = "OR"

  conditions {
    display_name = "Container restart count spike in settlebook namespace"
    condition_threshold {
      filter          = "resource.type = \"k8s_container\" AND resource.labels.namespace_name = \"settlebook\" AND metric.type = \"kubernetes.io/container/restart_count\""
      comparison      = "COMPARISON_GT"
      threshold_value = 3
      duration        = "180s"
      aggregations {
        alignment_period   = "60s"
        per_series_aligner = "ALIGN_DELTA"
      }
    }
  }

  depends_on = [google_project_service.required]
}
