# Terraform 1.5+ continuous validation check blocks (evaluated on every plan, apply, and scheduled drift-check).
# These checks emit non-blocking warnings if an invariant is violated, complementing hard lifecycle preconditions/postconditions.

check "serverless_scale_to_zero_and_isolation" {
  assert {
    condition = var.deploy_mode != "serverless" || (
      length(google_cloud_run_v2_service.web) == 1
      && length(google_cloud_run_v2_service.api) == 1
      && length(google_cloud_run_v2_service.simulator) == 1
      && length(google_container_cluster.autopilot) == 0
      && length(google_compute_global_address.ingress_ip) == 0
    )
    error_message = "serverless mode must provision exactly 3 Cloud Run services and zero GKE/static-IP resources."
  }

  assert {
    condition = var.deploy_mode != "serverless" || var.capacity_tier != "tier0" || (
      length(google_compute_security_policy.settlebook_waf) == 0
      && length(google_memorystore_instance.valkey) == 0
      && length(google_sql_database_instance.postgres_read_pool) == 0
    )
    error_message = "tier0 serverless guardrail must provision zero Cloud Armor, Memorystore Valkey, and Read Pool resources."
  }

  assert {
    condition = var.deploy_mode != "serverless" || (
      google_cloud_run_v2_service.web[0].ingress == local.effective_web_ingress
      && google_cloud_run_v2_service.api[0].ingress == "INGRESS_TRAFFIC_INTERNAL_ONLY"
      && google_cloud_run_v2_service.simulator[0].ingress == "INGRESS_TRAFFIC_INTERNAL_ONLY"
    )
    error_message = "settlebook-web must enforce effective_web_ingress (INTERNAL_LOAD_BALANCER when Cloud Armor + HTTPS LB active, else ALL); settlebook-api and external-simulator must stay INGRESS_TRAFFIC_INTERNAL_ONLY."
  }

  assert {
    condition = var.deploy_mode != "serverless" || var.capacity_tier != "tier0" || (
      google_cloud_run_v2_service.web[0].template[0].scaling[0].min_instance_count == 0
      && google_cloud_run_v2_service.api[0].template[0].scaling[0].min_instance_count == 0
      && google_cloud_run_v2_service.simulator[0].template[0].scaling[0].min_instance_count == 0
      && google_cloud_run_v2_service.web[0].template[0].containers[0].resources[0].cpu_idle
      && google_cloud_run_v2_service.api[0].template[0].containers[0].resources[0].cpu_idle
      && google_cloud_run_v2_service.simulator[0].template[0].containers[0].resources[0].cpu_idle
    )
    error_message = "tier0 Cloud Run services must stay scale-to-zero (min_instance_count = 0, cpu_idle = true)."
  }
}

check "cloudsql_private_durability_and_connection_budget" {
  assert {
    condition = (
      !google_sql_database_instance.postgres.settings[0].ip_configuration[0].ipv4_enabled
      && google_sql_database_instance.postgres.settings[0].ip_configuration[0].ssl_mode == "ENCRYPTED_ONLY"
      && google_sql_database_instance.postgres.settings[0].backup_configuration[0].point_in_time_recovery_enabled
      && (var.capacity_tier != "tier0" || google_sql_database_instance.postgres.settings[0].disk_size <= 20)
    )
    error_message = "Cloud SQL must remain private-IP-only, TLS-only, PITR-enabled, and <= 20 GB disk in tier0."
  }

  assert {
    condition = (
      var.deploy_mode != "serverless"
      || (google_cloud_run_v2_service.api[0].template[0].scaling[0].max_instance_count * local.active_capacity_profile.hikari_max_pool_size + 2 <= local.active_capacity_profile.db_max_connections_budget)
    )
    error_message = "API max instances * HikariCP pool + headroom (2) must stay within active tier Cloud SQL connection budget."
  }
}

check "wif_repository_owner_guard" {
  assert {
    condition = (
      strcontains(google_iam_workload_identity_pool_provider.github.attribute_condition, "assertion.repository_owner")
      && strcontains(google_iam_workload_identity_pool_provider.github.attribute_condition, "refs/heads/main")
      && lookup(google_iam_workload_identity_pool_provider.github.attribute_mapping, "attribute.job_workflow_ref", "") == "assertion.job_workflow_ref"
      && strcontains(lookup(google_iam_workload_identity_pool_provider.github.attribute_mapping, "attribute.repo_env", ""), "has(assertion.environment)")
    )
    error_message = "GitHub Actions OIDC Workload Identity Federation must enforce repository_owner, refs/heads/main, attribute.job_workflow_ref, and attribute.repo_env mapping."
  }

  assert {
    condition = (
      google_service_account.ci_deployer.account_id != google_service_account.ci_rollback_watchdog.account_id
      && google_service_account.ci_deployer.account_id != google_service_account.ci_drift_readonly.account_id
      && google_service_account.ci_rollback_watchdog.account_id != google_service_account.ci_drift_readonly.account_id
    )
    error_message = "Deployer, rollback/watchdog, and read-only drift service accounts must remain separated."
  }
}

check "tier1_tier2_waf_and_otlp_completeness" {
  assert {
    condition     = !var.enable_otlp_export || var.otlp_endpoint_url != ""
    error_message = "enable_otlp_export = true requires an explicit otlp_endpoint_url so Cloud Run does not retry dead localhost:4318."
  }

  assert {
    condition     = var.deploy_mode != "serverless" || var.capacity_tier == "tier0" || var.frontend_cdn_host != ""
    error_message = "capacity_tier tier1/tier2 requires frontend_cdn_host so Cloud Armor WAF + External HTTPS Load Balancer locks settlebook-web ingress."
  }
}
