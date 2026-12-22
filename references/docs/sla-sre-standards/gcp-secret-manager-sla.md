---
title: "Google Cloud Secret Manager Service Level Agreement (SLA)"
category: "sla-sre-standards"
source_url: "https://cloud.google.com/secret-manager/sla"
fetched_at: "2026-12-21T09:45:14Z"
http_status: 200
content_format: "html-extracted-text"
source_bytes: 544543
source_sha256: "31855a103889b90f7b08c59b258e61f02fb1f694502e5e67808708a9ac262591"
---

# Google Cloud Secret Manager Service Level Agreement (SLA)

> 원문 공식 문서: https://cloud.google.com/secret-manager/sla (수집 시각: 2026-12-21T09:45:14Z, 형식: `html-extracted-text`, 원문 SHA-256: `31855a103889b90f...`)

Secret Manager Service Level Agreement (SLA) | Google Cloud


# Secret Manager Service Level Agreement (SLA)


During the Term of the agreement under which Google has agreed to provide Google Cloud Platform to Customer (as applicable, the "Agreement"), the Covered Service will provide a Monthly Uptime Percentage to Customer of 99.95% (the "Service Level Objective" or "SLO"). If Google does not meet the SLO, and if Customer meets its obligations under this SLA, Customer will be eligible to receive the Financial Credits described below. Monthly Uptime Percentage and Financial Credit are determined on a calendar month basis per Project. This SLA states Customer's sole and exclusive remedy for any failure by Google to meet the SLO. Capitalized terms used in this SLA, but not defined in this SLA, have the meanings given to them in the Agreement. If the Agreement authorizes the resale or supply of Google Cloud Platform under a Google Cloud partner or reseller program, then all references to Customer in this SLA mean Partner or Reseller (as applicable), and any Financial Credit(s) will only apply for impacted Partner or Reseller order(s) under the Agreement.


## Definitions


The following definitions apply to the SLA:

- "Covered Service" means Secret Manager access operations.
- "Downtime" means more than a ten percent Error Rate.
- "Downtime Period" means a period of five or more consecutive minutes of Downtime in which at least ten Valid Requests are issued. Intermittent Downtime for a period of less than five minutes will not be counted towards any Downtime Periods.
- "Error Rate" over a time period means the number of Valid Requests that result in a response with HTTP Status Code in the 500-range or that do not result in a response within ten seconds from Google's receipt of the request, divided by the total number of Valid Requests during that period. Error Rate is determined by Google's server side health monitoring.
- "Financial Credit" means the following:


Monthly Uptime Percentage

Percentage of monthly bill for the Covered Service that does not meet SLO that will be credited to Customer's future monthly bills


99.0% - < 99.95%

10%


95.0% - < 99.0%

25%


< 95.0%

50%


- "Monthly Uptime Percentage" means total number of minutes in a month minus the number of minutes of Downtime suffered from all Downtime Periods in a month, divided by the total number of minutes in a month.
- "Valid Requests" are Secret Manager access operations that conform to the Documentation, and that would normally result in a non-error response.


## Customer Must Request Financial Credit


In order to receive any of the Financial Credits described above, Customer must notify Google technical support within 30 days from the time Customer becomes eligible to receive a Financial Credit. Failure to comply with this requirement will forfeit Customer's right to receive a Financial Credit.


## Maximum Financial Credit


The maximum aggregate number of Financial Credits issued by Google to Customer for all Downtime Periods that occur in a single billing month will not exceed 50% of the amount due from Customer for the Covered Services for the applicable month. Financial Credits will be made in the form of a monetary credit applied to future use of the Covered Services and will be applied within 60 days after the Financial Credit was requested.


## SLA Exclusions


The SLA does not apply to any (a) features or Services designated pre-general availability (unless otherwise stated in the associated Documentation); (b) features or Services excluded from the SLA (in the associated Documentation); or (c) errors (i) caused by factors outside of Google's reasonable control; (ii) that resulted from Customer's software or hardware or third party software or hardware, or both; (iii) that resulted from abuses or other behaviors that violate the Agreement; or (iv) that resulted from quotas applied by the system or listed in the Admin Console.


Previous versions (Last modified May 24, 2021)
April 17, 2020
