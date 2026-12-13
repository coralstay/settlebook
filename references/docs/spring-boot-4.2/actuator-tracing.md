---
title: "Spring Boot 4.2 — Tracing & OpenTelemetry"
category: "spring-boot-4.2"
source_url: "https://docs.spring.io/spring-boot/reference/actuator/tracing.html"
fetched_at: "2026-12-13T10:17:59Z"
http_status: 200
---

# Spring Boot 4.2 — Tracing & OpenTelemetry

> 원문 공식 문서: https://docs.spring.io/spring-boot/reference/actuator/tracing.html (수집 시각: 2026-12-13T10:17:59Z)

Tracing :: Spring Boot


   Search


   Edit this Page    GitHub Project    Stack Overflow


# Tracing


Spring Boot Actuator provides dependency management and auto-configuration for Micrometer Tracing, a facade for popular tracer libraries.


     To learn more about Micrometer Tracing capabilities, see its reference documentation.


## Supported Tracers


Spring Boot ships auto-configuration for the following tracers:


-
OpenTelemetry with OTLP.

-
OpenZipkin Brave with Zipkin.


## Getting Started


We need an example application that we can use to get started with tracing. For our purposes, the simple “Hello World!” web application that’s covered in the Developing Your First Spring Boot Application section will suffice. We’re going to use the Brave tracer with Zipkin as trace backend.


To recap, our main application code looks like this:


-
Java

-
Kotlin


```
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@SpringBootApplication
public class MyApplication {

	private static final Log logger = LogFactory.getLog(MyApplication.class);

	@RequestMapping("/")
	String home() {
		logger.info("home() has been called");
		return "Hello World!";
	}

	public static void main(String[] args) {
		SpringApplication.run(MyApplication.class, args);
	}

}
```


```
import org.apache.commons.logging.Log
import org.apache.commons.logging.LogFactory
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@SpringBootApplication
class MyApplication {

	private val logger: Log = LogFactory.getLog(MyApplication::class.java)

	@RequestMapping("/")
	fun home(): String {
		logger.info("home() has been called")
		return "Hello, World!"
	}

}

fun main(args: Array<String>) {
	runApplication<MyApplication>(*args)
}
```


     There’s an added logger statement in the `home()` method, which will be important later.


Now we have to add the `org.springframework.boot:spring-boot-starter-zipkin` dependency.


Then add the following application properties:


-
Properties

-
YAML


```
management.tracing.sampling.probability=1
```


```
management:
  tracing:
    sampling:
      probability: 1.0
```


By default, Spring Boot samples only 10% of requests to prevent overwhelming the trace backend. This property switches it to 100% so that every request is sent to the trace backend.


To collect and visualize the traces, we need a running trace backend. We use Zipkin as our trace backend here. The Zipkin Quickstart guide provides instructions how to start Zipkin locally.


After Zipkin is running, you can start your application.


If you open a web browser to `localhost:8080`, you should see the following output:


```
Hello World!
```


Behind the scenes, an observation has been created for the HTTP request, which in turn gets bridged to Brave, which reports a new trace to Zipkin.


Now open the Zipkin UI at `localhost:9411` and press the "Run Query" button to list all collected traces. You should see one trace. Press the "Show" button to see the details of that trace.


## Logging Correlation IDs


Correlation IDs provide a helpful way to link lines in your log files to spans/traces. If you are using Micrometer Tracing, Spring Boot will include correlation IDs in your logs by default.


The default correlation ID is built from `traceId` and `spanId` MDC values. For example, if Micrometer Tracing has added an MDC `traceId` of `803B448A0489F84084905D3093480352` and an MDC `spanId` of `3425F23BB2432450` the log output will include the correlation ID `[803B448A0489F84084905D3093480352-3425F23BB2432450]`.


