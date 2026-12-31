---
title: "AWS Well-Architected Framework — Reliability Pillar: Failure Management"
category: "chaos-engineering"
source_url: "https://docs.aws.amazon.com/wellarchitected/latest/reliability-pillar/failure-management.html"
fetched_at: "2026-12-31T19:56:07Z"
http_status: 200
content_format: "html-extracted-text"
source_bytes: 14893
source_sha256: "22016350b356f61d94406d85e3c272eba8d86db3b5be7c76ebf09dd5ecb3b6fe"
---

# AWS Well-Architected Framework — Reliability Pillar: Failure Management

> 원문 공식 문서: https://docs.aws.amazon.com/wellarchitected/latest/reliability-pillar/failure-management.html (수집 시각: 2026-12-31T19:56:07Z, 형식: `html-extracted-text`, 원문 SHA-256: `22016350b356f61d...`)

Failure management - Reliability Pillar

View a markdown version of this page


Failure management - Reliability Pillar


DocumentationAWS Well-ArchitectedAWS Well-Architected Framework


This whitepaper is for historical reference only and will be deprecated in the future.

All updated guidance and best practices now live in the Well-Architected Framework whitepaper.


# Failure management


 Failures are a given and everything will eventually fail over time: from routers to hard disks, from operating systems to memory units corrupting TCP packets, from transient errors to permanent failures. This is a given, whether you are using the highest-quality hardware or lowest cost components - Werner Vogels, CTO - Amazon.com

 Low-level hardware component failures are something to be dealt with every day in in an on-premises data center. In the cloud, however, you should be protected against most of these types of failures. For example, Amazon EBS volumes are placed in a specific Availability Zone where they are automatically replicated to protect you from the failure of a single component. All EBS volumes are designed for 99.999% availability. Amazon S3 objects are stored across a minimum of three Availability Zones providing 99.999999999% durability of objects over a given year. Regardless of your cloud provider, there is the potential for failures to impact your workload. Therefore, you must take steps to implement resiliency if you need your workload to be reliable.

 A prerequisite to applying the best practices discussed here is that you must ensure that the people designing, implementing, and operating your workloads are aware of business objectives and the reliability goals to achieve these. These people must be aware of and trained for these reliability requirements.

 The following sections explain the best practices for managing failures to prevent impact on your workload.


## Topics

-
Back up data

-
Use fault isolation to protect your workload

-
Design your workload to withstand component failures

-
Test reliability

-
Plan for Disaster Recovery (DR)


Document Conventions

REL08-BP05 Deploy changes with automation
Back up data

Did this page help you? - Yes

Thanks for letting us know we're doing a good job!

If you've got a moment, please tell us what we did right so we can do more of it.


Did this page help you? - No

Thanks for letting us know this page needs work. We're sorry we let you down.

If you've got a moment, please tell us how we can make the documentation better.
