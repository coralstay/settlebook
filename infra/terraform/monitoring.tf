# Google Cloud Monitoring native alert policies for Cloud SQL, GKE Autopilot, and Cloud Run
resource "google_monitoring_alert_policy" "cloudsql_high_cpu" {
  count        = var.deploy_mode == "gke" ? 1 : 0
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
  count        = var.deploy_mode == "gke" ? 1 : 0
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

resource "google_monitoring_alert_policy" "cloudrun_5xx_spike" {
  count        = var.deploy_mode == "serverless" ? 1 : 0
  display_name = "Settlebook Cloud Run 5xx Spike Alert"
  combiner     = "OR"

  conditions {
    display_name = "Cloud Run HTTP 5xx responses exceed 5 in 5m"
    condition_threshold {
      filter          = "resource.type = \"cloud_run_revision\" AND metric.type = \"run.googleapis.com/request_count\" AND metric.labels.response_code_class = \"5xx\""
      comparison      = "COMPARISON_GT"
      threshold_value = 5
      duration        = "300s"
      aggregations {
        alignment_period   = "60s"
        per_series_aligner = "ALIGN_SUM"
      }
    }
  }

  depends_on = [google_project_service.required]
}
