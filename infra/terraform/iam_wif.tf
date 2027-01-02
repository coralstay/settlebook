# Runtime Google Service Account for settlebook-api (least privilege across Cloud Run & GKE)
resource "google_service_account" "api_runtime" {
  account_id   = "settlebook-api-runtime"
  display_name = "Settlebook API Runtime Service Account"
  depends_on   = [google_project_service.required]
}

# Zero-secret runtime service accounts for settlebook-web and external-simulator on Cloud Run
resource "google_service_account" "web_runtime" {
  count        = var.deploy_mode == "serverless" ? 1 : 0
  account_id   = "settlebook-web-runtime"
  display_name = "Settlebook Web Cloud Run Runtime"
  depends_on   = [google_project_service.required]
}

resource "google_project_iam_member" "web_runtime_logging" {
  count   = var.deploy_mode == "serverless" ? 1 : 0
  project = var.project_id
  role    = "roles/logging.logWriter"
  member  = "serviceAccount:${google_service_account.web_runtime[0].email}"
}

resource "google_service_account" "sim_runtime" {
  count        = var.deploy_mode == "serverless" ? 1 : 0
  account_id   = "settlebook-sim-runtime"
  display_name = "Settlebook External Simulator Cloud Run Runtime"
  depends_on   = [google_project_service.required]
}

resource "google_project_iam_member" "sim_runtime_logging" {
  count   = var.deploy_mode == "serverless" ? 1 : 0
  project = var.project_id
  role    = "roles/logging.logWriter"
  member  = "serviceAccount:${google_service_account.sim_runtime[0].email}"
}

resource "google_project_iam_member" "api_runtime_roles" {
  for_each = toset(concat(
    [
      "roles/cloudsql.client",
      "roles/monitoring.metricWriter",
      "roles/cloudtrace.agent",
      "roles/logging.logWriter",
    ],
    var.deploy_mode == "gke" ? [
      "roles/pubsub.publisher",
      "roles/pubsub.subscriber",
    ] : []
  ))

  project = var.project_id
  role    = each.value
  member  = "serviceAccount:${google_service_account.api_runtime.email}"
}

data "google_project" "current" {
  project_id = var.project_id
}

resource "google_service_account" "pubsub_push_invoker" {
  count        = local.enable_raw_webhook_pubsub_buffer ? 1 : 0
  account_id   = "settlebook-pubsub-push"
  display_name = "Settlebook Pub/Sub Raw Webhook Push Invoker"
  depends_on   = [google_project_service.required]
}

# Least-privilege edge publish right: settlebook-web may publish ONLY to the raw webhook buffer topic
resource "google_pubsub_topic_iam_member" "web_runtime_webhooks_raw_publisher" {
  count  = local.enable_raw_webhook_pubsub_buffer ? 1 : 0
  topic  = google_pubsub_topic.webhooks_raw[0].name
  role   = "roles/pubsub.publisher"
  member = "serviceAccount:${google_service_account.web_runtime[0].email}"
}

# Permit Google-managed Pub/Sub Service Agent to mint OIDC tokens for pubsub_push_invoker and forward to DLT
resource "google_service_account_iam_member" "pubsub_agent_token_creator" {
  count              = local.enable_raw_webhook_pubsub_buffer ? 1 : 0
  service_account_id = google_service_account.pubsub_push_invoker[0].name
  role               = "roles/iam.serviceAccountTokenCreator"
  member             = "serviceAccount:service-${data.google_project.current.number}@gcp-sa-pubsub.iam.gserviceaccount.com"
}

resource "google_pubsub_topic_iam_member" "webhooks_raw_dlt_publisher" {
  count  = local.enable_raw_webhook_pubsub_buffer ? 1 : 0
  topic  = google_pubsub_topic.webhooks_raw_dlt[0].name
  role   = "roles/pubsub.publisher"
  member = "serviceAccount:service-${data.google_project.current.number}@gcp-sa-pubsub.iam.gserviceaccount.com"
}

