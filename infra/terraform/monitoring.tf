# Google Cloud Monitoring notification channels, log-based domain metrics, alert policies, and operations dashboard.
# Designed strictly within GCP free tiers ($0/month) without high-frequency Uptime Checks that would wake scale-to-zero Cloud Run instances.

locals {
  alert_notification_channels = concat(
    google_monitoring_notification_channel.email[*].id,
    google_monitoring_notification_channel.webhook[*].id,
  )
  incident_runbook_url = "https://github.com/${var.github_repository}/blob/main/docs/runbooks/incident-response.md"
}

resource "google_monitoring_notification_channel" "email" {
  count        = var.alert_email != "" ? 1 : 0
  display_name = "Settlebook Operations Email"
  type         = "email"

  labels = {
    email_address = var.alert_email
  }

  depends_on = [google_project_service.required]
}

resource "google_monitoring_notification_channel" "webhook" {
  count        = var.alert_webhook_url != "" ? 1 : 0
  display_name = "Settlebook Operations Webhook"
  type         = "webhook_tokenauth"

  labels = {
    url = var.alert_webhook_url
  }

  depends_on = [google_project_service.required]
}

# Log-based domain metrics on settlebook-api (covered within Cloud Logging 50 GiB/month + Cloud Monitoring 150 MiB/month free allotments)
resource "google_logging_metric" "erp_circuit_breaker_events" {
  count       = var.deploy_mode == "serverless" ? 1 : 0
  name        = "settlebook_erp_circuit_breaker_events"
  description = "Count of settlebook-api ERP circuit breaker OPEN or bulkhead saturation events"
  filter      = "resource.type=\"cloud_run_revision\" AND resource.labels.service_name=\"settlebook-api\" AND (jsonPayload.message:\"ERP circuit breaker OPEN\" OR jsonPayload.message:\"circuit breaker opened\" OR jsonPayload.message:\"ERP bulkhead saturated\" OR textPayload:\"ERP circuit breaker OPEN\")"

  metric_descriptor {
    metric_kind = "DELTA"
    value_type  = "INT64"
    unit        = "1"
  }

  depends_on = [google_project_service.required]
}

resource "google_logging_metric" "api_severe_errors" {
  count       = var.deploy_mode == "serverless" ? 1 : 0
  name        = "settlebook_api_severe_errors"
  description = "Count of settlebook-api ERROR logs or database timeout/deadlock/pool saturation warnings"
  filter      = "resource.type=\"cloud_run_revision\" AND resource.labels.service_name=\"settlebook-api\" AND (severity>=ERROR OR jsonPayload.\"log.level\"=\"ERROR\" OR jsonPayload.message:\"Database timeout, deadlock, or pool saturation\" OR textPayload:\"Database timeout, deadlock, or pool saturation\")"

  metric_descriptor {
    metric_kind = "DELTA"
    value_type  = "INT64"
    unit        = "1"
  }

  depends_on = [google_project_service.required]
}

resource "google_logging_metric" "auth_security_anomalies" {
  count       = var.deploy_mode == "serverless" ? 1 : 0
  name        = "settlebook_auth_security_anomalies"
  description = "Count of settlebook-api account lockouts, refresh-token reuse detections, and webhook secret decryption failures"
  filter      = "resource.type=\"cloud_run_revision\" AND resource.labels.service_name=\"settlebook-api\" AND (jsonPayload.message:\"account temporarily locked\" OR jsonPayload.message:\"Refresh token reuse detected\" OR jsonPayload.message:\"failed to decrypt active webhook secret\" OR textPayload:\"account temporarily locked\" OR textPayload:\"Refresh token reuse detected\" OR textPayload:\"failed to decrypt active webhook secret\")"

  metric_descriptor {
    metric_kind = "DELTA"
    value_type  = "INT64"
    unit        = "1"
  }

  depends_on = [google_project_service.required]
}

