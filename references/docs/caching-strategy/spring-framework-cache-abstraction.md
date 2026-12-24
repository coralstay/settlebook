---
title: "Spring Framework 7 — Cache Abstraction Overview"
category: "caching-strategy"
source_url: "https://docs.spring.io/spring-framework/reference/integration/cache.html"
fetched_at: "2026-12-24T05:18:36Z"
http_status: 200
content_format: "html-extracted-text"
source_bytes: 109491
source_sha256: "a4e05856b1fd7673ad4a4d1245f2c96636cee85b511807d1d2df6e59f5c2ef25"
---

# Spring Framework 7 — Cache Abstraction Overview

> 원문 공식 문서: https://docs.spring.io/spring-framework/reference/integration/cache.html (수집 시각: 2026-12-24T05:18:36Z, 형식: `html-extracted-text`, 원문 SHA-256: `a4e05856b1fd7673...`)

Cache Abstraction :: Spring Framework


   Search


   Edit this Page    GitHub Project    Stack Overflow


# Cache Abstraction


Since version 3.1, the Spring Framework provides support for transparently adding caching to an existing Spring application. Similar to the transaction support, the caching abstraction allows consistent use of various caching solutions with minimal impact on the code.


In Spring Framework 4.1, the cache abstraction was significantly extended with support for JSR-107 annotations and more customization options.


## Section Summary

-  Understanding the Cache Abstraction
-  Declarative Annotation-based Caching
-  JCache (JSR-107) Annotations
-  Declarative XML-based Caching
-  Configuring the Cache Storage
-  Plugging-in Different Back-end Caches
-  How can I Set the TTL/TTI/Eviction policy/XXX feature?


-
 Spring Framework

   Stable
-   7.1.1
-   7.0.12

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
