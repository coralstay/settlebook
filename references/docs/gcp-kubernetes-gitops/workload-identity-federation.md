---
title: "Google Cloud IAM — Workload Identity Federation for GitHub Actions"
category: "gcp-kubernetes-gitops"
source_url: "https://cloud.google.com/iam/docs/workload-identity-federation-with-deployment-pipelines"
fetched_at: "2026-12-13T10:18:01Z"
http_status: 200
---

# Google Cloud IAM — Workload Identity Federation for GitHub Actions

> 원문 공식 문서: https://cloud.google.com/iam/docs/workload-identity-federation-with-deployment-pipelines (수집 시각: 2026-12-13T10:18:01Z)

Configure Workload Identity Federation with deployment pipelines  |  Identity and Access Management (IAM)  |  Google Cloud Documentation         Skip to main content


 /         Console
-  English
-  Deutsch
-  Español
-  Español – América Latina
-  Français
-  Indonesia
-  Italiano
-  Português
-  Português – Brasil
-  עברית
-  中文 – 简体
-  中文 – 繁體
-  日本語
-  한국어     Sign in


-   IAM
-
  Identity and Access Management (IAM)
 Start free


-   Home
-
  Documentation
-
  Security
-
  IAM
-
  Identity and Access Management (IAM)
-
  Guides          Send feedback

#  Configure Workload Identity Federation with deployment pipelines    Stay organized with collections   Save and categorize content based on your preferences.


Workload Identity Federation lets your deployment pipelines authenticate to Google Cloud by using OpenID Connect (OIDC) tokens to obtain short-lived Google Cloud credentials. This approach helps you avoid the maintenance overhead and security risks of managing service account keys.

You can configure federation for continuous integration and continuous delivery (CI/CD) platforms such as Azure DevOps, Bitbucket Pipelines, GitHub Actions, GitLab SaaS, and HCP Terraform.


## Before you begin

-
Verify that you have the permissions required to complete this guide.

-
Set up authentication.


Select the tab for how you plan to use the samples on this page:


### Console

 When you use the Google Cloud console to access Google Cloud services and APIs, you don't need to set up authentication.


### gcloud

In the Google Cloud console, activate Cloud Shell.

Activate Cloud Shell

 At the bottom of the Google Cloud console, a Cloud Shell session starts and displays a command-line prompt. Cloud Shell is a shell environment with the Google Cloud CLI already installed and with values already set for your current project. It can take a few seconds for the session to initialize.


### Python

 To use the Python samples on this page in a local development environment, install and initialize the gcloud CLI, and then set up Application Default Credentials with your user credentials.

-
 Install the Google Cloud CLI.

-
If you're using an external identity provider (IdP), you must first  sign in to the gcloud CLI with your federated identity.

-
 If you're using a local shell, then create local authentication credentials for your user account:


```
gcloud auth application-default login
```


You don't need to do this if you're using Cloud Shell.

 If an authentication error is returned, and you are using an external identity provider (IdP), confirm that you have  signed in to the gcloud CLI with your federated identity.

 For more information, see  Set up ADC for a local development environment in the Google Cloud authentication documentation.


### Required roles


 To get the permissions that you need to configure Workload Identity Federation, ask your administrator to grant you the Workload Identity Pool Admin  (`roles/iam.workloadIdentityPoolAdmin`) IAM role on the project. For more information about granting roles, see Manage access to projects, folders, and organizations.

 You might also be able to get the required permissions through custom roles or other predefined roles.

Alternatively, the IAM Owner (`roles/owner`) basic role also includes permissions to configure identity federation. You should not grant basic roles in a production environment, but you can grant them in a development or test environment.


## Prepare your external IdP


###  Azure DevOps

To let an Azure DevOps pipeline authenticate to Google Cloud, you first configure a service connection for Azure Resource Manager. This connection lets the pipeline obtain an ID token, which it can then exchange for Google Cloud credentials.

To create a service connection for Azure Resource Manager, do the following:

- In Azure DevOps, open your project and go to Project Settings.
- Go to Pipelines > Service connections.
- Click Create service connection.
- Select Azure Resource Manager.
- Click Next.
-
Configure the following settings:

- Identity type: App registration (automatic)
- Credential: Workload identity federation
-
Scope level: Subscription.

You must select a subscription even if you're not planning to use the service connection to access Azure resources.

-
Service connection name: Enter a name such as `google-cloud`.

-
Click Save.

-
In Workload Identity federation details, find the following identifiers:

- Issuer: uniquely identifies your Azure DevOps organization
- Subject identifier: uniquely identifies the service connection
Save these identifiers for one of the next steps.

Azure DevOps automatically grants the service connection's service principal access to the Azure subscription that you selected. We recommend that you reduce this access by doing the following:

- Click Manage service connection roles.
- Click Role assignments.
- Find the role assignment for the service connection and remove it or replace it with a role assignment that uses a less-privileged role.


###  Bitbucket Pipelines

To configure a workload identity provider for Bitbucket Pipelines, you must obtain your workspace-specific OIDC issuer URL and audience:

- In Bitbucket, go to your workspace or repository settings.
- Under Pipelines, click OpenID Connect.
-
Note the following values:

- Identity provider URL: The workspace issuer URL, formatted as `https://api.bitbucket.org/2.0/workspaces/WORKSPACE/pipelines-config/identity/oidc`.
- Audience: The workspace Atlassian Resource Identifier (ARI), formatted as `ari:cloud:bitbucket::workspace/WORKSPACE_UUID`.
Save these values for the configuration steps.


###  GitHub Actions

You don't need to make any configuration changes in your GitHub account.

After you configure a workload identity pool to trust your GitHub repository, you can let workflows in that repository use their GitHub OIDC token to obtain short-lived Google Cloud credentials.


###  GitLab SaaS

You don't need to make any configuration changes in your GitLab account.

After you configure a workload identity pool to trust your GitLab group, you can enable Workload Identity Federation for individual CI/CD jobs.


