# TFLint configuration for Settlebook Terraform (built-in Terraform recommended ruleset; runs offline).
plugin "terraform" {
  enabled = true
  preset  = "recommended"
}

# Explicit variable types and descriptions are already enforced across variables.tf;
# disallow unused declarations and deprecated syntax on every CI run.
rule "terraform_unused_declarations" {
  enabled = true
}

rule "terraform_deprecated_interpolation" {
  enabled = true
}

rule "terraform_typed_variables" {
  enabled = true
}

rule "terraform_documented_variables" {
  enabled = true
}

rule "terraform_documented_outputs" {
  enabled = false
}

rule "terraform_standard_module_structure" {
  enabled = false
}

rule "terraform_required_version" {
  enabled = true
}

rule "terraform_required_providers" {
  enabled = true
}
