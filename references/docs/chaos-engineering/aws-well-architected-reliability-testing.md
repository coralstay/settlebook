---
title: "AWS Well-Architected Framework — Reliability Pillar: Testing Reliability & Fault Injection"
category: "chaos-engineering"
source_url: "https://docs.aws.amazon.com/wellarchitected/latest/reliability-pillar/test-reliability.html"
fetched_at: "2026-12-31T19:56:07Z"
http_status: 200
content_format: "html-extracted-text"
source_bytes: 13794
source_sha256: "88ad9636475803ef3b92da6e66c0e797c5b0c61b38e78ecdba84695db77ebf9e"
---

# AWS Well-Architected Framework — Reliability Pillar: Testing Reliability & Fault Injection

> 원문 공식 문서: https://docs.aws.amazon.com/wellarchitected/latest/reliability-pillar/test-reliability.html (수집 시각: 2026-12-31T19:56:07Z, 형식: `html-extracted-text`, 원문 SHA-256: `88ad9636475803ef...`)

Test reliability - Reliability Pillar

View a markdown version of this page


Test reliability - Reliability Pillar


DocumentationAWS Well-ArchitectedAWS Well-Architected Framework


This whitepaper is for historical reference only and will be deprecated in the future.

All updated guidance and best practices now live in the Well-Architected Framework whitepaper.


# Test reliability


 After you have designed your workload to be resilient to the stresses of production, testing is the only way to ensure that it will operate as designed, and deliver the resiliency you expect.

 Test to validate that your workload meets functional and non-functional requirements, because bugs or performance bottlenecks can impact the reliability of your workload. Test the resiliency of your workload to help you find latent bugs that only surface in production. Exercise these tests regularly.


## Best practices

-
REL12-BP01 Use playbooks to investigate failures

-
REL12-BP02 Perform post-incident analysis

-
REL12-BP03 Test scalability and performance requirements

-
REL12-BP04 Test resiliency using chaos engineering

-
REL12-BP05 Conduct game days regularly


Document Conventions

REL11-BP07 Architect your product to meet availability targets and uptime service level agreements (SLAs)
REL12-BP01 Use playbooks to investigate failures

Did this page help you? - Yes

Thanks for letting us know we're doing a good job!

If you've got a moment, please tell us what we did right so we can do more of it.


Did this page help you? - No

Thanks for letting us know this page needs work. We're sorry we let you down.

If you've got a moment, please tell us how we can make the documentation better.