###  HCP Terraform

You don't need to make any configuration changes in your HCP Terraform account.

After you configure a workload identity pool to trust HCP Terraform, you can enable Workload Identity Federation for individual workspaces.


## Configure Workload Identity Federation

Perform these steps for each Azure DevOps project, Bitbucket workspace, GitHub organization, GitLab group, or HCP Terraform organization.

To start configuring Workload Identity Federation, do the following:

-
In the Google Cloud console, on the project selector page, select or create a Google Cloud project.

Roles required to select or create a project

-  Select a project: Selecting a project doesn't require a specific IAM role—you can select any project that you've been granted a role on.
-  Create a project: To create a project, you need the Project Creator role (`roles/resourcemanager.projectCreator`), which contains the `resourcemanager.projects.create` permission. Learn how to grant roles.
Go to project selector
  It's best to  use a dedicated project to manage workload identity pools and providers.
-
 Verify that billing is enabled for your Google Cloud project.

 Enable the IAM, Resource Manager, Service Account Credentials, and Security Token Service APIs, if any are not already enabled.

Roles required to enable APIs

 To enable APIs, you need the `serviceusage.services.enable` permission. If you created the project, then you likely already have this permission through the Owner role (`roles/owner`). Otherwise, you can get this permission through the Service Usage Admin role (`roles/serviceusage.serviceUsageAdmin`). Learn how to grant roles.

Enable the APIs


### Define an attribute mapping

The environment-specific credentials of your deployment pipeline can contain multiple attributes, and you must decide which attribute you want to use as subject identifier (`google.subject`) in Google Cloud.

Optionally, you can map additional attributes. You can then refer to these additional attributes when you grant access to resources.


###  Azure DevOps

The Azure DevOps ID token includes a `sub` claim that contains the subject identifier of your service connection. The subject identifier follows this format:


```

PREFIX/sc/SERVICE_CONNECTION

```


The length of this subject identifier exceeds 127 characters, which is the maximum permitted length for `google.subject`. To work around this limitation, use the following attribute mapping:


```

google.subject=assertion.sub.split('/sc/')[1]

```


This mapping uses the part of the `sub` claim following `/sc/` as the subject, which uniquely identifies the service connection. When you grant roles to the external identity, use the part of the Subject identifier that follows `/sc/` (as shown in your service connection details) as the subject.


###  Bitbucket Pipelines

Your attribute mappings can use any of the claims in the Bitbucket Pipelines OIDC token. Bitbucket controls these token claim keys and values.

At minimum, you must map `google.subject` to `assertion.sub`:


```

google.subject=assertion.sub

```


Other claim attributes can include the following:

- `repositoryUuid`: The unique UUID of the repository—for example, `"{12345678-1234-1234-1234-123456789abc}"`.
- `workspaceUuid`: The unique UUID of the workspace—for example, `"{87654321-4321-4321-4321-cba987654321}"`.
- `branchName`: The name of the Git branch running the pipeline—for example, `"main"`.
- `deploymentEnvironmentUuid`: The UUID of the deployment environment, if configured.
The following attribute mapping sets `google.subject` and includes additional attributes for repository and workspace UUIDs:


```

google.subject=assertion.sub
attribute.repository_uuid=assertion.repositoryUuid
attribute.workspace_uuid=assertion.workspaceUuid

```


###  GitHub Actions

Your attribute mappings can use any of the claims in the GitHub Actions OIDC token. These token claim keys and their values are controlled by GitHub. At minimum, you should map `google.subject` to `assertion.sub`, which corresponds to the GitHub Actions OIDC token subject:


```

google.subject=assertion.sub

```


The value for the GitHub Actions OIDC token subject can vary depending on the source event. Other claim attributes can include:

-
`repository`: Contains the owner and repository name–for example `"google/guava"`.

-
`repository_id`: Contains the unique repository ID–for example `"20300177"`.

-
`repository_owner`: Contains the owner, which can be a username or the name of a GitHub organization–for example `"google"`.

-
`repository_owner_id`: Contains the unique owner ID–for example `"1342004"`.

This list is a subset of the possible claims–see the GitHub documentation on example claims for a complete list. Be sure to map any claims that you plan to use as attribute conditions or as part of a future `principalSet` condition.
 Important: Using "name" fields like `repository` and `repository_owner` increases the chances of cybersquatting and typosquatting attacks. If you delete your GitHub repository or GitHub organization, someone may be able to claim that same name and establish an identity. To protect against this situation, use the numeric `*_id` fields instead, which are unique and can't be reused.


###  GitLab SaaS

Your attribute mappings can use the claims embedded in the GitLab ID token as source attributes, including the following:

- `sub`: the project name and Git reference—for example, `project_path:groupname/projectname:ref_type:branch:ref:main`.
- `namespace_id`: the unique group ID.
- `project_id`: the unique project ID.
- `user_id`: the unique user ID.
- `environment`: the environment that the job applies to.
- `ref_path`: the Git reference—for example `refs/heads/main`.
The following attribute mapping sets `google.subject` to the `sub` claim from the GitLab ID token. Because the `sub` claim contains both the project name and Git reference, this mapping lets you control access by repository and branch:


```

google.subject=assertion.sub

```


Controlling access by repository and branch can be useful if certain branches (for example, `main`) need different access to resources than other branches (for example, feature branches).

In some cases, it might be sufficient to only differentiate access by project or group. The following mapping therefore includes two additional attributes that contain the GitLab `project_id` and `namespace_id`:


```

google.subject=assertion.sub
attribute.project_id=assertion.project_id
attribute.namespace_id=assertion.namespace_id

```


###  HCP Terraform

Your attribute mappings can use the claims embedded in the HCP Terraform OIDC token, including the following:

- `terraform_organization_id`: Contains the unique ID of the organization—for example `org-xxxxxxxxxxxxxxxx`.
- `terraform_workspace_id`: Contains the unique ID of the workspace—for example `ws-xxxxxxxxxxxxxxxx`.
- `terraform_workspace_name`: Contains the display name of the workspace.
- `sub`: Contains the display name of the organization, workspace, and phase—for example `organization:example-org:workspace:example-workspace:run_phase:apply`.
The following attribute mapping sets `google.subject` to the `terraform_workspace_id` claim from the HCP Terraform OIDC token:


```

google.subject=assertion.terraform_workspace_id

```


This mapping lets you control access to Google Cloud resources by workspace.


### Define an attribute condition

Attribute conditions are CEL expressions that can check assertion attributes and target attributes. If the attribute condition evaluates to `true` for a given credential, the credential is accepted. Otherwise, the credential is rejected. You must have an attribute mapping for all attribute condition fields.
 Warning: GitHub, GitLab SaaS, and HCP Terraform use a single issuer URL across all organizations and some of the claims embedded in OIDC tokens might not be unique to your organization. To help protect against spoofing threats, you must use an attribute condition that restricts access to tokens issued by your GitHub organization, GitLab group, or HCP Terraform organization.


###  Azure DevOps

To restrict access to your Azure DevOps application (service principal), use the following attribute condition:


```

assertion.oid=='APPLICATION_OBJECT_ID'

```


Replace `APPLICATION_OBJECT_ID` with the Entra object ID of the Azure DevOps application.


###  Bitbucket Pipelines

Use the following attribute condition to restrict access to tokens issued by your Bitbucket repository:


```

assertion.repositoryUuid=='REPOSITORY_UUID'

```


Replace `REPOSITORY_UUID` with the UUID of your Bitbucket repository (including the enclosing curly braces)—for example, `'{12345678-1234-1234-1234-123456789abc}'`.

Optionally, extend the attribute condition to restrict access to a specific branch or deployment environment:


```

assertion.repositoryUuid=='REPOSITORY_UUID' && assertion.branchName=='main'

```


###  GitHub Actions

Use the following attribute condition to restrict access to tokens issued by your GitHub organization:


```

assertion.repository_owner=='ORGANIZATION'

```


Replace `ORGANIZATION` with the name of your GitHub organization.

Optionally, extend the attribute condition to restrict access to a subset of workflows or branches. For example, the following condition limits access to workflows that use the Git branch `main`:


```

assertion.repository_owner=='ORGANIZATION' && assertion.ref=='refs/heads/main'

```


###  GitLab SaaS

Use the following attribute condition to restrict access to tokens issued by your GitLab group


```

assertion.namespace_id=='GROUP_ID'

```


Replace `GROUP_ID` with the group ID that's shown on your GitLab group's home page.

Optionally, extend the attribute condition to restrict access to a subset of projects, branches, or environments. For example, the following condition limits access to jobs that use the environment `production`:


```

assertion.namespace_id=='GROUP_ID' && assertion.environment=='production'

```


###  HCP Terraform

Use the following attribute condition to restrict access to tokens issued by your HCP Terraform organization:


```

assertion.terraform_organization_id=='ORGANIZATION_ID'

```


Replace `ORGANIZATION_ID` with the unique ID of your organization—for example `org-xxxxxxxxxxxxxxxx`. Optionally, extend the attribute condition to restrict access to a subset of workflows or branches. For example, the following attribute condition limits access to a specific workspace:


```

assertion.terraform_organization_id=='ORGANIZATION_ID' && assertion.terraform_workspace_id=='WORKSPACE_ID'

```


### Create the workload identity pool and provider

You've now collected all the information you need to create a workload identity pool and provider:


###  Console

-
In the Google Cloud console, go to the New workload provider and pool page.

Go to New workload provider and pool

-
Under Create an identity pool, enter the following:

- Name: Name for the pool. The name is also used as the pool ID. You can't change the pool ID later.
- Description: Text that describes the purpose of the pool.
-
Click Continue.

-
Configure provider settings:


###  Azure DevOps

- Select a provider: OpenID Connect (OIDC).
- Provider name: the name of the Azure DevOps project, or a custom name.
- Provider ID: the name of the Azure DevOps project, or a custom ID. You cannot change the provider ID later.
- Issuer URL: the service connection issuer that you've looked up previously.
-
Audiences: Select Allowed audiences and enter the following value:


```

fb60f99c-7a34-4190-8149-302f77469936

```


This ID is the application ID of the Azure Token Exchange Endpoint.


###  Bitbucket Pipelines

- Select a provider: OpenID Connect (OIDC).
- Provider name: Name for the provider.
- Provider ID: ID for the provider. You cannot change the provider ID later.
- Issuer URL: The workspace issuer URL that you looked up previously—for example, `https://api.bitbucket.org/2.0/workspaces/WORKSPACE/pipelines-config/identity/oidc`.
- Audiences: Select Allowed audiences and enter the workspace audience that you looked up previously—for example, `ari:cloud:bitbucket::workspace/WORKSPACE_UUID`.


###  GitHub Actions

- Select a provider: OpenID Connect (OIDC).
- Provider name: Name for the provider.
- Provider ID: ID for the provider. You cannot change the provider ID later.
- Issuer URL: `https://token.actions.githubusercontent.com/`
- Audiences: Default audience


###  GitLab SaaS

- Select a provider: OpenID Connect (OIDC).
- Provider name: Name for the provider.
- Provider ID: ID for the provider. You cannot change the provider ID later.
- Issuer URL: `https://gitlab.com`
- Audiences: Default audience


###  HCP Terraform

- Select a provider: OpenID Connect (OIDC).
- Provider name: Name for the provider.
- Provider ID: ID for the provider. You cannot change the provider ID later.
- Issuer URL: `https://app.terraform.io`
- Audiences: Default audience

-
Click Continue.

-
Under Configure provider attributes, add the attribute mappings that you've identified previously.

-
Under Attribute conditions, enter the attribute condition that you've identified previously.

-
Click Save to create the workload identity pool and provider.


###  gcloud

-
Create a new workload identity pool:


