# Google Cloud Armor WAF & per-IP rate limiting policy for GKE Ingress or Tier 1/2 Serverless Cloud CDN (OWASP CRS + A07 Login Throttle)
resource "google_compute_security_policy" "settlebook_waf" {
  count       = local.enable_cloud_armor ? 1 : 0
  name        = "settlebook-waf-policy"
  description = "OWASP SQLi/XSS/LFI/RCE protection and login/global rate limiting for Settlebook"

  advanced_options_config {
    json_parsing = "STANDARD"
    log_level    = "VERBOSE"
  }

  rule {
    action   = "deny(403)"
    priority = 1000
    match {
      expr {
        expression = "evaluatePreconfiguredWaf('sqli-v33-stable', {'sensitivity': 1})"
      }
    }
    description = "Block SQL injection attempts (OWASP CRS)"
  }

  rule {
    action   = "deny(403)"
    priority = 1100
    match {
      expr {
        expression = "evaluatePreconfiguredWaf('xss-v33-stable', {'sensitivity': 1})"
      }
    }
    description = "Block Cross-Site Scripting attempts (OWASP CRS)"
  }

  rule {
    action   = "deny(403)"
    priority = 1120
    match {
      expr {
        expression = "evaluatePreconfiguredWaf('lfi-v33-stable', {'sensitivity': 1})"
      }
    }
    description = "Block Local File Inclusion / Path Traversal attempts (OWASP CRS)"
  }

  rule {
    action   = "deny(403)"
    priority = 1140
    match {
      expr {
        expression = "evaluatePreconfiguredWaf('rce-v33-stable', {'sensitivity': 1})"
      }
    }
    description = "Block Remote Code Execution attempts (OWASP CRS)"
  }

  rule {
    action   = "throttle"
    priority = 1180
    match {
      expr {
        expression = "request.path.matches('^/api/v1/auth/login')"
      }
    }
    rate_limit_options {
      conform_action = "allow"
      exceed_action  = "deny(429)"
      enforce_on_key = "IP"
      rate_limit_threshold {
        count        = 30
        interval_sec = 60
      }
    }
    description = "Per-IP brute-force protection on /api/v1/auth/login (30 req/min)"
  }

  rule {
    action   = "throttle"
    priority = 1200
    match {
      versioned_expr = "SRC_IPS_V1"
      config {
        src_ip_ranges = ["*"]
      }
    }
    rate_limit_options {
      conform_action = "allow"
      exceed_action  = "deny(429)"
      enforce_on_key = "IP"
      rate_limit_threshold {
        count        = 1000
        interval_sec = 60
      }
    }
    description = "Per-IP global rate limiting (1000 req/min)"
  }

  rule {
    action   = "allow"
    priority = 2147483647
    match {
      versioned_expr = "SRC_IPS_V1"
      config {
        src_ip_ranges = ["*"]
      }
    }
    description = "Default allow rule"
  }

  depends_on = [google_project_service.required]
}