resource "google_logging_metric" "cache_hit_ratio_degraded" {
  count       = var.deploy_mode == "serverless" ? 1 : 0
  name        = "settlebook_cache_hit_ratio_degraded"
  description = "Control Metric #1 (cache_fallthrough_ratio): cache fallthrough spikes, Central Valkey fail-open fallbacks, and Cloud CDN purge failures"
  filter      = "resource.type=\"cloud_run_revision\" AND resource.labels.service_name=\"settlebook-api\" AND (jsonPayload.message:\"Cache fallthrough ratio elevated\" OR jsonPayload.message:\"Central Valkey fallback to L6\" OR jsonPayload.message:\"Central Valkey generation fallback to L6\" OR jsonPayload.message:\"CDN Cache-Tag purge failed\" OR textPayload:\"Cache fallthrough ratio elevated\" OR textPayload:\"Central Valkey fallback to L6\" OR textPayload:\"Central Valkey generation fallback to L6\" OR textPayload:\"CDN Cache-Tag purge failed\")"

  metric_descriptor {
    metric_kind = "DELTA"
    value_type  = "INT64"
    unit        = "1"
  }

  depends_on = [google_project_service.required]
}

resource "google_monitoring_alert_policy" "cache_hit_ratio_degraded" {
  count                 = var.deploy_mode == "serverless" ? 1 : 0
  display_name          = "Settlebook Control Metric #1: Cache Fallthrough Ratio / Valkey Fail-Open"
  combiner              = "OR"
  severity              = "WARNING"
  notification_channels = local.alert_notification_channels

  conditions {
    display_name = "Control Metric #1 (cache_fallthrough_ratio > 25%, Valkey Fail-Open, or CDN purge fail-open)"
    condition_threshold {
      filter          = "resource.type = \"cloud_run_revision\" AND metric.type = \"logging.googleapis.com/user/${google_logging_metric.cache_hit_ratio_degraded[0].name}\""
      comparison      = "COMPARISON_GT"
      threshold_value = 0
      duration        = "0s"
      aggregations {
        alignment_period   = "300s"
        per_series_aligner = "ALIGN_SUM"
      }
    }
  }

  alert_strategy {
    auto_close = "1800s"
  }

  documentation {
    mime_type = "text/markdown"
    content   = "SEV-3 (Control Metric #1 cache_fallthrough_ratio): Cache fallthrough exceeded 25%, Central Valkey failed open to L6 PostgreSQL, or Cloud CDN Cache-Tag purge failed. Inspect the 3-Metric Control Plane in /labs/caching and docs/CACHING_STRATEGY.md."
  }

  depends_on = [google_project_service.required]
}

resource "google_monitoring_alert_policy" "cloudsql_high_cpu" {
  display_name          = "Settlebook Cloud SQL High CPU (>80%)"
  combiner              = "OR"
  severity              = "WARNING"
  notification_channels = local.alert_notification_channels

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

  alert_strategy {
    auto_close = "1800s"
  }

  documentation {
    mime_type = "text/markdown"
    content   = "SEV-2: Cloud SQL PostgreSQL 18 CPU utilization exceeded 80% for 5 minutes. Inspect Query Insights and active locks per Runbook Scenario 4: ${local.incident_runbook_url}"
  }

  depends_on = [google_project_service.required]
}