resource "google_pubsub_subscription_iam_member" "webhooks_raw_dlt_subscriber" {
  count        = local.enable_raw_webhook_pubsub_buffer ? 1 : 0
  subscription = google_pubsub_subscription.webhooks_raw_push[0].name
  role         = "roles/pubsub.subscriber"
  member       = "serviceAccount:service-${data.google_project.current.number}@gcp-sa-pubsub.iam.gserviceaccount.com"
}

# Required IAM for Google-managed Pub/Sub Service Agent so dead_letter_policy can actually forward poisoned messages
resource "google_pubsub_topic_iam_member" "pubsub_dlt_publisher" {
  count  = var.deploy_mode == "gke" ? 1 : 0
  topic  = google_pubsub_topic.vouchers_dead_letter[0].name
  role   = "roles/pubsub.publisher"
  member = "serviceAccount:service-${data.google_project.current.number}@gcp-sa-pubsub.iam.gserviceaccount.com"
}

resource "google_pubsub_subscription_iam_member" "pubsub_dlt_subscriber" {
  count        = var.deploy_mode == "gke" ? 1 : 0
  subscription = google_pubsub_subscription.vouchers_created_sub[0].name
  role         = "roles/pubsub.subscriber"
  member       = "serviceAccount:service-${data.google_project.current.number}@gcp-sa-pubsub.iam.gserviceaccount.com"
}

resource "google_service_account_iam_member" "api_workload_identity_binding" {
  count              = var.deploy_mode == "gke" ? 1 : 0
  service_account_id = google_service_account.api_runtime.name
  role               = "roles/iam.workloadIdentityUser"
  member             = "serviceAccount:${var.project_id}.svc.id.goog[settlebook/settlebook-api]"
  depends_on         = [google_container_cluster.autopilot]
}

# Keyless GitHub Actions OIDC Workload Identity Federation — 3 least-privilege service accounts:
#   1. ci_deployer          (settlebook-ci-deployer) : environment:production & development only (build/push/deploy/promote)
#   2. ci_rollback_watchdog (settlebook-ci-rollback) : environment:production-rollback & canary-watchdog.yml only (traffic shift + metrics)
#   3. ci_drift_readonly    (settlebook-ci-drift-ro) : drift-check.yml, rollout-control.yml status, weekly-ops-report.yml only (read-only)

resource "google_service_account" "ci_deployer" {
  account_id   = "settlebook-ci-deployer"
  display_name = "Settlebook GitHub Actions Image Builder and Deployer"
  depends_on   = [google_project_service.required]
}

resource "google_project_iam_member" "ci_artifact_writer" {
  project = var.project_id
  role    = "roles/artifactregistry.writer"
  member  = "serviceAccount:${google_service_account.ci_deployer.email}"
}

resource "google_project_iam_member" "ci_run_admin" {
  count   = var.deploy_mode == "serverless" ? 1 : 0
  project = var.project_id
  role    = "roles/run.admin"
  member  = "serviceAccount:${google_service_account.ci_deployer.email}"
}

resource "google_project_iam_member" "ci_monitoring_viewer" {
  count   = var.deploy_mode == "serverless" ? 1 : 0
  project = var.project_id
  role    = "roles/monitoring.viewer"
  member  = "serviceAccount:${google_service_account.ci_deployer.email}"
}

resource "google_service_account_iam_member" "ci_act_as_api_runtime" {
  count              = var.deploy_mode == "serverless" ? 1 : 0
  service_account_id = google_service_account.api_runtime.name
  role               = "roles/iam.serviceAccountUser"
  member             = "serviceAccount:${google_service_account.ci_deployer.email}"
}

resource "google_service_account_iam_member" "ci_act_as_web_runtime" {
  count              = var.deploy_mode == "serverless" ? 1 : 0
  service_account_id = google_service_account.web_runtime[0].name
  role               = "roles/iam.serviceAccountUser"
  member             = "serviceAccount:${google_service_account.ci_deployer.email}"
}

