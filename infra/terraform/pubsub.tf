locals {
  enable_raw_webhook_pubsub_buffer = var.deploy_mode == "serverless" && var.enable_raw_webhook_pubsub_buffer
}

# =============================================================================
# Serverless Raw Delivery Webhook Durable Buffer ($0.00/mo within 10 GiB/mo free tier)
# Buffers untouched raw webhook bytes at settlebook-web edge so PostgreSQL or
# settlebook-api outages incur zero order loss and drain automatically via OIDC push.
# =============================================================================

resource "google_pubsub_topic" "webhooks_raw" {
  count      = local.enable_raw_webhook_pubsub_buffer ? 1 : 0
  name       = "settlebook.webhooks.raw"
  labels     = local.common_labels
  depends_on = [google_project_service.required]
}

resource "google_pubsub_topic" "webhooks_raw_dlt" {
  count      = local.enable_raw_webhook_pubsub_buffer ? 1 : 0
  name       = "settlebook.webhooks.raw.dlt"
  labels     = local.common_labels
  depends_on = [google_project_service.required]
}

resource "google_pubsub_subscription" "webhooks_raw_push" {
  count  = local.enable_raw_webhook_pubsub_buffer ? 1 : 0
  name   = "settlebook.webhooks.raw.push.sub"
  topic  = google_pubsub_topic.webhooks_raw[0].id
  labels = local.common_labels

  ack_deadline_seconds       = 30
  message_retention_duration = "604800s" # 7 days

  retry_policy {
    minimum_backoff = "10s"
    maximum_backoff = "600s"
  }

  dead_letter_policy {
    dead_letter_topic     = google_pubsub_topic.webhooks_raw_dlt[0].id
    max_delivery_attempts = 5
  }

  push_config {
    push_endpoint = "${local.api_deterministic_url}/internal/pubsub/webhooks/raw"

    oidc_token {
      service_account_email = google_service_account.pubsub_push_invoker[0].email
      audience              = local.api_deterministic_url
    }
  }

  depends_on = [
    google_cloud_run_v2_service.api,
    google_cloud_run_v2_service_iam_member.api_internal_invoker_pubsub_push,
    google_service_account_iam_member.pubsub_agent_token_creator,
    google_pubsub_topic_iam_member.webhooks_raw_dlt_publisher,
  ]
}

resource "google_pubsub_subscription" "webhooks_raw_dlt_sub" {
  count  = local.enable_raw_webhook_pubsub_buffer ? 1 : 0
  name   = "settlebook.webhooks.raw.dlt.sub"
  topic  = google_pubsub_topic.webhooks_raw_dlt[0].id
  labels = local.common_labels

  message_retention_duration = "604800s" # 7 days for forensic replay
}

# =============================================================================
# Optional GKE Mode Outbox Voucher Pub/Sub Topics & Subscriptions
# =============================================================================

resource "google_pubsub_topic" "vouchers_created" {
  count      = var.deploy_mode == "gke" ? 1 : 0
  name       = "settlebook.vouchers.created"
  depends_on = [google_project_service.required]
}

resource "google_pubsub_topic" "vouchers_dead_letter" {
  count      = var.deploy_mode == "gke" ? 1 : 0
  name       = "settlebook.vouchers.created.dlt"
  depends_on = [google_project_service.required]
}

resource "google_pubsub_subscription" "vouchers_created_sub" {
  count = var.deploy_mode == "gke" ? 1 : 0
  name  = "settlebook.vouchers.created.sub"
  topic = google_pubsub_topic.vouchers_created[0].id

  ack_deadline_seconds       = 30
  message_retention_duration = "604800s" # 7 days

  retry_policy {
    minimum_backoff = "10s"
    maximum_backoff = "600s"
  }

  dead_letter_policy {
    dead_letter_topic     = google_pubsub_topic.vouchers_dead_letter[0].id
    max_delivery_attempts = 5
  }
}

resource "google_pubsub_subscription" "vouchers_dead_letter_sub" {
  count = var.deploy_mode == "gke" ? 1 : 0
  name  = "settlebook.vouchers.created.dlt.sub"
  topic = google_pubsub_topic.vouchers_dead_letter[0].id

  message_retention_duration = "604800s"
}