resource "google_monitoring_alert_policy" "cloudsql_disk_and_connections" {
  display_name          = "Settlebook Cloud SQL Disk (>80%) or Connections (>80% of ${local.active_capacity_profile.db_max_connections_budget})"
  combiner              = "OR"
  severity              = "CRITICAL"
  notification_channels = local.alert_notification_channels

  conditions {
    display_name = "Cloud SQL disk utilization above 80% for 5m"
    condition_threshold {
      filter          = "resource.type = \"cloudsql_database\" AND metric.type = \"cloudsql.googleapis.com/database/disk/utilization\""
      comparison      = "COMPARISON_GT"
      threshold_value = 0.8
      duration        = "300s"
      aggregations {
        alignment_period   = "60s"
        per_series_aligner = "ALIGN_MEAN"
      }
    }
  }

  conditions {
    display_name = "Cloud SQL active backends above 80% of tier connection budget for 3m"
    condition_threshold {
      filter          = "resource.type = \"cloudsql_database\" AND metric.type = \"cloudsql.googleapis.com/database/postgresql/num_backends\""
      comparison      = "COMPARISON_GT"
      threshold_value = floor(local.active_capacity_profile.db_max_connections_budget * 0.8)
      duration        = "180s"
      aggregations {
        alignment_period   = "60s"
        per_series_aligner = "ALIGN_MAX"
      }
    }
  }

  alert_strategy {
    auto_close = "1800s"
  }

  documentation {
    mime_type = "text/markdown"
    content   = "SEV-1 (Control Metric #2 db_saturation): Cloud SQL disk utilization (>80%) or connection pool saturation (>80% of ${local.active_capacity_profile.db_max_connections_budget} connections) detected. Check HikariCP max-instances cap and partition/retention state per Runbook Scenario 4: ${local.incident_runbook_url}"
  }

  depends_on = [google_project_service.required]
}

resource "google_monitoring_alert_policy" "gke_container_restarts" {
  count                 = var.deploy_mode == "gke" ? 1 : 0
  display_name          = "Settlebook GKE Container CrashLoop Alert"
  combiner              = "OR"
  severity              = "CRITICAL"
  notification_channels = local.alert_notification_channels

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

  alert_strategy {
    auto_close = "1800s"
  }

  documentation {
    mime_type = "text/markdown"
    content   = "SEV-1: GKE container restarts spiked in settlebook namespace. Execute Argo CD rollback per Runbook Section 5: ${local.incident_runbook_url}"
  }

  depends_on = [google_project_service.required]
}

resource "google_monitoring_alert_policy" "cloudrun_5xx_spike" {
  count                 = var.deploy_mode == "serverless" ? 1 : 0
  display_name          = "Settlebook Cloud Run 5xx Spike Alert"
  combiner              = "OR"
  severity              = "CRITICAL"
  notification_channels = local.alert_notification_channels

  conditions {
    display_name = "Cloud Run HTTP 5xx responses exceed 5 in 5m"
    condition_threshold {
      filter          = "resource.type = \"cloud_run_revision\" AND resource.labels.service_name != \"external-simulator\" AND metric.type = \"run.googleapis.com/request_count\" AND metric.labels.response_code_class = \"5xx\""
      comparison      = "COMPARISON_GT"
      threshold_value = 5
      duration        = "300s"
      aggregations {
        alignment_period   = "60s"
        per_series_aligner = "ALIGN_SUM"
      }
    }
  }

  alert_strategy {
    auto_close = "1800s"
  }

  documentation {
    mime_type = "text/markdown"
    content   = "SEV-1: Cloud Run HTTP 5xx spike detected. Run `gh workflow run rollout-control.yml --ref main -f action=status` and execute immediate `action=rollback` if tied to a recent release. Runbook Scenario 1: ${local.incident_runbook_url}"
  }

  depends_on = [google_project_service.required]
}

resource "google_monitoring_alert_policy" "cloudrun_high_latency" {
  count                 = var.deploy_mode == "serverless" ? 1 : 0
  display_name          = "Settlebook Cloud Run High Latency (p95 > 5s)"
  combiner              = "OR"
  severity              = "WARNING"
  notification_channels = local.alert_notification_channels

  conditions {
    display_name = "Cloud Run request latency p95 above 5000ms for 5m"
    condition_threshold {
      filter          = "resource.type = \"cloud_run_revision\" AND resource.labels.service_name != \"external-simulator\" AND metric.type = \"run.googleapis.com/request_latencies\""
      comparison      = "COMPARISON_GT"
      threshold_value = 5000
      duration        = "300s"
      aggregations {
        alignment_period   = "60s"
        per_series_aligner = "ALIGN_PERCENTILE_95"
      }
    }
  }

  alert_strategy {
    auto_close = "1800s"
  }

  documentation {
    mime_type = "text/markdown"
    content   = "SEV-2: Sustained Cloud Run p95 latency exceeded 5 seconds for 5 minutes (excluding single cold starts). Check downstream ERP latency and Cloud SQL query plans per Runbook Scenarios 1 and 2: ${local.incident_runbook_url}"
  }

  depends_on = [google_project_service.required]
}

