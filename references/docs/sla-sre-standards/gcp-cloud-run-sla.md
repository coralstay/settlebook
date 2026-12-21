---
title: "Google Cloud Run Service Level Agreement (SLA)"
category: "sla-sre-standards"
source_url: "https://cloud.google.com/run/sla"
fetched_at: "2026-12-21T09:45:14Z"
http_status: 200
content_format: "html-extracted-text"
source_bytes: 568177
source_sha256: "8266aa01f850768d090cfedfee2a88452900977c8f22d4172bcc1bf6d8bf3b43"
---

# Google Cloud Run Service Level Agreement (SLA)

> 원문 공식 문서: https://cloud.google.com/run/sla (수집 시각: 2026-12-21T09:45:14Z, 형식: `html-extracted-text`, 원문 SHA-256: `8266aa01f850768d...`)

Cloud Run Service Level Agreement (SLA) | Google Cloud


#  Cloud Run Service Level Agreement (SLA)


During the Term of the agreement under which Google has agreed to provide Google Cloud Platform to Customer (as applicable, the ”Agreement”), the Covered Service will provide a Monthly Uptime Percentage to Customer as follows (the “Service Level Objective” or “SLO”):


Cloud Regions


Covered Service


Monthly Uptime Percentage


Cloud Run service (non-gpu)

99.95%


Cloud Run service GPU (Zonal redundancy)

99.95%


Cloud Run service GPU (No Zonal redundancy)

99.5%


If Google does not meet the SLO, and if Customer meets its obligations under this SLA, Customer will be eligible to receive the Financial Credits described below. Monthly Uptime Percentage and Financial Credit are determined on a calendar month basis per Project per Region. This SLA states Customer’s sole and exclusive remedy for any failure by Google to meet the SLO. Capitalized terms used in this SLA, but not defined in this SLA, have the meaning set forth in the Agreement. If the Agreement authorizes the resale or supply of Google Cloud Platform under a Google Cloud Partner or reseller program, then all references to Customer in this SLA mean Partner or Reseller (as applicable), and any Financial Credit(s) will only apply for impacted Partner or Reseller order(s) under the Agreement.


## Definitions


The following definitions apply to the SLA:

- ”Back-off Requirements” means, when an error occurs, the client sending requests is responsible for waiting for a period of time (where possible and reasonable to do so) before issuing another request. This means that after the first error, there is a minimum back-off interval of 1 second, and for each consecutive error, the back-off interval increases exponentially up to 32 seconds.
- ”Covered Service” means a Cloud Run service within a Project.
- “Cloud Run GPU” means a Cloud Run service using a GPU.
- “Cloud Run (Non-GPU)” means a Cloud Run service not using a GPU.
- ”Downtime” means more than a one percent Error Rate.
- ”Downtime Period” means a period of one or more consecutive minutes of Downtime. Partial minutes or intermittent Downtime for a period of less than one minute will not be counted towards any Downtime Periods.
- ”Error Rate” means the number of Valid Requests sent to the endpoint of a Cloud Run service that return HTTP Status 5XX due to a failure of the Cloud Run infrastructure divided by the total number of Valid Requests, subject to a minimum of 100 Valid Requests in the measurement period. Sequential requests do not count towards the Error Rate when the request processing duration in the container is greater than 60 seconds, unless they conform to the Back-off Requirements.
- ”Financial Credit” means the following in Cloud Regions:


Service

Monthly Uptime Percentage

Percentage of monthly bill for the respective Covered Service in the Region affected that does not meet SLO that will be credited to Customer’s future monthly bills


Cloud Run (Non-GPU)


99.00% to < 99.95%


10%


95.00% to < 99.00%


25%


< 95.00%

50%


Cloud Run GPU (Zonal redundancy)


99.00% to < 99.95%

10%


95.00% to < 99.00%


25%


< 95.00%

50%


Cloud Run GPU (No Zonal redundancy)

99.00% to < 99.5%

10%


95.00% to < 99.00%

25%


< 95.00%

50%


- ”Monthly Uptime Percentage” means total number of minutes in a month, minus the number of minutes of Downtime suffered from all Downtime Periods in a month, divided by the total number of minutes in a month.
- “No Zonal redundancy” means a Cloud Run service using GPU that does not have zonal redundancy enabled.
- ”Region” means the applicable region identified at https://cloud.google.com/about/locations.
- ”Valid Requests” are requests sent to a Cloud Run service that conform to the Documentation, and that would normally result in a non-error response.
- ”Zonal redundancy” means a Cloud Run service using GPU that has zonal redundancy enabled.


## Customer Must Request Financial Credit


In order to receive any of the Financial Credits described above, Customer must notify Google technical support within 30 days from the time Customer becomes eligible to receive a Financial Credit. Customer must also provide Google with log files showing Downtime Periods and the date and time they occurred. If Customer does not comply with these requirements, Customer will forfeit its right to receive a Financial Credit. If a dispute arises with respect to this SLA, Google will make a determination in good faith based on its system logs, monitoring reports, configuration records, and other available information.


## Maximum Financial Credit


The maximum aggregate number of Financial Credits issued by Google to Customer for all Downtime Periods in a single billing month will not exceed 50% of the amount due from Customer for the Covered Service in the Region that did not meet SLO for the applicable month. Financial Credits will be in the form of a monetary credit applied to future use of the Covered Service and will be applied within 60 days after the Financial Credit was requested.


## SLA Exclusions


The SLA does not apply to any: (a) features or services designated pre-general availability (unless otherwise set forth in the associated Documentation), (b) features or services excluded from the SLA (in the associated Documentation), or (c) errors: (i) caused by factors outside of Google’s reasonable control; (ii) that resulted from Customer’s software or hardware or third party software or hardware, or both; (iii) that resulted from abuses or other behaviors that violate the Agreement; or (iv) that resulted from quotas applied by the system or listed in the Admin Console.


Previous versions (Last modified December 20, 2026)
October 14, 2026March 25, 2025March 4, 2025November 18, 2024January 24, 2024December 5, 2022December 23, 2019November 14, 2019