resource "google_service_account_iam_member" "ci_act_as_sim_runtime" {
  count              = var.deploy_mode == "serverless" ? 1 : 0
  service_account_id = google_service_account.sim_runtime[0].name
  role               = "roles/iam.serviceAccountUser"
  member             = "serviceAccount:${google_service_account.ci_deployer.email}"
}

# Custom minimal Cloud Run role for emergency rollback & canary watchdog:
# permits describing services/revisions and shifting traffic, without service create/delete or IAM policy mutation.
resource "google_project_iam_custom_role" "cloudrun_traffic_operator" {
  count       = var.deploy_mode == "serverless" ? 1 : 0
  project     = var.project_id
  role_id     = "settlebookCloudRunTrafficOperator"
  title       = "Settlebook Cloud Run Traffic Operator"
  description = "Least-privilege role for canary-watchdog and emergency rollback traffic shifts without create/delete/setIamPolicy."
  permissions = [
    "resourcemanager.projects.get",
    "run.operations.get",
    "run.operations.list",
    "run.revisions.get",
    "run.revisions.list",
    "run.routes.get",
    "run.routes.list",
    "run.services.get",
    "run.services.list",
    "run.services.update",
  ]
  depends_on = [google_project_service.required]
}

resource "google_service_account" "ci_rollback_watchdog" {
  account_id   = "settlebook-ci-rollback"
  display_name = "Settlebook GitHub Actions Rollback and Canary Watchdog"
  depends_on   = [google_project_service.required]
}

resource "google_project_iam_member" "ci_rollback_traffic_operator" {
  count   = var.deploy_mode == "serverless" ? 1 : 0
  project = var.project_id
  role    = google_project_iam_custom_role.cloudrun_traffic_operator[0].name
  member  = "serviceAccount:${google_service_account.ci_rollback_watchdog.email}"
}

resource "google_project_iam_member" "ci_rollback_monitoring_viewer" {
  count   = var.deploy_mode == "serverless" ? 1 : 0
  project = var.project_id
  role    = "roles/monitoring.viewer"
  member  = "serviceAccount:${google_service_account.ci_rollback_watchdog.email}"
}

# Cloud Run v1 services.update (gcloud run services update-traffic) re-validates read access to the
# service template's container image; scope strictly to read-only roles/artifactregistry.reader on the single repo.
resource "google_artifact_registry_repository_iam_member" "ci_rollback_artifact_reader" {
  count      = var.deploy_mode == "serverless" ? 1 : 0
  project    = var.project_id
  location   = google_artifact_registry_repository.docker.location
  repository = google_artifact_registry_repository.docker.name
  role       = "roles/artifactregistry.reader"
  member     = "serviceAccount:${google_service_account.ci_rollback_watchdog.email}"
}

# Cloud Run v1 services.update (gcloud run services update-traffic) requires iam.serviceAccounts.actAs
# on the target service's user-managed runtime service account to preserve its identity during rollback.
resource "google_service_account_iam_member" "ci_rollback_act_as_api_runtime" {
  count              = var.deploy_mode == "serverless" ? 1 : 0
  service_account_id = google_service_account.api_runtime.name
  role               = "roles/iam.serviceAccountUser"
  member             = "serviceAccount:${google_service_account.ci_rollback_watchdog.email}"
}

resource "google_service_account_iam_member" "ci_rollback_act_as_web_runtime" {
  count              = var.deploy_mode == "serverless" ? 1 : 0
  service_account_id = google_service_account.web_runtime[0].name
  role               = "roles/iam.serviceAccountUser"
  member             = "serviceAccount:${google_service_account.ci_rollback_watchdog.email}"
}

resource "google_service_account_iam_member" "ci_rollback_act_as_sim_runtime" {
  count              = var.deploy_mode == "serverless" ? 1 : 0
  service_account_id = google_service_account.sim_runtime[0].name
  role               = "roles/iam.serviceAccountUser"
  member             = "serviceAccount:${google_service_account.ci_rollback_watchdog.email}"
}