resource "google_monitoring_alert_policy" "erp_circuit_breaker_open" {
  count                 = var.deploy_mode == "serverless" ? 1 : 0
  display_name          = "Settlebook ERP Circuit Breaker OPEN / Bulkhead Saturated"
  combiner              = "OR"
  severity              = "WARNING"
  notification_channels = local.alert_notification_channels

  conditions {
    display_name = "settlebook-api logged ERP circuit breaker OPEN or bulkhead saturation"
    condition_threshold {
      filter          = "resource.type = \"cloud_run_revision\" AND metric.type = \"logging.googleapis.com/user/${google_logging_metric.erp_circuit_breaker_events[0].name}\""
      comparison      = "COMPARISON_GT"
      threshold_value = 0
      duration        = "0s"
      aggregations {
        alignment_period   = "60s"
        per_series_aligner = "ALIGN_SUM"
      }
    }
  }

  alert_strategy {
    auto_close = "1800s"
  }

  documentation {
    mime_type = "text/markdown"
    content   = "SEV-2: External ERP circuit breaker opened or bulkhead saturated; voucher attempts are safely deferred without consuming attemptCount. Check `/sim/chaos` and run replay + 2-tier reconciliation per Runbook Scenario 2: ${local.incident_runbook_url}"
  }

  depends_on = [google_logging_metric.erp_circuit_breaker_events]
}

resource "google_monitoring_alert_policy" "api_severe_errors" {
  count                 = var.deploy_mode == "serverless" ? 1 : 0
  display_name          = "Settlebook API Severe Errors / DB Pool Saturation (>=3 in 5m)"
  combiner              = "OR"
  severity              = "CRITICAL"
  notification_channels = local.alert_notification_channels

  conditions {
    display_name = "settlebook-api logged 3 or more ERROR or DB saturation events in 5m"
    condition_threshold {
      filter          = "resource.type = \"cloud_run_revision\" AND metric.type = \"logging.googleapis.com/user/${google_logging_metric.api_severe_errors[0].name}\""
      comparison      = "COMPARISON_GT"
      threshold_value = 2
      duration        = "0s"
      aggregations {
        alignment_period   = "300s"
        per_series_aligner = "ALIGN_SUM"
      }
    }
  }

  alert_strategy {
    auto_close = "1800s"
  }

  documentation {
    mime_type = "text/markdown"
    content   = "SEV-1 (Control Metric #3 shed_rate): settlebook-api emitted 3 or more ERROR, DB timeout/deadlock, or 1,200ms coalesced follower timeout (HTTP 503 Retry-After: 2) events within 5 minutes. Inspect Cloud Logging and execute Runbook Scenarios 1 and 4: ${local.incident_runbook_url}"
  }

  depends_on = [google_logging_metric.api_severe_errors]
}

resource "google_monitoring_alert_policy" "auth_security_anomalies" {
  count                 = var.deploy_mode == "serverless" ? 1 : 0
  display_name          = "Settlebook Security Anomalies (Lockout / Token Reuse / Cipher Failure)"
  combiner              = "OR"
  severity              = "CRITICAL"
  notification_channels = local.alert_notification_channels

  conditions {
    display_name = "settlebook-api detected account lockout, refresh-token reuse, or webhook cipher failure"
    condition_threshold {
      filter          = "resource.type = \"cloud_run_revision\" AND metric.type = \"logging.googleapis.com/user/${google_logging_metric.auth_security_anomalies[0].name}\""
      comparison      = "COMPARISON_GT"
      threshold_value = 0
      duration        = "0s"
      aggregations {
        alignment_period   = "300s"
        per_series_aligner = "ALIGN_SUM"
      }
    }
  }

  alert_strategy {
    auto_close = "1800s"
  }

  documentation {
    mime_type = "text/markdown"
    content   = "SEV-1 Security: Account lockout, refresh-token replay, or AES-256-GCM secret decryption failure observed on settlebook-api. Review GET /api/v1/admin/audit-logs/summary immediately per Runbook: ${local.incident_runbook_url}"
  }

  depends_on = [google_logging_metric.auth_security_anomalies]
}

