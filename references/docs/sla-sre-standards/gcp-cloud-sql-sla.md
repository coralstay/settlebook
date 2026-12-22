---
title: "Google Cloud SQL Service Level Agreement (SLA)"
category: "sla-sre-standards"
source_url: "https://cloud.google.com/sql/sla"
fetched_at: "2026-12-21T09:45:14Z"
http_status: 200
content_format: "html-extracted-text"
source_bytes: 702129
source_sha256: "ae74d6a1943af37da7e069f337c5027b47aafe9b2896c4890dd8a5692441a3ff"
---

# Google Cloud SQL Service Level Agreement (SLA)

> 원문 공식 문서: https://cloud.google.com/sql/sla (수집 시각: 2026-12-21T09:45:14Z, 형식: `html-extracted-text`, 원문 SHA-256: `ae74d6a1943af37d...`)

Cloud SQL Service Level Agreement SLA  |  Google Cloud        Skip to main content


 /          Docs    Support
-  English
-  Deutsch
-  Español – América Latina
-  Français
-  Português – Brasil
-  中文 – 简体
-  日本語
-  한국어     Console   Sign in


 Contact Us Start free


-   Home         Stay organized with collections   Save and categorize content based on your preferences.


#  Cloud SQL Service Level Agreement (SLA)


During the Term of the agreement under which Google has agreed to provide Google Cloud Platform to Customer (as applicable, the "Agreement"), the respective Covered Service will provide a Monthly Uptime Percentage to Customer as follows (each, a "Service Level Objective" or "SLO").


  Covered Service   Monthly Uptime Percentage


Cloud SQL Enterprise Plus edition with high availability (HA) or read pool with at least 2 nodes

>=99.99%


Cloud SQL Enterprise edition with high availability (HA)

>=99.95%


If Google does not meet the SLO, and if Customer meets its obligations under this SLA, Customer will be eligible to receive the Financial Credits described below. Monthly Uptime Percentage and Financial Credit are determined on a calendar month basis per Instance. This SLA states Customer's sole and exclusive remedy for any failure by Google to meet the SLO. Capitalized terms used in this SLA, but not defined in this SLA, have the meaning set forth in the Agreement. If the Agreement authorizes the resale or supply of Google Cloud Platform under a Google Cloud partner or reseller program, then all references to Customer in this SLA mean Partner or Reseller (as applicable), and any Financial Credit(s) will only apply for impacted Partner or Reseller order(s) under the Agreement.


####  Definitions


The following definitions apply to the SLA.

- "Covered Service" means:
- Cloud SQL Enterprise Plus edition with high availability enabled for MySQL, SQL Server and PostgreSQL or Cloud SQL Enterprise Plus edition for MySQL and PostgreSQL with read pool enabled with at least 2 nodes.
- Cloud SQL Enterprise edition with high availability enabled for MySQL, SQL Server, and PostgreSQL;
- Shared-core Instances, single-zone Instances, and read pools with 1 node are excluded from the Covered Service.
- "Downtime" means all Valid Requests to a Cloud SQL Instance with high availability fail, or all Valid Requests to the read pool instance fail.
- "Downtime Period" means one consecutive minute of Downtime. Intermittent Downtime for a period of less than one minute will not be counted towards any Downtime Periods. Downtime as part of Scheduled Maintenance will not be counted towards any Downtime Period for Cloud SQL Enterprise edition for MySQL, SQL Server and PostgreSQL.
- "Financial Credit" means the following for the Covered Services (except as otherwise set forth below):
For Covered Services with Cloud SQL Enterprise Plus edition:

  Monthly Uptime Percentage   Percentage of monthly bill for the respective Covered Service which does not meet SLO that will be credited to future monthly bills of Customer


99.0% - < 99.99%

10%


95.0% - < 99.0%

25%


< 95.0%

100%


For Covered Services with Cloud SQL Enterprise edition:

  Monthly Uptime Percentage   Percentage of monthly bill for Covered Service which does not meet SLO that will be credited to future monthly bills of Customer


99.0% - < 99.95%

10%


95.0% - < 99.0%

25%


< 95.0%

50%


- "Instance" means one virtual machine configuration environment of the Service.
- "Monthly Uptime Percentage" means the total number of minutes in a month, minus the number of minutes of Downtime suffered from all Downtime Periods in a month, divided by the total number of minutes in a month.
- "Scheduled Maintenance" is Downtime Period related to network, hardware, or software maintenance or upgrades, as described in the Documentation. We will perform scheduled maintenance only during a user-configurable maintenance window unless a user elects not to configure a maintenance window.
- "Valid Requests" are requests that conform to the Documentation, and that would normally result in a non-error response.


####  Customer Must Request Financial Credit


In order to receive any of the Financial Credits described above, Customer must  notify Google technical support within thirty days from the time Customer becomes eligible to receive a Financial Credit. Failure to comply with this requirement will forfeit Customer’s right to receive a Financial Credit.


####  Maximum Financial Credit


The aggregate maximum number of Financial Credits to be issued by Google to Customer for any and all Downtime Periods that occur in a single billing month will not exceed 50% of the amount due by Customer for Cloud SQL Enterprise edition with high availability, and 100% of the amount due by Customer for Cloud SQL Enterprise Plus edition with high availability, for the applicable month. Financial Credits will be made in the form of a monetary credit applied to future use of the Service and will be applied within 60 days after the Financial Credit was requested.


####  SLA Exclusions


The SLA does not apply to any: (a) features or Services designated pre-general availability (unless otherwise set forth in the associated Documentation), (b) features or Services excluded from the SLA (in the associated Documentation), for example those listed in the Cloud SQL operational guidelines, (c) features or Services that have been deprecated; or (d) errors: (i) caused by factors outside of Google’s reasonable control; (ii) that resulted from Customer’s software or hardware or third party software or hardware, or both; (iii) that resulted from abuses or other behaviors that violate the Agreement; (iv) that resulted from quotas listed in the Documentation; or (v) that resulted from Customer’s restart of an Instance.


 Previous versions  (Last modified October 3, 2025)
   September 10, 2025     August 1, 2024     July 12, 2023     October 14, 2019     April 27, 2017     August 31, 2016


  [[["Easy to understand","easyToUnderstand","thumb-up"],["Solved my problem","solvedMyProblem","thumb-up"],["Other","otherUp","thumb-up"]],[["Hard to understand","hardToUnderstand","thumb-down"],["Incorrect information or sample code","incorrectInformationOrSampleCode","thumb-down"],["Missing the information/samples I need","missingTheInformationSamplesINeed","thumb-down"],["Other","otherDown","thumb-down"]],[],[],[]]