```

gcloud iam workload-identity-pools create POOL_ID \
    --location="global" \
    --description="DESCRIPTION" \
    --display-name="DISPLAY_NAME"

```


Replace the following values:

- `POOL_ID`: the unique ID for the pool
- `DISPLAY_NAME`: the name of the pool
- `DESCRIPTION`: the description of the pool. This description appears when granting access to pool identities
-
Add a workload identity pool provider:


###  Azure DevOps


```

gcloud iam workload-identity-pools providers create-oidc PROVIDER_ID \
    --location="global" \
    --workload-identity-pool="POOL_ID" \
    --issuer-uri="ISSUER" \
    --allowed-audiences="AUDIENCE" \
    --attribute-mapping="MAPPINGS" \
    --attribute-condition="CONDITIONS"

```


Replace the following values:

- `PROVIDER_ID`: the name of the Azure DevOps project, or a custom ID for the provider.
- `POOL_ID`: the ID of the pool
- `ISSUER`: the service connection issuer that you've looked up previously.
- `AUDIENCE`: the allowed audience. For new connections, enter the fixed application ID: `fb60f99c-7a34-4190-8149-302f77469936`.
- `MAPPINGS`: a comma-separated list of attribute mappings that you've identified previously
- `CONDITIONS`: the attribute condition that you identified previously


###  Bitbucket Pipelines


```

gcloud iam workload-identity-pools providers create-oidc PROVIDER_ID \
    --location="global" \
    --workload-identity-pool="POOL_ID" \
    --issuer-uri="ISSUER" \
    --allowed-audiences="AUDIENCE" \
    --attribute-mapping="MAPPINGS" \
    --attribute-condition="CONDITIONS"

```


Replace the following values:

- `PROVIDER_ID`: the unique ID for the provider
- `POOL_ID`: the ID of the pool
- `ISSUER`: the workspace issuer URL that you looked up previously—for example, `https://api.bitbucket.org/2.0/workspaces/WORKSPACE/pipelines-config/identity/oidc`
- `AUDIENCE`: the workspace audience that you looked up previously—for example, `ari:cloud:bitbucket::workspace/WORKSPACE_UUID`
- `MAPPINGS`: a comma-separated list of attribute mappings that you've identified previously
- `CONDITIONS`: the attribute condition that you identified previously


###  GitHub Actions


```

gcloud iam workload-identity-pools providers create-oidc PROVIDER_ID \
    --location="global" \
    --workload-identity-pool="POOL_ID" \
    --issuer-uri="https://token.actions.githubusercontent.com/" \
    --attribute-mapping="MAPPINGS" \
    --attribute-condition="CONDITIONS"

```


Replace the following values:

- `PROVIDER_ID`: the unique ID for the provider
- `POOL_ID`: the ID of the pool
- `MAPPINGS`: a comma-separated list of attribute mappings that you've identified previously
- `CONDITIONS`: the attribute condition that you identified previously


###  GitLab SaaS


```

gcloud iam workload-identity-pools providers create-oidc PROVIDER_ID \
    --location="global" \
    --workload-identity-pool="POOL_ID" \
    --issuer-uri="https://gitlab.com" \
    --attribute-mapping="MAPPINGS" \
    --attribute-condition="CONDITIONS"

```


Replace the following values:

- `PROVIDER_ID`: the unique ID for the provider
- `POOL_ID`: the ID of the pool
- `MAPPINGS`: a comma-separated list of attribute mappings that you've identified previously
- `CONDITIONS`: the attribute condition that you identified previously


###  HCP Terraform


```

gcloud iam workload-identity-pools providers create-oidc PROVIDER_ID \
    --location="global" \
    --workload-identity-pool="POOL_ID" \
    --issuer-uri="https://app.terraform.io" \
    --attribute-mapping="MAPPINGS" \
    --attribute-condition="CONDITIONS"

```


Replace the following values:

- `PROVIDER_ID`: the unique ID for the provider.
- `POOL_ID`: the ID of the pool.
- `MAPPINGS`: a comma-separated list of attribute mappings that you've identified previously.
- `CONDITIONS`: the attribute condition that you've identified previously.

 Note: The prefix `gcp-` is reserved and can't be used in a pool or provider ID.

### Update attribute condition on a workload identity provider

This section describes how you can update the attribute condition on an existing workload identity pool provider to restrict access to tokens issued by your Azure DevOps organization, Bitbucket repository, GitHub organization, GitLab group, or HCP Terraform organization.

To find the recommended attribute condition for your pipeline, see Define an attribute condition.


###  Console

-
In the Google Cloud console, go to the Workload Identity Pools page.

Go to Workload Identity Pools

-
Find the workload identity pool that contains the provider, and then click the arrow_right Expand node icon for the pool.

-
Find the workload identity pool provider that you want to edit and click edit Edit.

-
In Attribute conditions, enter the attribute condition that you've identified previously.

-
To update the workload identity pool and provider, click Save.


###  gcloud

To update the workload identity pool provider, run the following command:


```

gcloud iam workload-identity-pools providers update-oidc PROVIDER_ID \
    --location="global" \
    --workload-identity-pool="POOL_ID" \
    --attribute-condition="CONDITIONS"

```


Replace the following values:

- `PROVIDER_ID`: the unique ID for the provider
- `POOL_ID`: the ID of the pool
- `CONDITIONS`: the attribute condition that you've identified previously


## Authenticate a deployment pipeline

You must perform these steps for each Azure DevOps pipeline, Bitbucket repository, GitHub Actions workflow, GitLab CI/CD job, or HCP Terraform workspace.


### Allow your external workload to access Google Cloud resources

To provide your workload with access to Google Cloud resources, we recommend that you grant direct resource access to the principal. In this case, the principal is the federated user. Some Google Cloud products have Google Cloud API limitations. If your workload calls an API endpoint that has a limitation, you can instead use service account impersonation. In this case, the principal is the Google Cloud service account, which acts as the identity. You grant access to the service account on the resource.


### Direct resource access