# Strictly read-only service account for scheduled Terraform drift detection (plan -lock=false),
# orphan-resource verification (scripts/ops/check_deploy_status.py), rollout status queries, and billing pricing lookup.
resource "google_service_account" "ci_drift_readonly" {
  account_id   = "settlebook-ci-drift-ro"
  display_name = "Settlebook GitHub Actions Read-Only Drift and Status Auditor"
  depends_on   = [google_project_service.required]
}

# Read-only least-privilege roles (avoids primitive roles/viewer and grants zero write/deploy/actAs rights).
resource "google_project_iam_member" "ci_drift_readonly_roles" {
  for_each = toset(var.deploy_mode == "serverless" ? [
    "roles/artifactregistry.reader",
    "roles/run.viewer",
    "roles/monitoring.viewer",
    "roles/logging.viewer",
    "roles/iam.securityReviewer",
    "roles/iam.workloadIdentityPoolViewer",
    "roles/compute.viewer",
    "roles/compute.networkViewer",
    "roles/cloudsql.viewer",
    "roles/secretmanager.viewer",
    "roles/serviceusage.serviceUsageConsumer",
    "roles/container.clusterViewer",
    "roles/cloudscheduler.viewer",
    "roles/vpcaccess.viewer",
    "roles/memorystore.viewer",
    "roles/networkconnectivity.viewer",
    "roles/pubsub.viewer",
  ] : [])
  project = var.project_id
  role    = each.value
  member  = "serviceAccount:${google_service_account.ci_drift_readonly.email}"
}

# Terraform google_secret_manager_secret_version refresh calls versions.access;
# scope secretAccessor strictly to the 6 Terraform-managed secrets on the read-only auditor only.
resource "google_secret_manager_secret_iam_member" "ci_drift_secret_versions" {
  for_each = var.deploy_mode == "serverless" ? {
    db_admin_password      = google_secret_manager_secret.db_admin_password.secret_id
    db_app_password        = google_secret_manager_secret.db_app_password.secret_id
    datasource_url         = google_secret_manager_secret.datasource_url.secret_id
    jwt_private_key        = google_secret_manager_secret.jwt_private_key.secret_id
    jwt_public_key         = google_secret_manager_secret.jwt_public_key.secret_id
    webhook_encryption_key = google_secret_manager_secret.webhook_encryption_key.secret_id
  } : {}
  project   = var.project_id
  secret_id = each.value
  role      = "roles/secretmanager.secretAccessor"
  member    = "serviceAccount:${google_service_account.ci_drift_readonly.email}"
}

resource "google_storage_bucket_iam_member" "ci_tfstate_reader" {
  count  = var.tfstate_bucket != "" ? 1 : 0
  bucket = var.tfstate_bucket
  role   = "roles/storage.objectViewer"
  member = "serviceAccount:${google_service_account.ci_drift_readonly.email}"
}

resource "google_billing_account_iam_member" "ci_billing_viewer" {
  count              = var.billing_account_id != "" ? 1 : 0
  billing_account_id = var.billing_account_id
  role               = "roles/billing.viewer"
  member             = "serviceAccount:${google_service_account.ci_drift_readonly.email}"
}

resource "google_iam_workload_identity_pool" "github" {
  workload_identity_pool_id = "settlebook-github-pool"
  display_name              = "Settlebook GitHub Actions Pool"
  depends_on                = [google_project_service.required]
}

