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

# Keyless GitHub Actions OIDC Workload Identity Federation for Artifact Registry pushes & Cloud Run deployments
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

# Read-only least-privilege roles for scheduled drift detection (terraform plan -detailed-exitcode -lock=false)
# and orphan-resource verification (scripts/check_deploy_status.py). Avoids primitive roles/viewer.
resource "google_project_iam_member" "ci_drift_readonly_roles" {
  for_each = toset(var.deploy_mode == "serverless" ? [
    "roles/iam.securityReviewer",
    "roles/iam.workloadIdentityPoolViewer",
    "roles/compute.viewer",
    "roles/compute.networkViewer",
    "roles/cloudsql.viewer",
    "roles/secretmanager.viewer",
    "roles/serviceusage.serviceUsageViewer",
    "roles/container.clusterViewer",
    "roles/cloudscheduler.viewer",
    "roles/vpcaccess.viewer",
  ] : [])
  project = var.project_id
  role    = each.value
  member  = "serviceAccount:${google_service_account.ci_deployer.email}"
}

# Terraform google_secret_manager_secret_version refresh calls versions.access;
# scope secretAccessor strictly to the 5 Terraform-managed secrets instead of project-wide.
resource "google_secret_manager_secret_iam_member" "ci_drift_secret_versions" {
  for_each = var.deploy_mode == "serverless" ? {
    db_admin_password = google_secret_manager_secret.db_admin_password.secret_id
    db_app_password   = google_secret_manager_secret.db_app_password.secret_id
    datasource_url    = google_secret_manager_secret.datasource_url.secret_id
    jwt_private_key   = google_secret_manager_secret.jwt_private_key.secret_id
    jwt_public_key    = google_secret_manager_secret.jwt_public_key.secret_id
  } : {}
  project   = var.project_id
  secret_id = each.value
  role      = "roles/secretmanager.secretAccessor"
  member    = "serviceAccount:${google_service_account.ci_deployer.email}"
}

resource "google_storage_bucket_iam_member" "ci_tfstate_reader" {
  count  = var.tfstate_bucket != "" ? 1 : 0
  bucket = var.tfstate_bucket
  role   = "roles/storage.objectViewer"
  member = "serviceAccount:${google_service_account.ci_deployer.email}"
}

resource "google_billing_account_iam_member" "ci_billing_viewer" {
  count              = var.billing_account_id != "" ? 1 : 0
  billing_account_id = var.billing_account_id
  role               = "roles/billing.viewer"
  member             = "serviceAccount:${google_service_account.ci_deployer.email}"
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
  }

  attribute_condition = "assertion.repository_owner == '${split("/", var.github_repository)[0]}' && assertion.repository == '${var.github_repository}' && assertion.ref == 'refs/heads/main'"

  oidc {
    issuer_uri = "https://token.actions.githubusercontent.com"
  }
}

resource "google_service_account_iam_member" "github_wif_binding" {
  service_account_id = google_service_account.ci_deployer.name
  role               = "roles/iam.workloadIdentityUser"
  member             = "principalSet://iam.googleapis.com/${google_iam_workload_identity_pool.github.name}/attribute.repository/${var.github_repository}"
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
}
