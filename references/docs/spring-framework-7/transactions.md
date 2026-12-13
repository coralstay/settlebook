---
title: "Spring Framework 7 — Transaction Management"
category: "spring-framework-7"
source_url: "https://docs.spring.io/spring-framework/reference/data-access/transaction.html"
fetched_at: "2026-12-13T10:17:59Z"
http_status: 200
---

# Spring Framework 7 — Transaction Management

> 원문 공식 문서: https://docs.spring.io/spring-framework/reference/data-access/transaction.html (수집 시각: 2026-12-13T10:17:59Z)

Transaction Management :: Spring Framework


   Search


   Edit this Page    GitHub Project    Stack Overflow


# Transaction Management


Comprehensive transaction support is among the most compelling reasons to use the Spring Framework. The Spring Framework provides a consistent abstraction for transaction management that delivers the following benefits:


-
A consistent programming model across different transaction APIs, such as Java Transaction API (JTA), JDBC, Hibernate, and the Java Persistence API (JPA).

-
Support for declarative transaction management.

-
A simpler API for programmatic transaction management than complex transaction APIs, such as JTA.

-
Excellent integration with Spring’s data access abstractions.


The following sections describe the Spring Framework’s transaction features and technologies:


-
Advantages of the Spring Framework’s transaction support model describes why you would use the Spring Framework’s transaction abstraction instead of EJB Container-Managed Transactions (CMT) or choosing to drive transactions through a proprietary API.

-
Understanding the Spring Framework transaction abstraction outlines the core classes and describes how to configure and obtain `DataSource` instances from a variety of sources.

-
Synchronizing resources with transactions describes how the application code ensures that resources are created, reused, and cleaned up properly.

-
Declarative transaction management describes support for declarative transaction management.

-
Programmatic transaction management covers support for programmatic (that is, explicitly coded) transaction management.

-
Transaction bound event describes how you could use application events within a transaction.


The chapter also includes discussions of best practices, application server integration, and solutions to common problems.


-
 Spring Framework

   Stable
-   7.1.0
-   7.0.11

   Snapshot
-   7.1.2-SNAPSHOT
-   7.0.13-SNAPSHOT

-  Related Spring Documentation
-   Spring Boot
-   Spring Framework
-   Spring Cloud
-   Spring Cloud Build
-   Spring Cloud Bus
-   Spring Cloud Circuit Breaker
-   Spring Cloud Commons
-   Spring Cloud Config
-   Spring Cloud Consul
-   Spring Cloud Contract
-   Spring Cloud Function
-   Spring Cloud Gateway
-   Spring Cloud Kubernetes
-   Spring Cloud Netflix
-   Spring Cloud OpenFeign
-   Spring Cloud Stream
-   Spring Cloud Task
-   Spring Cloud Vault
-   Spring Cloud Zookeeper
-   Spring Data
-   Spring Data Cassandra
-   Spring Data Commons
-   Spring Data Couchbase
-   Spring Data Elasticsearch
-   Spring Data JPA
-   Spring Data KeyValue
-   Spring Data LDAP
-   Spring Data MongoDB
-   Spring Data Neo4j
-   Spring Data Redis
-   Spring Data JDBC & R2DBC
-   Spring Data REST
-   Spring Integration
-   Spring Batch
-    Spring Security
-   Spring Authorization Server
-   Spring LDAP
-   Spring Security Kerberos
-   Spring Session
-   Spring Vault
-   Spring AI
-   Spring AMQP
-   Spring CLI
-   Spring GraphQL
-   Spring for Apache Kafka
-   Spring Modulith
-   Spring for Apache Pulsar
-   Spring Shell    All Docs...


 Search in all Spring Docs
