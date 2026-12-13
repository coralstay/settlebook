---
title: "Resilience4j — RateLimiter Guide"
category: "resilience-pubsub"
source_url: "https://resilience4j.readme.io/docs/ratelimiter"
fetched_at: "2026-12-13T10:18:01Z"
http_status: 200
---

# Resilience4j — RateLimiter Guide

> 원문 공식 문서: https://resilience4j.readme.io/docs/ratelimiter (수집 시각: 2026-12-13T10:18:01Z)

RateLimiter
For AI agents: the docs index is at https://resilience4j.readme.io/llms.txt. Append .md to any documentation page URL to get its markdown version.


##


Introduction

Rate limiting is an imperative technique to prepare your API for scale and establish high availability and reliability of your service. But also, this technique comes with a whole bunch of different options of how to handle a detected limits surplus, or what type of requests you want to limit. You can simply decline this over limit request, or build a queue to execute them later or combine these two approaches in some way.


##


Internals

Resilience4j provides a RateLimiter which splits all nanoseconds from the start of epoch into cycles. Each cycle has a duration configured by `RateLimiterConfig.limitRefreshPeriod`. At the start of each cycle, the RateLimiter sets the number of active permissions to `RateLimiterConfig.limitForPeriod`.
 For the RateLimiter callers it really looks like this, but for the `AtomicRateLimiter` implementation has some optimizations under the hood that will skip this refresh, if RateLimiter is not used actively.

The default implementation of RateLimiter is `AtomicRateLimiter` which manages its state via AtomicReference. The AtomicRateLimiter.State is completely immutable and has the following fields:

- `activeCycle` - cycle number that was used by the last call
- `activePermissions` - count of available permissions after the last call.
 Can be negative if some permissions were reserved
- `nanosToWait` - count of nanoseconds to wait for permission for the last call
There is also a `SemaphoreBasedRateLimiter` which uses Semaphores and a scheduler that will refresh permissions after each `RateLimiterConfig#limitRefreshPeriod`.


##


Create a RateLimiterRegistry

Just like the CircuitBreaker module, this module provides an in-memory `RateLimiterRegistry` which you can use to manage (create and retrieve) RateLimiter instances.


Java


```
RateLimiterRegistry rateLimiterRegistry = RateLimiterRegistry.ofDefaults();

```


##


Create and configure a RateLimiter

You can provide a custom global RateLimiterConfig. In order to create a custom global RateLimiterConfig, you can use the RateLimiterConfig builder. You can use the builder to configure the following properties.


Config propertyDefault valueDescription

timeoutDuration5 [s]The default wait time a thread waits for a permission

limitRefreshPeriod500 [ns]The period of a limit refresh. After each period the rate limiter sets its permissions count back to the limitForPeriod value

limitForPeriod50The number of permissions available during one limit refresh period

For example, you want to restrict the calling rate of some methods to be not higher than 10 req/ms.


Java


```
RateLimiterConfig config = RateLimiterConfig.custom()
  .limitRefreshPeriod(Duration.ofMillis(1))
  .limitForPeriod(10)
  .timeoutDuration(Duration.ofMillis(25))
  .build();

// Create registry
RateLimiterRegistry rateLimiterRegistry = RateLimiterRegistry.of(config);

// Use registry
RateLimiter rateLimiterWithDefaultConfig = rateLimiterRegistry
  .rateLimiter("name1");

RateLimiter rateLimiterWithCustomConfig = rateLimiterRegistry
  .rateLimiter("name2", config);

```


##


Decorate and execute a functional interface

As you can guess RateLimiter has all sorts of higher-order decorator functions just like CircuitBreaker. You can decorate any `Callable`, `Supplier`, `Runnable`, `Consumer`, `CheckedRunnable`, `CheckedSupplier`, `CheckedConsumer` or `CompletionStage` with a RateLimiter .


Java


```
// Decorate your call to BackendService.doSomething()
CheckedRunnable restrictedCall = RateLimiter
    .decorateCheckedRunnable(rateLimiter, backendService::doSomething);

Try.run(restrictedCall)
    .andThenTry(restrictedCall)
    .onFailure((RequestNotPermitted throwable) -> LOG.info("Wait before call it again :)"));

```


You can use changeTimeoutDuration and changeLimitForPeriod to change rate limiter params in runtime.
 New timeout duration won’t affect threads that are currently waiting for permission.
 The new limit won’t affect current period permissions and will apply only from the next one.


Java


```
// Decorate your call to BackendService.doSomething()
CheckedRunnable restrictedCall = RateLimiter
    .decorateCheckedRunnable(rateLimiter, backendService::doSomething);

// during second refresh cycle limiter will get 100 permissions
rateLimiter.changeLimitForPeriod(100);

```


##


Consume emitted RegistryEvents

You can register event consumers on a RateLimiterRegistry and take actions whenever a RateLimiter is created, replaced, or deleted.


Java


```
RateLimiterRegistry registry = RateLimiterRegistry.ofDefaults();
registry.getEventPublisher()
  .onEntryAdded(entryAddedEvent -> {
    RateLimiter addedRateLimiter = entryAddedEvent.getAddedEntry();
    LOG.info("RateLimiter {} added", addedRateLimiter.getName());
  })
  .onEntryRemoved(entryRemovedEvent -> {
    RateLimiter removedRateLimiter = entryRemovedEvent.getRemovedEntry();
    LOG.info("RateLimiter {} removed", removedRateLimiter.getName());
  });

```


##


Consume emitted RateLimiterEvents

The RateLimiter emits a stream of RateLimiterEvents. An event can be a successful permission acquire or acquire failure.
 All events contain additional information like event creation time and rate limiter name.
 If you want to consume events, you have to register as an event consumer.


Java


```
rateLimiter.getEventPublisher()
    .onSuccess(event -> logger.info(...))
    .onFailure(event -> logger.info(...));

```


You can use RxJava, RxJava2 or Project Reactor Adapters to convert the EventPublisher into a Reactive Stream.


Java


```
ReactorAdapter.toFlux(rateLimiter.getEventPublisher())
    .filter(event -> event.getEventType() == FAILED_ACQUIRE)
    .subscribe(event -> logger.info(...))

```


##


Override the RegistryStore

You can override the in-memory RegistryStore by a custom implementation. For example, if you want to use a Cache that removes unused instances after a certain period of time.


Java


```
RateLimiterRegistry rateLimiterRegistry = RateLimiterRegistry.custom()
  .withRegistryStore(new CacheRateLimiterRegistryStore())
  .build();

```


Updated almost 5 years ago


### What’s Next


- Retry


Copy Page
