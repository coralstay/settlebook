---
title: "Spring Framework 7 — WebMVC HTTP Caching (CacheControl, ETag, 304 Not Modified)"
category: "caching-strategy"
source_url: "https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-caching.html"
fetched_at: "2026-12-24T05:18:36Z"
http_status: 200
content_format: "html-extracted-text"
source_bytes: 119878
source_sha256: "809459c94d95b487c7a64ad111debd8fb5be3a713aa0c4afca218901b7d9e3d1"
---

# Spring Framework 7 — WebMVC HTTP Caching (CacheControl, ETag, 304 Not Modified)

> 원문 공식 문서: https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-caching.html (수집 시각: 2026-12-24T05:18:36Z, 형식: `html-extracted-text`, 원문 SHA-256: `809459c94d95b487...`)

HTTP Caching :: Spring Framework


   Search


   Edit this Page    GitHub Project    Stack Overflow


# HTTP Caching


See equivalent in the Reactive stack


HTTP caching can significantly improve the performance of a web application. HTTP caching revolves around the `Cache-Control` response header and, subsequently, conditional request headers (such as `Last-Modified` and `ETag`). `Cache-Control` advises private (for example, browser) and public (for example, proxy) caches on how to cache and re-use responses. An `ETag` header is used to make a conditional request that may result in a 304 (NOT_MODIFIED) without a body, if the content has not changed. `ETag` can be seen as a more sophisticated successor to the `Last-Modified` header.


This section describes the HTTP caching-related options that are available in Spring Web MVC.


## `CacheControl`


See equivalent in the Reactive stack


`CacheControl` provides support for configuring settings related to the `Cache-Control` header and is accepted as an argument in a number of places:


-
`WebContentInterceptor`

-
`WebContentGenerator`

-
Controllers

-
Static Resources


While RFC 7234 describes all possible directives for the `Cache-Control` response header, the `CacheControl` type takes a use case-oriented approach that focuses on the common scenarios:


-
Java

-
Kotlin


```
// Cache for an hour - "Cache-Control: max-age=3600"
CacheControl ccCacheOneHour = CacheControl.maxAge(1, TimeUnit.HOURS);

// Prevent caching - "Cache-Control: no-store"
CacheControl ccNoStore = CacheControl.noStore();

// Cache for ten days in public and private caches,
// public caches should not transform the response
// "Cache-Control: max-age=864000, public, no-transform"
CacheControl ccCustom = CacheControl.maxAge(10, TimeUnit.DAYS).noTransform().cachePublic();
```


```
// Cache for an hour - "Cache-Control: max-age=3600"
val ccCacheOneHour = CacheControl.maxAge(1, TimeUnit.HOURS)

// Prevent caching - "Cache-Control: no-store"
val ccNoStore = CacheControl.noStore()

// Cache for ten days in public and private caches,
// public caches should not transform the response
// "Cache-Control: max-age=864000, public, no-transform"
val ccCustom = CacheControl.maxAge(10, TimeUnit.DAYS).noTransform().cachePublic()
```


`WebContentGenerator` also accepts a simpler `cachePeriod` property (defined in seconds) that works as follows:


-
A `-1` value does not generate a `Cache-Control` response header.

-
A `0` value prevents caching by using the `'Cache-Control: no-store'` directive.

-
An `n > 0` value caches the given response for `n` seconds by using the `'Cache-Control: max-age=n'` directive.


## Controllers


See equivalent in the Reactive stack


Controllers can add explicit support for HTTP caching. We recommended doing so, since the `lastModified` or `ETag` value for a resource needs to be calculated before it can be compared against conditional request headers. A controller can add an `ETag` header and `Cache-Control` settings to a `ResponseEntity`, as the following example shows:


-
Java

-
Kotlin


```
@GetMapping("/book/{id}")
public ResponseEntity<Book> showBook(@PathVariable Long id) {

	Book book = findBook(id);
	String version = book.getVersion();

	return ResponseEntity
			.ok()
			.cacheControl(CacheControl.maxAge(30, TimeUnit.DAYS))
			.eTag(version) // lastModified is also available
			.body(book);
}
```


```
@GetMapping("/book/{id}")
fun showBook(@PathVariable id: Long): ResponseEntity<Book> {

	val book = findBook(id);
	val version = book.getVersion()

	return ResponseEntity
			.ok()
			.cacheControl(CacheControl.maxAge(30, TimeUnit.DAYS))
			.eTag(version) // lastModified is also available
			.body(book)
}
```


The preceding example sends a 304 (NOT_MODIFIED) response with an empty body if the comparison to the conditional request headers indicates that the content has not changed. Otherwise, the `ETag` and `Cache-Control` headers are added to the response.


You can also make the check against conditional request headers in the controller, as the following example shows:


-
Java

-
Kotlin


```
@RequestMapping
public String myHandleMethod(WebRequest request, Model model) {

	long eTag = ... (1)

	if (request.checkNotModified(eTag)) {
		return null; (2)
	}

	model.addAttribute(...); (3)
	return "myViewName";
}
```


 1 Application-specific calculation.

 2 The response has been set to 304 (NOT_MODIFIED) — no further processing.

 3 Continue with the request processing.


```
@RequestMapping
fun myHandleMethod(request: WebRequest, model: Model): String? {

	val eTag: Long = ... (1)

	if (request.checkNotModified(eTag)) {
		return null (2)
	}

	model[...] = ... (3)
	return "myViewName"
}
```


 1 Application-specific calculation.

 2 The response has been set to 304 (NOT_MODIFIED) — no further processing.

 3 Continue with the request processing.


There are three variants for checking conditional requests against `eTag` values, `lastModified` values, or both. For conditional `GET` and `HEAD` requests, you can set the response to 304 (NOT_MODIFIED). For conditional `POST`, `PUT`, and `DELETE`, you can instead set the response to 412 (PRECONDITION_FAILED), to prevent concurrent modification.


## Static Resources


See equivalent in the Reactive stack


You should serve static resources with a `Cache-Control` and conditional response headers for optimal performance. See the section on configuring Static Resources.


## `ETag` Filter


You can use the `ShallowEtagHeaderFilter` to add “shallow” `eTag` values that are computed from the response content and, thus, save bandwidth but not CPU time. See Shallow ETag.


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
