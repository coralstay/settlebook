---
title: "GitHub Actions — OpenID Connect in Google Cloud Platform"
category: "gcp-kubernetes-gitops"
source_url: "https://docs.github.com/en/actions/how-tos/secure-your-work/security-harden-deployments/oidc-in-google-cloud-platform"
fetched_at: "2026-12-13T10:18:02Z"
http_status: 200
---

# GitHub Actions — OpenID Connect in Google Cloud Platform

> 원문 공식 문서: https://docs.github.com/en/actions/how-tos/secure-your-work/security-harden-deployments/oidc-in-google-cloud-platform (수집 시각: 2026-12-13T10:18:02Z)

Configuring OpenID Connect in Google Cloud Platform - GitHub Docs


Skip to main content


Skip to content


Collapse sidebar
Expand sidebar


In this article


# Configuring OpenID Connect in Google Cloud Platform


Use OpenID Connect within your workflows to authenticate with Google Cloud Platform.


Copy markdown
Copy markdownUse with any LLMView as Markdown (opens in new tab)Open page in another tabAsk Copilot (opens in new tab)Open directly in Copilot Chat


## In this article


## Overview

OpenID Connect (OIDC) allows your GitHub Actions workflows to access resources in Google Cloud Platform (GCP), without needing to store the GCP credentials as long-lived GitHub secrets.

This guide gives an overview of how to configure GCP to trust GitHub's OIDC as a federated identity, and includes a workflow example for the `google-github-actions/auth` action that uses tokens to authenticate to GCP and access resources.


## Prerequisites

-
To learn the basic concepts of how GitHub uses OpenID Connect (OIDC), and its architecture and benefits, see OpenID Connect.

-
Before proceeding, you must plan your security strategy to ensure that access tokens are only allocated in a predictable way. To control how your cloud provider issues access tokens, you must define at least one condition, so that untrusted repositories can’t request access tokens for your cloud resources. For more information, see OpenID Connect reference.

-
OIDC tokens requested for Dependabot update jobs have an `event_name` claim of `dynamic`. If your trust policy is intended to authorize only GitHub Actions workflows and your cloud provider supports conditions on `event_name`, allow only the event names expected by your workflows. For more information, see OpenID Connect reference.

For repositories created after July 15, 2026, and repository renames or transfers after that date, use an immutable default OIDC `sub` claim that includes owner and repository IDs (not available on GitHub Enterprise Server). Existing repositories keep the previous format unless they opt in. For more information, see OpenID Connect reference.


## Adding a Google Cloud Workload Identity Provider

To configure the OIDC identity provider in GCP, you will need to perform the following configuration. For instructions on making these changes, refer to the GCP documentation.

- Create a new identity pool.
- Configure the mapping and add conditions.
- Connect the new pool to a service account.
Additional guidance for configuring the identity provider:

- For security hardening, make sure you've reviewed OpenID Connect reference. For an example, see OpenID Connect reference.
- For the service account to be available for configuration, it needs to be assigned to the `roles/iam.workloadIdentityUser` role. For more information, see the GCP documentation.
- The Issuer URL to use: `https://token.actions.githubusercontent.com`

## Updating your GitHub Actions workflow

To update your workflows for OIDC, you will need to make two changes to your YAML:

- Add permissions settings for the token.
- Use the `google-github-actions/auth` action to exchange the OIDC token (JWT) for a cloud access token.

Note

 When environments are used in workflows or in OIDC policies, we recommend adding protection rules to the environment for additional security. For example, you can configure deployment rules on an environment to restrict which branches and tags can deploy to the environment or access environment secrets. For more information, see Managing environments for deployment.


### Adding permissions settings

The job or workflow run requires a `permissions` setting with `id-token: write` to allow GitHub's OIDC provider to create a JSON Web Token for every run.


Note

 Setting `id-token: write` in the workflow’s permissions does not give the workflow permission to modify or write to any resources. Instead, it only allows the workflow to request (fetch) and use (set) an OIDC token for an action or step. This token is then used to authenticate with external services using a short-lived access token.

For detailed information on required permissions, configuration examples, and advanced scenarios, see OpenID Connect reference.


### Requesting the access token

The `google-github-actions/auth` action receives a JWT from the GitHub OIDC provider, and then requests an access token from GCP. For more information, see the GCP documentation.

This example has a job called `Get_OIDC_ID_token` that uses actions to request a list of services from GCP.

- `WORKLOAD-IDENTITY-PROVIDER`: Replace this with the path to your identity provider in GCP. For example, `projects/example-project-id/locations/global/workloadIdentityPools/name-of-pool/providers/name-of-provider`
- `SERVICE-ACCOUNT`: Replace this with the name of your service account in GCP.
This action exchanges a GitHub OIDC token for a Google Cloud access token, using Workload Identity Federation.


```
# This workflow uses actions that are not certified by GitHub.
# They are provided by a third-party and are governed by
# separate terms of service, privacy policy, and support
# documentation.
name: List services in GCP
on:
  pull_request:
    branches:
      - main

permissions:
  id-token: write

jobs:
  Get_OIDC_ID_token:
    runs-on: ubuntu-latest
    steps:
    - id: 'auth'
      name: 'Authenticate to GCP'
      uses: 'google-github-actions/auth@f1e2d3c4b5a6f7e8d9c0b1a2c3d4e5f6a7b8c9d0'
      with:
          create_credentials_file: 'true'
          workload_identity_provider: 'WORKLOAD-IDENTITY-PROVIDER'
          service_account: 'SERVICE-ACCOUNT'
    - id: 'gcloud'
      name: 'gcloud'
      run: |-
        gcloud auth login --brief --cred-file="${{ steps.auth.outputs.credentials_file_path }}"
        gcloud services list

```


## Further reading

- Using OpenID Connect with reusable workflows
- Self-hosted runners reference