You can grant access to a federated identity directly on resources by using the Google Cloud console or the gcloud CLI.


### Console

To use the Google Cloud console to grant IAM roles directly on a resource, you must go to the resource's page, and then grant the role. The following example shows you how to go to the Cloud Storage page and grant the role Storage Object Viewer (`roles/storage.objectViewer`) to a federated identity directly on a Cloud Storage bucket.

- In the Google Cloud console, go to the Cloud Storage Buckets page.

Go to Buckets

-
In the list of buckets, click the name of the bucket for which you want to grant the role.

-
Select the Permissions tab near the top of the page.

-
Click the add_box Grant access button.

The Add principals dialog appears.

-
In the New principals field, enter one or more identities that need access to your bucket.


###  By subject


```
principal://iam.googleapis.com/projects/PROJECT_NUMBER/locations/global/workloadIdentityPools/POOL_ID/subject/SUBJECT

```


Replace the following:

- `PROJECT_NUMBER`: the project number
- `POOL_ID`: the workload pool ID
- `SUBJECT`: the individual subject mapped from your IdP—for example, `administrator@example.com`


###  By group


```
principalSet://iam.googleapis.com/projects/PROJECT_NUMBER/locations/global/workloadIdentityPools/POOL_ID/group/GROUP

```


Replace the following:

- `PROJECT_NUMBER`: the project number
- `WORKLOAD_POOL_ID`: the workload pool ID
- `GROUP`: the group mapped from your IdP—for example: `administrator-group@example.com`


###  By attribute


```
principalSet://iam.googleapis.com/projects/PROJECT_NUMBER/locations/global/workloadIdentityPools/POOL_ID/attribute.ATTRIBUTE_NAME/ATTRIBUTE_VALUE

```


Replace the following:

- `PROJECT_NUMBER`: the project number
- `WORKLOAD_POOL_ID`: the workload pool ID
- `ATTRIBUTE_NAME`: one of the attributes that was mapped from your IdP
- `ATTRIBUTE_VALUE`: the value of the attribute

-
Select a role (or roles) from the Select a role drop-down menu. The roles you select appear in the pane with a short description of the permissions they grant.

-
Click Save.


###  gcloud

To use the gcloud CLI to grant IAM roles on a resource in a project, do the following:

-
Obtain the project number of the project in which the resource is defined.


```

gcloud projects describe $(gcloud config get-value core/project) --format=value\(projectNumber\)

```


-
Grant access to the resource.


 To use the gcloud CLI to grant the role Storage Object Viewer (`roles/storage.objectViewer`) to external identities that meet certain criteria, run the following command.


### By subject


```
gcloud storage buckets add-iam-policy-binding BUCKET_ID \
    --role=roles/storage.objectViewer \
    --member="principal://iam.googleapis.com/projects/PROJECT_NUMBER/locations/global/workloadIdentityPools/POOL_ID/subject/SUBJECT"
```


### By group


```
gcloud storage buckets add-iam-policy-binding BUCKET_ID \
    --role=roles/storage.objectViewer \
    --member="principalSet://iam.googleapis.com/projects/PROJECT_NUMBER/locations/global/workloadIdentityPools/POOL_ID/group/GROUP"
```


### By attribute


```
gcloud storage buckets add-iam-policy-binding BUCKET_ID \
    --role=roles/storage.objectViewer \
    --member="principalSet://iam.googleapis.com/projects/PROJECT_NUMBER/locations/global/workloadIdentityPools/POOL_ID/attribute.ATTRIBUTE_NAME/ATTRIBUTE_VALUE"
```


Replace the following:

- `BUCKET_ID`: the bucket on which to grant access
- `PROJECT_NUMBER`: the project number. of the project that contains the workload identity pool
- `POOL_ID`: the pool ID of the workload identity pool
- `SUBJECT`: the expected value for the attribute that you've mapped to `google.subject`
- `GROUP`: the expected value for the attribute that you've mapped to `google.groups`
- `ATTRIBUTE_NAME`: the name of a custom attribute in your attribute mapping
- `ATTRIBUTE_VALUE`: the value of the custom attribute in your attribute mapping

You can grant roles on any Google Cloud resource that supports IAM allow policies.
 Note: You must use the project number, not the project ID, in the member identifier.


### Service account impersonation

-
To create a service account for the external workload, do the following:

-

 Enable the IAM, Security Token Service, and Service Account Credentials APIs, if any are not already enabled.

Roles required to enable APIs

 To enable APIs, you need the `serviceusage.services.enable` permission. If you created the project, then you likely already have this permission through the Owner role (`roles/owner`). Otherwise, you can get this permission through the Service Usage Admin role (`roles/serviceusage.serviceUsageAdmin`). Learn how to grant roles.

Enable the APIs


-
Create a service account that represents the workload. We recommend that you use a dedicated service account for each workload. The service account doesn't need to be in the same project as the workload identity pool, but you must refer to the project that contains the service account.

-
Grant the service account access to resources that you want external identities to access.

-
To let the federated identity impersonate the service account, do the following:


### Console

To use the Google Cloud console to grant IAM roles to a federated identity with service account, do the following:


### Service Account in the same project

-
To grant access using service account impersonation for a service account in the same project, do the following:

-
Go to the Workload Identity Pools page.

Go to Workload Identity Pools

-
Select Grant access.

-
In the Grant access to service account dialog, select Grant access using Service Account impersonation.

-
In the Service accounts list, select the service account for the external identities to impersonate, and do the following:

-
To choose which identities in the pool can impersonate the service account, perform one of the following actions:

-
To allow only specific identities of the workload identity pool to impersonate the service account, select Only identities matching the filter.

-
In the Attribute name list, select the attribute that you want to filter on.

-
In the Attribute value field, enter the expected value of the attribute; for example, if you use an attribute mapping `google.subject=assertion.sub`, set Attribute name to `subject` and Attribute value to the value of the `sub` claim in tokens that are issued by your external identity provider.

-
To save the configuration, click Save and then Dismiss.