The `traceId` and `spanId` MDC key names can be customized using the `management.tracing.mdc.trace-id-key` and `management.tracing.mdc.span-id-key` properties. The default correlation ID format follows those keys automatically, padding them to 32 and 16 characters respectively, so log correlation keeps working without further configuration.


     With Brave, the MDC key names are only applied when baggage is enabled. Setting `management.tracing.baggage.enabled` to `false` stops Brave from writing the trace and span IDs to the MDC altogether, which disables log correlation.


If you prefer to use a different format for your correlation ID, you can use the `logging.pattern.correlation` property to define one. A value that you set yourself takes precedence over the format derived from the MDC key names, so it has to reference any customized key names itself. For example, the following will provide a correlation ID for Logback in format previously used by Spring Cloud Sleuth:


-
Properties

-
YAML


```
logging.pattern.correlation=[${spring.application.name:},%X{traceId:-},%X{spanId:-}]
logging.include-application-name=false
```


```
logging:
  pattern:
    correlation: "[${spring.application.name:},%X{traceId:-},%X{spanId:-}] "
  include-application-name: false
```


     In the example above, `logging.include-application-name` is set to `false` to avoid the application name being duplicated in the log messages (`logging.pattern.correlation` already contains it). It’s also worth mentioning that `logging.pattern.correlation` contains a trailing space so that it is separated from the logger name that comes right after it by default.


     Correlation IDs rely on context propagation. Please read this documentation for more details.


## Propagating Traces


To automatically propagate traces over the network, use the auto-configured `RestClient.Builder` or `WebClient.Builder` to construct the client.


     If you create the `RestClient` or the `WebClient` without using the auto-configured builders, automatic trace propagation won’t work!


## Tracer Implementations


As Micrometer Tracer supports multiple tracer implementations, there are multiple dependency combinations possible with Spring Boot. The combinations OpenTelemetry with OTLP and Brave with Zipkin are common and have dedicated starters.


### OpenTelemetry With OTLP


Tracing with OpenTelemetry and reporting using OTLP requires the following dependencies:


-
`org.springframework.boot:spring-boot-starter-opentelemetry`


Use the `management.opentelemetry.tracing.export.otlp.*` configuration properties to configure reporting using OTLP.


     If you need to apply advanced customizations to OTLP span exporters, consider registering `OtlpHttpSpanExporterBuilderCustomizer` or `OtlpGrpcSpanExporterBuilderCustomizer` beans. These will be invoked before the creation of the `OtlpHttpSpanExporter` or `OtlpGrpcSpanExporter`. The customizers take precedence over anything applied by the auto-configuration.


### OpenZipkin Brave With Zipkin


Tracing with OpenZipkin Brave and reporting to Zipkin requires the following dependencies:


-
`org.springframework.boot:spring-boot-starter-zipkin`


Use the `management.tracing.export.zipkin.*` configuration properties to configure reporting to Zipkin.


## Sampling


By default, Spring Boot samples only 10% of requests to prevent overwhelming the trace backend. The `management.tracing.sampling.probability` property can be used to configure this.


When using OpenTelemetry, you can also configure which sampler is used via the `management.opentelemetry.tracing.sampler` property. The following samplers are supported:

 Sampler Description


`always-on`

Samples every trace.


`always-off`

Discards every trace.


`trace-id-ratio`

Samples a fraction of traces based on `management.tracing.sampling.probability`.


`parent-based-always-on`

If the parent span is sampled, samples the child span. If there is no parent, samples every trace.


`parent-based-always-off`

If the parent span is sampled, samples the child span. If there is no parent, discards every trace.


`parent-based-trace-id-ratio` (default)

If the parent span is sampled, samples the child span. If there is no parent, samples a fraction of traces based on `management.tracing.sampling.probability`.


## Span Limits


When using OpenTelemetry, you can configure span limits via the `management.opentelemetry.tracing.limits.*` configuration properties. These allow you to control the maximum number of attributes, events, and links per span, as well as the maximum length of string attribute values.


For example, to limit the number of attributes per span to 64 and the maximum attribute value length to 256 characters:


-
Properties

-
YAML


```
management.opentelemetry.tracing.limits.max-attributes=64
management.opentelemetry.tracing.limits.max-attribute-value-length=256
```


```
management:
  opentelemetry:
    tracing:
      limits:
        max-attributes: 64
        max-attribute-value-length: 256
```


If you need full control, you can register a custom `SpanLimits` bean.


## Integration with Micrometer Observation


A `TracingAwareMeterObservationHandler` is automatically registered on the `ObservationRegistry`, which creates spans for every completed observation.


## Creating Custom Spans


You can create your own spans by starting an observation. For this, inject `ObservationRegistry` into your component:


-
Java

-
Kotlin


```
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;

import org.springframework.stereotype.Component;

@Component
class CustomObservation {

	private final ObservationRegistry observationRegistry;

	CustomObservation(ObservationRegistry observationRegistry) {
		this.observationRegistry = observationRegistry;
	}

	void someOperation() {
		Observation observation = Observation.createNotStarted("some-operation", this.observationRegistry);
		observation.lowCardinalityKeyValue("some-tag", "some-value");
		observation.observe(() -> {
			// Business logic ...
		});
	}

}
```


```
import io.micrometer.observation.Observation
import io.micrometer.observation.ObservationRegistry
import org.springframework.stereotype.Component

@Component
class CustomObservation(private val observationRegistry: ObservationRegistry) {

	fun someOperation() {
		Observation.createNotStarted("some-operation", observationRegistry)
			.lowCardinalityKeyValue("some-tag", "some-value")
			.observe {
				// Business logic ...
			}
	}

}
```


This will create an observation named "some-operation" with the tag "some-tag=some-value".


     If you want to create a span without creating a metric, you need to use the lower-level `Tracer` API from Micrometer.


## Baggage


You can create baggage with the `Tracer` API:


-
Java

-
Kotlin


```
import io.micrometer.tracing.BaggageInScope;
import io.micrometer.tracing.Tracer;

import org.springframework.stereotype.Component;

@Component
class CreatingBaggage {

	private final Tracer tracer;

	CreatingBaggage(Tracer tracer) {
		this.tracer = tracer;
	}

	void doSomething() {
		try (BaggageInScope scope = this.tracer.createBaggageInScope("baggage1", "value1")) {
			// Business logic
		}
	}

}
```


```
import io.micrometer.tracing.Tracer
import org.springframework.stereotype.Component

@Component
class CreatingBaggage(private val tracer: Tracer) {

	fun doSomething() {
		tracer.createBaggageInScope("baggage1", "value1").use {
			// Business logic
		}
	}

}
```


This example creates baggage named `baggage1` with the value `value1`. The baggage is automatically propagated over the network if you’re using W3C propagation. If you’re using B3 propagation, baggage is not automatically propagated. To manually propagate baggage over the network, use the `management.tracing.baggage.remote-fields` configuration property (this works for W3C, too). For the example above, setting this property to `baggage1` results in an HTTP header `baggage1: value1`. Baggage is propagated wherever Micrometer Observation instruments the transport, for example gRPC metadata as well as HTTP headers.


If you want to propagate the baggage to the MDC, use the `management.tracing.baggage.correlation.fields` configuration property. For the example above, setting this property to `baggage1` results in an MDC entry named `baggage1`.


If you want baggage values to be added as tags on spans, use the `management.tracing.baggage.tag-fields` configuration property. For the example above, setting this property to `baggage1` results in spans that are tagged with `baggage1=value1`.


## Tests


Tracing components which are reporting data are not auto-configured when using `@SpringBootTest`. See Using Tracing for more details.


-
 Spring Boot

   Stable
-   4.2.0
-   4.1.3
-   4.0.10
-   3.5.16
-   3.4.13
-   3.3.13

   Snapshot
-   4.2.1-SNAPSHOT
-   4.1.4-SNAPSHOT
-   4.0.11-SNAPSHOT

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