resource "google_monitoring_alert_policy" "cloudrun_scaleout_pressure" {
  count                 = var.deploy_mode == "serverless" ? 1 : 0
  display_name          = "Settlebook API Scale-Out Trigger (CPU > 70% or Max Instances Reached)"
  combiner              = "OR"
  severity              = "WARNING"
  notification_channels = local.alert_notification_channels

  conditions {
    display_name = "settlebook-api Cloud Run CPU p95 above 70% for 5m"
    condition_threshold {
      filter          = "resource.type = \"cloud_run_revision\" AND resource.labels.service_name = \"settlebook-api\" AND metric.type = \"run.googleapis.com/container/cpu/utilizations\""
      comparison      = "COMPARISON_GT"
      threshold_value = 0.70
      duration        = "300s"
      aggregations {
        alignment_period   = "60s"
        per_series_aligner = "ALIGN_PERCENTILE_95"
      }
    }
  }

  conditions {
    display_name = "settlebook-api active instances at or above max_instances cap for 5m"
    condition_threshold {
      filter          = "resource.type = \"cloud_run_revision\" AND resource.labels.service_name = \"settlebook-api\" AND metric.type = \"run.googleapis.com/container/instance_count\" AND metric.labels.state = \"active\""
      comparison      = "COMPARISON_GT"
      threshold_value = local.effective_api_max_instances - 0.5
      duration        = "300s"
      aggregations {
        alignment_period   = "60s"
        per_series_aligner = "ALIGN_MIN"
      }
    }
  }

  alert_strategy {
    auto_close = "1800s"
  }

  documentation {
    mime_type = "text/markdown"
    content   = "CAPACITY WARNING: settlebook-api sustained >70% CPU p95 or pinned at max_instance_count (${local.effective_api_max_instances}) for 5 minutes. Run `python3 scripts/evaluate_capacity_tier.py` and follow the Scale-Out Trigger Matrix in docs/SLA_SLO_CONTRACT.md."
  }

  depends_on = [google_project_service.required]
}

resource "google_monitoring_alert_policy" "cost_scale_down_candidate" {
  count                 = var.deploy_mode == "serverless" && var.capacity_tier != "tier0" ? 1 : 0
  display_name          = "Settlebook Cost Optimization: Sustained Under-Utilization Scale-Down Candidate"
  combiner              = "AND"
  severity              = "WARNING"
  notification_channels = local.alert_notification_channels

  conditions {
    display_name = "Cloud SQL primary CPU below 25% continuously for 4h"
    condition_threshold {
      filter          = "resource.type = \"cloudsql_database\" AND metric.type = \"cloudsql.googleapis.com/database/cpu/utilization\""
      comparison      = "COMPARISON_LT"
      threshold_value = 0.25
      duration        = "14400s"
      aggregations {
        alignment_period   = "300s"
        per_series_aligner = "ALIGN_MAX"
      }
    }
  }

  conditions {
    display_name = "settlebook-api Cloud Run CPU p95 below 30% continuously for 4h"
    condition_threshold {
      filter          = "resource.type = \"cloud_run_revision\" AND resource.labels.service_name = \"settlebook-api\" AND metric.type = \"run.googleapis.com/container/cpu/utilizations\""
      comparison      = "COMPARISON_LT"
      threshold_value = 0.30
      duration        = "14400s"
      aggregations {
        alignment_period   = "300s"
        per_series_aligner = "ALIGN_PERCENTILE_95"
      }
    }
  }

  alert_strategy {
    auto_close = "86400s"
  }

  documentation {
    mime_type = "text/markdown"
    content   = "COST OPTIMIZATION: Active capacity_tier=${var.capacity_tier} remained below 25% DB CPU and 30% API CPU p95 for 4 hours. Verify 7-day hysteresis via `python3 scripts/evaluate_capacity_tier.py` before opening a Terraform scale-down PR (preserve db_disk_size_gb_override to avoid disk-shrink downtime)."
  }

  depends_on = [google_project_service.required]
}