### Service account in a different project
Note: Service accounts from different projects won't appear in the "CONNECTED SERVICE ACCOUNTS" section of your Workload Identity Pool.
-
To grant access using service account impersonation for a service account in a different project, do the following:

-
Go to the Service Accounts page.

Go to Service Accounts

-
Select the service account that you want to impersonate.

-
Click Manage access.

-
Click Add principal.

-
In the New principal field, enter one of the following principal identifiers for the identities in your pool that will impersonate the service account.


###  By subject


```
principal://iam.googleapis.com/projects/PROJECT_NUMBER/locations/global/workloadIdentityPools/POOL_ID/subject/SUBJECT

```


Replace the following:

- `PROJECT_NUMBER`: the project number
- `POOL_ID`: the workload pool ID
- `SUBJECT`: the individual subject mapped from your IdP—for example, `administrator@example.com`


###  By group


```
principalSet://iam.googleapis.com/projects/PROJECT_NUMBER/locations/global/workloadIdentityPools/POOL_ID/group/GROUP

```


Replace the following:

- `PROJECT_NUMBER`: the project number
- `WORKLOAD_POOL_ID`: the workload pool ID
- `GROUP`: the group mapped from your IdP—for example: `administrator-group@example.com`


###  By attribute


```
principalSet://iam.googleapis.com/projects/PROJECT_NUMBER/locations/global/workloadIdentityPools/POOL_ID/attribute.ATTRIBUTE_NAME/ATTRIBUTE_VALUE

```


Replace the following:

- `PROJECT_NUMBER`: the project number
- `WORKLOAD_POOL_ID`: the workload pool ID
- `ATTRIBUTE_NAME`: one of the attributes that was mapped from your IdP
- `ATTRIBUTE_VALUE`: the value of the attribute


### By pool


```
principalSet://iam.googleapis.com/projects/PROJECT_NUMBER/locations/global/workloadIdentityPools/POOL_ID/*

```


Replace the following:

- `PROJECT_NUMBER`: the project number
- `WORKLOAD_POOL_ID`: the workload pool ID

-
In Select a role, select the Workload Identity User role (`roles/iam.workloadIdentityUser`).

-
To save the configuration, click Save.


### gcloud


 To grant the Workload Identity User role (`roles/iam.workloadIdentityUser`) to a federated principal or principal set, run the following command. To learn more about Workload Identity Federation principal identifiers, see Principal types.


### By subject


```
gcloud iam service-accounts add-iam-policy-binding SERVICE_ACCOUNT_EMAIL \
    --role=roles/iam.workloadIdentityUser \
    --member="principal://iam.googleapis.com/projects/PROJECT_NUMBER/locations/global/workloadIdentityPools/POOL_ID/subject/SUBJECT"
```


### By group


```
gcloud iam service-accounts add-iam-policy-binding SERVICE_ACCOUNT_EMAIL \
    --role=roles/iam.workloadIdentityUser \
    --member="principalSet://iam.googleapis.com/projects/PROJECT_NUMBER/locations/global/workloadIdentityPools/POOL_ID/group/GROUP"
```


### By attribute


```
gcloud iam service-accounts add-iam-policy-binding SERVICE_ACCOUNT_EMAIL \
    --role=roles/iam.workloadIdentityUser \
    --member="principalSet://iam.googleapis.com/projects/PROJECT_NUMBER/locations/global/workloadIdentityPools/POOL_ID/attribute.ATTRIBUTE_NAME/ATTRIBUTE_VALUE"
```


Replace the following:

- `SERVICE_ACCOUNT_EMAIL`: the email address of the service account
- `PROJECT_NUMBER`: the project number. of the project that contains the workload identity pool
- `POOL_ID`: the pool ID of the workload identity pool
- `SUBJECT`: the expected value for the attribute that you've mapped to `google.subject`
- `GROUP`: the expected value for the attribute that you've mapped to `google.groups`
- `ATTRIBUTE_NAME`: the name of a custom attribute in your attribute mapping
- `ATTRIBUTE_VALUE`: the value of the custom attribute in your attribute mapping
 Note: You must use the project number, not the project ID, in the member identifier.

 Note: Direct resource access isn't supported for HCP Terraform. If you use HCP Terraform, you must use service account impersonation.

### Configure the deployment pipeline

This section describes how to use Workload Identity Federation in your deployment pipeline. The instructions in this section assume that your workloads use service account impersonation to access Google Cloud resources.


###  Azure DevOps

Edit your `azure-pipelines.yml` file and add the following to your job configuration:


```

variables:
- name: Azure.WorkloadIdentity.Connection
  value: CONNECTION
- name: GoogleCloud.WorkloadIdentity.ProjectNumber
  value: PROJECT_NUMBER
- name: GoogleCloud.WorkloadIdentity.Pool
  value: POOL_ID
- name: GoogleCloud.WorkloadIdentity.Provider
  value: PROVIDER_ID
- name: GoogleCloud.WorkloadIdentity.ServiceAccount
  value: SERVICE_ACCOUNT_EMAIL
- name: GOOGLE_APPLICATION_CREDENTIALS
  value: $(Pipeline.Workspace)/.workload_identity.wlconfig

steps:
  - task: AzureCLI@2
    inputs:
      connectedServiceNameARM: $(Azure.WorkloadIdentity.Connection)
      addSpnToEnvironment: true
      scriptType: 'bash'
      scriptLocation: 'inlineScript'
      inlineScript: |
        echo $idToken > $(Pipeline.Workspace)/.workload_identity.jwt
        cat << EOF > $GOOGLE_APPLICATION_CREDENTIALS
        {
          "type": "external_account",
          "audience": "//iam.googleapis.com/projects/$(GoogleCloud.WorkloadIdentity.ProjectNumber)/locations/global/workloadIdentityPools/$(GoogleCloud.WorkloadIdentity.Pool)/providers/$(GoogleCloud.WorkloadIdentity.Provider)",
          "subject_token_type": "urn:ietf:params:oauth:token-type:jwt",
          "token_url": "https://sts.REGION.rep.googleapis.com/v1/token",
          "credential_source": {
            "file": "$(Pipeline.Workspace)/.workload_identity.jwt"
          },
          "service_account_impersonation_url": "https://iamcredentials.googleapis.com/v1/projects/-/serviceAccounts/$(GoogleCloud.WorkloadIdentity.ServiceAccount):generateAccessToken"
        }
        EOF

  - task: Bash@3
    displayName: 'Verify Google Cloud authentication'
    inputs:
      targetType: 'inline'
      script: |
        gcloud auth login --cred-file="$(GOOGLE_APPLICATION_CREDENTIALS)"
        gcloud auth print-access-token

```