resource "google_iam_workload_identity_pool_provider" "github" {
  # checkov:skip=CKV_GCP_125:attribute_condition enforces repository_owner, exact repository, and refs/heads/main
  workload_identity_pool_id          = google_iam_workload_identity_pool.github.workload_identity_pool_id
  workload_identity_pool_provider_id = "github-oidc"
  display_name                       = "GitHub Actions OIDC Provider"

  attribute_mapping = {
    "google.subject"             = "assertion.sub"
    "attribute.repository_owner" = "assertion.repository_owner"
    "attribute.repository"       = "assertion.repository"
    "attribute.ref"              = "assertion.ref"
    "attribute.job_workflow_ref" = "assertion.job_workflow_ref"
    "attribute.repo_env"         = "assertion.repository + ':' + (has(assertion.environment) ? assertion.environment : '_none_')"
  }

  attribute_condition = "assertion.repository_owner == '${split("/", var.github_repository)[0]}' && assertion.repository == '${var.github_repository}' && assertion.ref == 'refs/heads/main'"

  oidc {
    issuer_uri = "https://token.actions.githubusercontent.com"
  }
}

# Only jobs running inside protected GitHub Environments (production or development) may assume ci_deployer.
# Uses attribute.repo_env instead of raw google.subject so GitHub immutable subject IDs (use_immutable_subject=true) never break auth.
resource "google_service_account_iam_member" "github_wif_deployer_bindings" {
  for_each           = toset(["production", "development"])
  service_account_id = google_service_account.ci_deployer.name
  role               = "roles/iam.workloadIdentityUser"
  member             = "principalSet://iam.googleapis.com/${google_iam_workload_identity_pool.github.name}/attribute.repo_env/${var.github_repository}:${each.value}"
}

# Only emergency production-rollback environment and scheduled canary-watchdog.yml may assume ci_rollback_watchdog.
resource "google_service_account_iam_member" "github_wif_rollback_env_binding" {
  service_account_id = google_service_account.ci_rollback_watchdog.name
  role               = "roles/iam.workloadIdentityUser"
  member             = "principalSet://iam.googleapis.com/${google_iam_workload_identity_pool.github.name}/attribute.repo_env/${var.github_repository}:production-rollback"
}

resource "google_service_account_iam_member" "github_wif_watchdog_workflow_binding" {
  service_account_id = google_service_account.ci_rollback_watchdog.name
  role               = "roles/iam.workloadIdentityUser"
  member             = "principalSet://iam.googleapis.com/${google_iam_workload_identity_pool.github.name}/attribute.job_workflow_ref/${var.github_repository}/.github/workflows/canary-watchdog.yml@refs/heads/main"
}

# Only read-only audit/status workflows on main may assume ci_drift_readonly.
resource "google_service_account_iam_member" "github_wif_drift_workflow_bindings" {
  for_each = toset([
    "drift-check.yml",
    "rollout-control.yml",
    "terraform-ref-rollback.yml",
    "weekly-ops-report.yml",
  ])
  service_account_id = google_service_account.ci_drift_readonly.name
  role               = "roles/iam.workloadIdentityUser"
  member             = "principalSet://iam.googleapis.com/${google_iam_workload_identity_pool.github.name}/attribute.job_workflow_ref/${var.github_repository}/.github/workflows/${each.value}@refs/heads/main"
}

resource "google_billing_budget" "monthly_guard" {
  count           = var.billing_account_id != "" ? 1 : 0
  billing_account = var.billing_account_id
  display_name    = "Settlebook Monthly Budget Guard"

  budget_filter {
    projects               = ["projects/${data.google_project.current.number}"]
    credit_types_treatment = "INCLUDE_ALL_CREDITS"
  }

  amount {
    specified_amount {
      currency_code = var.budget_currency
      units         = tostring(var.monthly_budget_amount)
    }
  }

  threshold_rules {
    threshold_percent = 0.5
  }
  threshold_rules {
    threshold_percent = 0.8
  }
  threshold_rules {
    threshold_percent = 1.0
  }

  dynamic "all_updates_rule" {
    for_each = length(local.alert_notification_channels) > 0 ? [1] : []
    content {
      monitoring_notification_channels = local.alert_notification_channels
      disable_default_iam_recipients   = false
    }
  }
}