resource "google_monitoring_dashboard" "settlebook_ops" {
  count = var.deploy_mode == "serverless" ? 1 : 0

  dashboard_json = jsonencode({
    displayName = "Settlebook Serverless Operations (Cloud Run v2 + Cloud SQL 18)"
    mosaicLayout = {
      columns = 12
      tiles = [
        {
          width  = 6
          height = 4
          widget = {
            title = "Cloud Run Request Count (by Service & Response Class)"
            xyChart = {
              dataSets = [{
                plotType   = "LINE"
                targetAxis = "Y1"
                timeSeriesQuery = {
                  timeSeriesFilter = {
                    filter = "resource.type=\"cloud_run_revision\" metric.type=\"run.googleapis.com/request_count\""
                    aggregation = {
                      alignmentPeriod    = "60s"
                      perSeriesAligner   = "ALIGN_SUM"
                      crossSeriesReducer = "REDUCE_SUM"
                      groupByFields      = ["resource.label.service_name", "metric.label.response_code_class"]
                    }
                  }
                }
              }]
            }
          }
        },
        {
          xPos   = 6
          width  = 6
          height = 4
          widget = {
            title = "Cloud Run Request Latency p95 (ms)"
            xyChart = {
              dataSets = [{
                plotType   = "LINE"
                targetAxis = "Y1"
                timeSeriesQuery = {
                  timeSeriesFilter = {
                    filter = "resource.type=\"cloud_run_revision\" metric.type=\"run.googleapis.com/request_latencies\""
                    aggregation = {
                      alignmentPeriod    = "60s"
                      perSeriesAligner   = "ALIGN_PERCENTILE_95"
                      crossSeriesReducer = "REDUCE_MAX"
                      groupByFields      = ["resource.label.service_name"]
                    }
                  }
                }
              }]
            }
          }
        },
        {
          yPos   = 4
          width  = 6
          height = 4
          widget = {
            title = "Cloud Run Container Instances (Scale-to-Zero Guard)"
            xyChart = {
              dataSets = [{
                plotType   = "STACKED_AREA"
                targetAxis = "Y1"
                timeSeriesQuery = {
                  timeSeriesFilter = {
                    filter = "resource.type=\"cloud_run_revision\" metric.type=\"run.googleapis.com/container/instance_count\""
                    aggregation = {
                      alignmentPeriod    = "60s"
                      perSeriesAligner   = "ALIGN_MAX"
                      crossSeriesReducer = "REDUCE_SUM"
                      groupByFields      = ["resource.label.service_name", "metric.label.state"]
                    }
                  }
                }
              }]
            }
          }
        },
        {
          xPos   = 6
          yPos   = 4
          width  = 6
          height = 4
          widget = {
            title = "Cloud Run Container Memory Utilization (p95)"
            xyChart = {
              dataSets = [{
                plotType   = "LINE"
                targetAxis = "Y1"
                timeSeriesQuery = {
                  timeSeriesFilter = {
                    filter = "resource.type=\"cloud_run_revision\" metric.type=\"run.googleapis.com/container/memory/utilizations\""
                    aggregation = {
                      alignmentPeriod    = "60s"
                      perSeriesAligner   = "ALIGN_PERCENTILE_95"
                      crossSeriesReducer = "REDUCE_MAX"
                      groupByFields      = ["resource.label.service_name"]
                    }
                  }
                }
              }]
            }
          }
        },
        {
          yPos   = 8
          width  = 6
          height = 4
          widget = {
            title = "Cloud SQL PostgreSQL 18 CPU & Disk Utilization"
            xyChart = {
              dataSets = [
                {
                  plotType   = "LINE"
                  targetAxis = "Y1"
                  timeSeriesQuery = {
                    timeSeriesFilter = {
                      filter = "resource.type=\"cloudsql_database\" metric.type=\"cloudsql.googleapis.com/database/cpu/utilization\""
                      aggregation = {
                        alignmentPeriod  = "60s"
                        perSeriesAligner = "ALIGN_MEAN"
                      }
                    }
                  }
                },
                {
                  plotType   = "LINE"
                  targetAxis = "Y1"
                  timeSeriesQuery = {
                    timeSeriesFilter = {
                      filter = "resource.type=\"cloudsql_database\" metric.type=\"cloudsql.googleapis.com/database/disk/utilization\""
                      aggregation = {
                        alignmentPeriod  = "60s"
                        perSeriesAligner = "ALIGN_MEAN"
                      }
                    }
                  }
                }
              ]
            }
          }
        },
        {
          xPos   = 6
          yPos   = 8
          width  = 6
          height = 4
          widget = {
            title = "Cloud SQL Active Connections (Cap: ${local.active_capacity_profile.db_max_connections_budget}) & Domain Log Events"
            xyChart = {
              dataSets = [
                {
                  plotType   = "LINE"
                  targetAxis = "Y1"
                  timeSeriesQuery = {
                    timeSeriesFilter = {
                      filter = "resource.type=\"cloudsql_database\" metric.type=\"cloudsql.googleapis.com/database/postgresql/num_backends\""
                      aggregation = {
                        alignmentPeriod  = "60s"
                        perSeriesAligner = "ALIGN_MAX"
                      }
                    }
                  }
                },
                {
                  plotType   = "LINE"
                  targetAxis = "Y1"
                  timeSeriesQuery = {
                    timeSeriesFilter = {
                      filter = "resource.type=\"cloud_run_revision\" metric.type=\"logging.googleapis.com/user/${google_logging_metric.erp_circuit_breaker_events[0].name}\""
                      aggregation = {
                        alignmentPeriod  = "60s"
                        perSeriesAligner = "ALIGN_SUM"
                      }
                    }
                  }
                },
                {
                  plotType   = "LINE"
                  targetAxis = "Y1"
                  timeSeriesQuery = {
                    timeSeriesFilter = {
                      filter = "resource.type=\"cloud_run_revision\" metric.type=\"logging.googleapis.com/user/${google_logging_metric.api_severe_errors[0].name}\""
                      aggregation = {
                        alignmentPeriod  = "60s"
                        perSeriesAligner = "ALIGN_SUM"
                      }
                    }
                  }
                }
              ]
            }
          }
        },
        {
          yPos   = 12
          width  = 12
          height = 4
          widget = {
            title = "Cloud Run Container CPU Utilization p95 (Scale-Out Trigger: >70%)"
            xyChart = {
              dataSets = [{
                plotType   = "LINE"
                targetAxis = "Y1"
                timeSeriesQuery = {
                  timeSeriesFilter = {
                    filter = "resource.type=\"cloud_run_revision\" metric.type=\"run.googleapis.com/container/cpu/utilizations\""
                    aggregation = {
                      alignmentPeriod    = "60s"
                      perSeriesAligner   = "ALIGN_PERCENTILE_95"
                      crossSeriesReducer = "REDUCE_MAX"
                      groupByFields      = ["resource.label.service_name"]
                    }
                  }
                }
              }]
            }
          }
        }
      ]
    }
  })

  depends_on = [
    google_project_service.required,
    google_logging_metric.erp_circuit_breaker_events,
    google_logging_metric.api_severe_errors,
  ]
}