Replace the following values:

- `CONNECTION`: The name of your service connection.
- `PROJECT_NUMBER`: The project number of the project that contains the workload identity pool.
- `POOL_ID`: The ID of the workload identity pool.
- `PROVIDER_ID`: The ID of the workload identity pool provider.
- `SERVICE_ACCOUNT_EMAIL`: The email address of the service account, if you use service account impersonation. If you use direct resource access, omit `GoogleCloud.WorkloadIdentity.ServiceAccount` and `service_account_impersonation_url`.
- `REGION`: A region for regional STS endpoints, if they are available. If regional endpoints aren't available, you can use https://sts.googleapis.com/v1/token.
The configuration does the following:

- Uses the `AzureCLI` task to obtain an ID token for the service connection, and makes it available in a variable named `idToken`.
- Saves the ID token to a temporary file named `.workload_identity.jwt`.
- Creates a credential configuration file that instructs client libraries to read the ID token from `.workload_identity.jwt` and uses it to impersonate a service account.
- Sets the environment variable `GOOGLE_APPLICATION_CREDENTIALS` to point to the credential configuration file.
- Verifies the configuration by authenticating to Google Cloud and printing an access token.


###  Bitbucket Pipelines

Edit your `bitbucket-pipelines.yml` file and enable OpenID Connect (OIDC) on the step:


```

pipelines:
  default:
    - step:
        name: Deploy to Google Cloud
        oidc: true
        script:
          - WORKLOAD_IDENTITY_DIR="$(mktemp -d)"
          - echo $BITBUCKET_STEP_OIDC_TOKEN > "$WORKLOAD_IDENTITY_DIR/.workload_identity.jwt"
          - |
            cat << EOF > "$WORKLOAD_IDENTITY_DIR/.workload_identity.wlconfig"
            {
              "type": "external_account",
              "audience": "//iam.googleapis.com/projects/PROJECT_NUMBER/locations/global/workloadIdentityPools/POOL_ID/providers/PROVIDER_ID",
              "subject_token_type": "urn:ietf:params:oauth:token-type:jwt",
              "token_url": "https://sts.REGION.rep.googleapis.com/v1/token",
              "credential_source": {
                "file": "$WORKLOAD_IDENTITY_DIR/.workload_identity.jwt"
              },
              "service_account_impersonation_url": "https://iamcredentials.googleapis.com/v1/projects/-/serviceAccounts/SERVICE_ACCOUNT_EMAIL:generateAccessToken"
            }
            EOF
          - export GOOGLE_APPLICATION_CREDENTIALS="$WORKLOAD_IDENTITY_DIR/.workload_identity.wlconfig"
          - gcloud auth login --cred-file="$GOOGLE_APPLICATION_CREDENTIALS"

```


Replace the following values:

- `PROJECT_NUMBER`: The project number of the project that contains the workload identity pool.
- `POOL_ID`: The ID of the workload identity pool.
- `PROVIDER_ID`: The ID of the workload identity pool provider.
- `SERVICE_ACCOUNT_EMAIL`: The email address of the service account, if you use service account impersonation. If you use direct resource access, omit `service_account_impersonation_url`.
- `REGION`: A region for regional STS endpoints, if they are available. If regional endpoints aren't available, you can use `https://sts.googleapis.com/v1/token`.
The configuration does the following:

- Sets `oidc: true` to instruct Bitbucket to generate an OIDC ID token for the step in the `$BITBUCKET_STEP_OIDC_TOKEN` environment variable.
- Saves the ID token to a temporary file named `.workload_identity.jwt`.
- Creates an external account credential configuration file that instructs tools and client libraries to exchange the Bitbucket ID token for a federated token and impersonate the service account.
- Sets `GOOGLE_APPLICATION_CREDENTIALS` to point to the configuration file.
- Authenticates to Google Cloud using `gcloud`.


###  GitHub Actions

The `google-github-actions/auth` action lets you automatically generate a credential configuration file during workflow execution. Client libraries and tools such as `terraform` can then use this credential configuration file to automatically obtain Google credentials.

Edit your GitHub Actions YAML file and add the following:

-
Allow the job to fetch a GitHub ID token by adding the following configuration:


```

permissions:
  id-token: write
  contents: read

```


-
Add a step to create a credentials configuration file:


```

- id: 'auth'
  name: 'Authenticate to Google Cloud'
  uses: 'google-github-actions/auth@v1'
  with:
    create_credentials_file: true
    workload_identity_provider: 'projects/PROJECT_NUMBER/locations/global/workloadIdentityPools/POOL_ID/providers/PROVIDER_ID'
    service_account: 'SERVICE_ACCOUNT_EMAIL'

```


Replace the following:

- `PROJECT_NUMBER`: The project number of the project that contains the workload identity pool.
- `POOL_ID`: The ID of the workload identity pool.
- `PROVIDER_ID`: The ID of the workload identity pool provider.
- `SERVICE_ACCOUNT_EMAIL`: The email address of the service account, if you use service account impersonation. If you use direct resource access, omit `service_account`.
The following example configures the GitHub Action:


```

jobs:
  build:
    # Allow the job to fetch a GitHub ID token
    permissions:
      id-token: write
      contents: read

    runs-on: ubuntu-latest

    steps:
      - uses: actions/checkout@v3

      - id: 'auth'
        name: 'Authenticate to Google Cloud'
        uses: 'google-github-actions/auth@v1'
        with:
          create_credentials_file: true
          workload_identity_provider: 'projects/PROJECT_NUMBER/locations/global/workloadIdentityPools/POOL_ID/providers/PROVIDER_ID'
          service_account: 'SERVICE_ACCOUNT_EMAIL'

```


For further details on using the `google-github-actions/auth` action, see Setting up Workload Identity Federation.


###  GitLab SaaS

Edit your `.gitlab-ci.yml` file and add the following to the job configuration:


```

job:
  variables:
    WORKLOAD_IDENTITY_PROJECT_NUMBER: PROJECT_NUMBER
    WORKLOAD_IDENTITY_POOL: POOL_ID
    WORKLOAD_IDENTITY_PROVIDER: PROVIDER_ID
    SERVICE_ACCOUNT: SERVICE_ACCOUNT_EMAIL
    GOOGLE_APPLICATION_CREDENTIALS: $CI_BUILDS_DIR/.workload_identity.wlconfig

  id_tokens:
    WORKLOAD_IDENTITY_TOKEN:
      aud: https://iam.googleapis.com/projects/PROJECT_NUMBER/locations/global/workloadIdentityPools/POOL_ID/providers/PROVIDER_ID

  script:
    - |-
      echo $WORKLOAD_IDENTITY_TOKEN > $CI_BUILDS_DIR/.workload_identity.jwt
      cat << EOF > $GOOGLE_APPLICATION_CREDENTIALS
      {
        "type": "external_account",
        "audience": "//iam.googleapis.com/projects/$WORKLOAD_IDENTITY_PROJECT_NUMBER/locations/global/workloadIdentityPools/$WORKLOAD_IDENTITY_POOL/providers/$WORKLOAD_IDENTITY_PROVIDER",
        "subject_token_type": "urn:ietf:params:oauth:token-type:jwt",
        "token_url": "https://sts.REGION.rep.googleapis.com/v1/token",
        "credential_source": {
          "file": "$CI_BUILDS_DIR/.workload_identity.jwt"
        },
        "service_account_impersonation_url": "https://iamcredentials.googleapis.com/v1/projects/-/serviceAccounts/$SERVICE_ACCOUNT:generateAccessToken"
      }
      EOF

```


Replace the following values:

- `PROJECT_NUMBER`: The project number of the project that contains the workload identity pool.
- `POOL_ID`: The ID of the workload identity pool.
- `PROVIDER_ID`: The ID of the workload identity pool provider.
- `SERVICE_ACCOUNT_EMAIL`: The email address of the service account, if you use service account impersonation. If you use direct resource access, omit `SERVICE_ACCOUNT` and `service_account_impersonation_url`.
- `REGION`: A region for regional STS endpoints, if they are available. If regional endpoints aren't available, you can use https://sts.googleapis.com/v1/token.
The configuration does the following:

- Instructs GitLab to issue an ID token, and makes it available in the environment variable named `WORKLOAD_IDENTITY_TOKEN`. The ID token uses your workload identity pool provider as audience.
- Saves the ID token to a temporary file named `.workload_identity.jwt`.
- Creates a credential configuration file that instructs client libraries to read the ID token from `.workload_identity.jwt` and uses it to impersonate a service account.
- Sets the environment variable `GOOGLE_APPLICATION_CREDENTIALS` to point to the credential configuration file.


###  HCP Terraform

Configure your HCP Terraform workspace so that it uses Workload Identity Federation to authenticate to Google Cloud using service account impersonation:

-
In HCP Terraform, open your workspace and go to Variables.

-
Add the following variables:

 Variable category Key Value

 Environment variable `TFC_GCP_PROVIDER_AUTH` `true`

 Environment variable `TFC_GCP_RUN_SERVICE_ACCOUNT_EMAIL` The email address of the service account, if you use service account impersonation—for example, `terraform@my-project-123.iam.gserviceaccount.com`.

 Environment variable `TFC_GCP_PROJECT_NUMBER` The project number of the project that contains the workload identity pool

 Environment variable `TFC_GCP_WORKLOAD_POOL_ID` The ID of the workload identity pool

 Environment variable `TFC_GCP_WORKLOAD_PROVIDER_ID ` The ID of the workload identity pool provider

Optionally, you can add additional environment variables to let HCP Terraform use different service accounts for the `plan` and `apply` phases. For more information about using environment variables in Terraform configurations, see Optional Environment Variables.

-
In the list of variables, verify that Category is set to `env` for the five variables that you added in the previous step.

-
Verify that your Terraform configuration uses version `4.48.0` or newer of the Google Cloud provider, and update it if necessary, as follows:


```

terraform {
  required_providers {
    google = {
      source  = "hashicorp/google"
      version = "~> 4.48.0"
    }
  }
}

```


-
Submit the changes to your source code repository.


## What's next

- Read more about Workload Identity Federation.
- Learn about best practices for using Workload Identity Federation in deployment pipelines.
- See how you can manage workload identity pools and providers.
         Send feedback


Except as otherwise noted, the content of this page is licensed under the Creative Commons Attribution 4.0 License, and code samples are licensed under the Apache 2.0 License. For details, see the Google Developers Site Policies. Java is a registered trademark of Oracle and/or its affiliates.

Last updated 2026-12-10 UTC.

     Need to tell us more?      [[["Easy to understand","easyToUnderstand","thumb-up"],["Solved my problem","solvedMyProblem","thumb-up"],["Other","otherUp","thumb-up"]],[["Hard to understand","hardToUnderstand","thumb-down"],["Incorrect information or sample code","incorrectInformationOrSampleCode","thumb-down"],["Missing the information/samples I need","missingTheInformationSamplesINeed","thumb-down"],["Other","otherDown","thumb-down"]],["Last updated 2026-12-10 UTC."],[],[]]
