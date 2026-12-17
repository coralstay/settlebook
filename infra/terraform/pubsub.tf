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
