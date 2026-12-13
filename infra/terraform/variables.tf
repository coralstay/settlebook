variable "project_id" {
  description = "Google Cloud Platform project ID"
  type        = string
}

variable "region" {
  description = "Google Cloud region (Seoul)"
  type        = string
  default     = "asia-northeast3"
}

variable "github_repository" {
  description = "GitHub owner/repo permitted to authenticate via Workload Identity Federation"
  type        = string
  default     = "coralstay/settlebook"
}

variable "cluster_name" {
  description = "Google Kubernetes Engine Autopilot cluster name"
  type        = string
  default     = "settlebook-autopilot"
}

variable "db_tier" {
  description = "Cloud SQL PostgreSQL 17 machine tier"
  type        = string
  default     = "db-f1-micro"
}

variable "billing_account_id" {
  description = "Optional Google Cloud billing account ID for monthly budget alert"
  type        = string
  default     = ""
}

variable "budget_currency" {
  description = "Currency code matching the Google Cloud billing account (e.g. KRW or USD)"
  type        = string
  default     = "USD"
}

variable "monthly_budget_amount" {
  description = "Monthly net out-of-pocket spending budget threshold after GCP credits (default $10 USD)"
  type        = number
  default     = 10
}

variable "authorized_control_plane_cidrs" {
  description = "CIDR blocks authorized to reach the GKE control plane endpoint"
  type = list(object({
    cidr_block   = string
    display_name = string
  }))
  default = [
    {
      cidr_block   = "10.10.0.0/20"
      display_name = "gke-internal-subnet"
    }
  ]
}
