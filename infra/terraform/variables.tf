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

variable "monthly_budget_usd" {
  description = "Monthly spending budget threshold in USD"
  type        = number
  default     = 50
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
