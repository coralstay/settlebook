---
title: "Google Cloud CDN — Cache Invalidation Overview (Cache-Tag Key-Only Purge)"
category: "caching-strategy"
source_url: "https://docs.cloud.google.com/cdn/docs/cache-invalidation-overview"
fetched_at: "2026-12-24T05:53:23Z"
http_status: 200
content_format: "html-extracted-text"
source_bytes: 162408
source_sha256: "c014c25677c0f3c8762cd84a11bd57459638c6133a2362765a27cefc702db70c"
---

# Google Cloud CDN — Cache Invalidation Overview (Cache-Tag Key-Only Purge)

> 원문 공식 문서: https://docs.cloud.google.com/cdn/docs/cache-invalidation-overview (수집 시각: 2026-12-24T05:53:23Z, 형식: `html-extracted-text`, 원문 SHA-256: `c014c25677c0f3c8...`)

Cache invalidation overview  |  Cloud CDN  |  Google Cloud Documentation        Skip to main content


 /         Console
-  English
-  Deutsch
-  Español
-  Español – América Latina
-  Français
-  Indonesia
-  Italiano
-  Português
-  Português – Brasil
-  עברית
-  中文 – 简体
-  中文 – 繁體
-  日本語
-  한국어     Sign in


-   Cloud CDN
 Start free


-   Home
-
  Documentation
-
  Networking
-
  Cloud CDN
-
  Guides          Send feedback

#  Cache invalidation overview    Stay organized with collections   Save and categorize content based on your preferences.


Cloud CDN cache invalidation lets you remove cached responses from edge caches before their scheduled expiration time so that clients receive updated content from your origin. You can target specific responses by using invalidation matchers—such as path, host, or cache tags—and follow operational best practices to help minimize traffic spikes to your backend.


## What is cache invalidation?

After an object is cached, it normally remains in the cache until it expires or is evicted to make room for new content. You might want to remove an object from the cache before its normal expiration time. You can force an object or set of objects to be ignored by the cache by requesting a cache invalidation.

Cache invalidation, sometimes called cache purging, is the process of declaring cached content to be invalid. This process causes the entry to be removed from the cache and then refilled from the backend server the next time that the content is requested.

Cloud CDN supports the following invalidation matchers to help you target specific cached responses:

- Host (`host`): invalidate cached content for a single hostname or a single-level leading wildcard subdomain.
- Path (`path`): invalidate a specific file, directory, or path prefix.
- HTTP Status (`httpStatus`): invalidate cached responses that have a specific HTTP status code, such as `404`.
- Content type (`contentType`): invalidate cached responses that have a specific `Content-Type` media type, such as `text/css` or `image/jpeg`.
- Backend service or backend bucket (`backendService` or `backendBucket`): invalidate cached content served by a specific backend service or backend bucket.
- Cache tags (`cacheTags`): invalidate cached content grouped by arbitrary metadata defined in the `Cache-Tag` HTTP response header.
You can use a single matcher or combine multiple matchers in an invalidation request to target specific cached responses and minimize backend load during the subsequent cache fill.
 Note: Before you request a cache invalidation, verify that the backend server is returning the updated content. Otherwise, when Cloud CDN requests the content again, it might cache the outdated or incorrect content.
Invalidation requests are rate limited. You can submit up to 500 invalidation requests per minute per project. Each invalidation request takes effect in about 10 seconds. Cloud CDN doesn't restrict the number of objects or the total size of all invalidated objects for each request.


## Summary of invalidation matchers

The following table summarizes the available invalidation matchers, when to use each matcher, and how Cloud CDN evaluates them.

 Matcher Use case Matching logic and rules Examples

  Host   Restrict invalidation to a single domain or all first-level subdomains of a domain on a multi-host load balancer.   Case-insensitive exact match or single-level leading wildcard match (`*.`). Cannot exceed 1,024 characters. Supports Internationalized Domain Names (IDNs) and Punycode.   `www.example.com`
 `*.example.com`

 Path  Purge a single file, all files in a directory, or all URLs that share a path prefix.   Exact match or prefix match when ending with `*`. Must start with `/`, cannot exceed 1,024 characters, and cannot contain `?` or `#`.   `/images/cat.jpg`
 `/images/*`
 `/picture*`

  HTTP Status   Purge cached error responses (such as negative-cached `404` responses) or redirects after fixing an issue on the origin.   Exact integer match from `200` through `599`.   `404`
 `301`

 Content type  Purge all cached assets of a specific MIME type (such as stylesheets or images) without invalidating other cached content.   Case-insensitive match in `TYPE/SUBTYPE` format. Wildcards and parameters (such as `; charset=UTF-8`) aren't allowed in the matcher; parameters in cached responses are ignored during matching.   `text/css`
 `image/jpeg`
 `application/pdf`

   Backend service or backend bucket    Purge all cached content served by a specific backend service or backend bucket after backend maintenance or a content migration.   Exact resource match for the backend service or backend bucket. Supports backends in the same project or referenced across projects. Full resource paths must specify the project number, not the project ID.   `projects/123456789012/global/backendServices/my-backend-service`
 `projects/123456789012/global/backendBuckets/my-backend-bucket`

 Cache tags  Purge related assets across different paths or hosts that share a logical tag (such as a release version, category, or user ID).   Exact match against tags in the backend's `Cache-Tag` HTTP response header. Up to 10 tags per request, evaluated using boolean `OR` logic.   `release-v1`
 `frontend,js`


## Invalidation by host

By default, if you don't specify a host, an invalidation request applies to all hostnames configured on your URL map. For example, if you have `example.com` and `example2.com` pointed to the same load balancer, and you invalidate the path `/images/cat.jpg` without specifying a host, both `example.com/images/cat.jpg` and `example2.com/images/cat.jpg` are invalidated.

You can restrict an invalidation request to a single hostname or a wildcard subdomain by specifying the host matcher:

- Exact host match: specify a fully qualified domain name, such as `www.example.com`, to invalidate cached content only for that hostname.
- Wildcard host match: specify a leading wildcard label (`*.`), such as `*.example.com`, to invalidate cached content across all single-level subdomains of that domain.
The following rules apply to the host matcher:

- Host matching is case-insensitive.
- The host value cannot exceed 1,024 characters.
- Wildcards (`*`) are allowed only as the first character of the host string and must be immediately followed by a period (`.`), such as `*.example.com`. Wildcards in the middle or at the end of a hostname (such as `sub.*.example.com` or `www.example.*`), or prefix wildcards without a period (such as `*example.com`), aren't supported.
- A leading wildcard (`*.`) matches only a single subdomain label level:
- `*.example.com` matches `www.example.com`, `api.example.com`, and `blog.example.com`.
- `*.example.com` doesn't match the apex domain (`example.com`) or multi-level subdomains (`dev.api.example.com`). To invalidate second-level subdomains under `api.example.com`, specify `*.api.example.com`.
- Internationalized Domain Names (IDNs) you can specify internationalized domain names in either Unicode format (for example, `ujhelyi-bába.hu` or `*.ujhelyi-bába.hu`) or ASCII-Compatible Encoding (Punycode) format (for example, `xn--ujhelyi-bba-vbb.hu` or `*.xn--ujhelyi-bba-vbb.hu`).

## Invalidation by path

An invalidation request can specify a URL path pattern that identifies the object or set of objects to invalidate. The path pattern can be either a specific path, such as `/cat.jpg`, or a path prefix, such as `/picture*`.

The following rules apply to path patterns:

- The path pattern must start with `/`.
- The path pattern cannot exceed 1,024 characters.
- The path pattern cannot include `?` or `#`.
- The path pattern cannot include an asterisk (`*`) except as the final character.
- If a path ends with `*`, all objects whose paths begin with the string that precedes `*` are invalidated. For example, for the invalidation path `/picture*`, the prefix is `/picture`. Any object path beginning with `/picture` is invalidated, including `/picture/cat.jpg`, `/pictures/dog.jpg`, and `/picture1.jpg`.
- To invalidate all objects in a directory without matching sibling paths, include the trailing `/` before `*` in the path pattern—for example, `/pictures/*`.
- To invalidate all paths across the load balancer (or across any other matchers specified in the request), use `/*`.
The path pattern is compared with the path component of the URL, which is everything between the hostname and any `?` or `#` that might be present. If your URL map configures URL rewrites, make sure that the invalidation path matches the pre-rewrite path that the client sends.

If you have URLs that contain a query string, such as `/images.php?image=fred.png`, you cannot use a path pattern alone to selectively invalidate objects that differ only by query string. For example, if you have two images, `/images.php?image=fred.png` and `/images.php?image=barney.png`, you cannot invalidate only `fred.png` by URL path. To invalidate all images served by `images.php`, use `/images.php` as the path pattern, or attach distinct cache tags to each response.


## Invalidation by HTTP status code

You can invalidate cached responses based on their HTTP status code. This matcher is especially useful when Cloud CDN has cached error responses (such as negative-cached `404 Not Found` responses while a file was temporarily missing on your origin) or cached redirects (such as `301 Moved Permanently`), and you want to purge only the responses with that status code after resolving the issue on the origin.

The following rules apply to the HTTP status code matcher:

- In the Google Cloud CLI and the Compute Engine API, you can specify any HTTP status code integer from `200` through `599`.
- In the Google Cloud console, you can select from the cacheable HTTP status codes supported by Cloud CDN (`200`, `203`, `204`, `206`, `300`, `301`, `302`, `307`, `308`, `404`, `405`, `410`, `421`, `451`, and `501`).
- You can specify at most one HTTP status code per invalidation request. You can use the HTTP status code matcher on its own (to purge all cached responses with that status code across the URL map) or combine it with other matchers, such as a path prefix or host.

## Invalidation by content type

You can invalidate cached responses based on the media type (MIME type) in their `Content-Type` HTTP response header. For example, if you deploy updated stylesheets or re-encoded images, you can invalidate all `text/css` or `image/jpeg` responses without evicting cached HTML pages, videos, or scripts.

The following rules apply to the content type matcher:

- The content type must be specified in `TYPE/SUBTYPE` format, such as `text/html`, `text/css`, `image/jpeg`, `image/webp`, or `application/javascript`.
- Matching is case-insensitive.
- Both the `TYPE` and `SUBTYPE` parts must be between 1 and 64 characters long, must begin with an ASCII alphanumeric character, and can contain only ASCII alphanumeric characters or the symbols `!#$&-^_.+`.
- Wildcards (such as `image/*` or `*/*`) aren't supported in the content type matcher.
- Media type parameters (such as `; charset=UTF-8` or `; boundary=something`) aren't allowed in the invalidation request. However, when Cloud CDN evaluates cached responses, it ignores any parameters in the cached `Content-Type` response header. For example, specifying `text/html` in your invalidation request invalidates cached responses with either `Content-Type: text/html` or `Content-Type: text/html; charset=UTF-8`.

## Invalidation by backend service or backend bucket

You can invalidate all cached content that was served by a specific backend service or backend bucket attached to your URL map. This matcher is useful when you perform maintenance on a specific backend, migrate a backend bucket, or update an origin service, and want to clear only the cache entries originating from that backend without affecting other backends on the same load balancer.
 Warning: Invalidating an entire backend service or backend bucket purges all cached objects served by that backend on the selected load balancer (URL map) at the same time. If the same backend is attached to other load balancers, cached copies on those load balancers aren't affected. If the backend serves a high volume of traffic, this can cause a sudden spike in cache fill requests to your backend instances or storage bucket. Whenever possible, combine the backend matcher with more granular matchers, such as a path prefix, host, or HTTP status code.
The following rules apply to the backend service or backend bucket matcher:

- You can specify at most one backend service or backend bucket per invalidation request.
- In the gcloud CLI, use the `--backend-service` flag for a backend service or the `--backend-bucket` flag for a backend bucket. You can specify either the resource name (for a backend in the same project) or the full resource path.
- In the Compute Engine API, use the `backendService` field in the JSON request body for both backend services and backend buckets, and specify the resource path using the project number (`PROJECT_NUMBER`), not the project ID:
- Backend service: `projects/PROJECT_NUMBER/global/backendServices/BACKEND_SERVICE_NAME`
- Backend bucket: `projects/PROJECT_NUMBER/global/backendBuckets/BACKEND_BUCKET_NAME`
- Cross-project backend references: If your load balancer uses cross-project service referencing, you can invalidate cached content for a backend service or backend bucket in another project by specifying the full resource path with the project number of the project that contains the backend service or backend bucket.

## Invalidation by cache tags

Cache tags (also called surrogate keys) let you invalidate cached content based on arbitrary metadata rather than URL structure alone. For example, you can tag responses with a release version, product category, template ID, or user identifier, and then invalidate all responses associated with that tag in a single request.
 Note: Cache tags are different from cache keys.

### How cache tags are attached to responses

Cache tags are defined using the `Cache-Tag` HTTP header in the backend response before the response is cached by Cloud CDN. You can add the `Cache-Tag` header in either of the following ways:

- Configure your origin server or application to include the `Cache-Tag` HTTP response header on cacheable responses.
- Configure custom response headers on your backend service to add the `Cache-Tag` header.
Cache tags from the backend in the `Cache-Tag` HTTP response header are sent to the client.


### Tag format requirements and limits

The following format requirements apply to cache tags:

- Tags in the `Cache-Tag` response header must be provided as a comma-separated list. You can also include multiple `Cache-Tag` headers in the same response.
- Leading and trailing spaces around each tag are trimmed. Both `Cache-Tag: tag1,tag2` and `Cache-Tag: tag1, tag2` are valid.
- Each tag can contain only visible US-ASCII characters (byte values `0x21` through `0x7E`, or `!` through `~`), excluding commas (`,`).
For example, an origin server can return the following header:


```
Cache-Tag: release-v1, frontend, js

```


Cache tags have the following limits:

- Maximum length per tag: 120 bytes
- Maximum total tag size per cached object: 4 KiB (4,096 bytes) of tag names
- Maximum number of tags per cached object: 50 tags
- Maximum number of tags per invalidation request: 10 tags
If a backend response exceeds the per-tag length, total tag size, or tags per object limits, the response isn't cached, and Cloud CDN logs `RESPONSE_CACHE_TAG_INVALID` in `LoadBalancerLogEntry.cacheDecision`.


### How multiple cache tags are evaluated

You can specify up to 10 cache tags in a single invalidation request. When you specify multiple cache tags in an invalidation request, Cloud CDN evaluates them using boolean `OR` logic: any cached object that has at least one of the specified tags is invalidated.

Consider an example with the following cached objects:

- Cached object 1 with tags `js`, `2026-01-15`, and `prod`
- Cached object 2 with tags `css`, `2026-01-10`, and `prod`
- Cached object 3 with tags `img`, `2026-01-10`, and `staging`
When you issue a request to invalidate objects with tags `prod` and `2026-01-10`, all three cached objects are invalidated because each object matches at least one of the specified tags. You don't need to specify all tags associated with an object to invalidate it.


## Combining invalidation matchers

An invalidation request must include at least one matcher. You can combine multiple matchers in a single invalidation request to narrow the scope of what is invalidated:

- Across different matcher types (`AND` logic): when you specify more than one matcher type in an invalidation request (any combination of `path`, `host`, `cacheTags`, `httpStatus`, `contentType`, and `backendService`), Cloud CDN applies boolean `AND` logic across the matchers. A cached object is invalidated only if it matches all of the specified matcher types.
- Within cache tags (`OR` logic): if you specify multiple tags in `cacheTags` (`--tags`) alongside other matchers, an object must match at least one of the specified cache tags (`OR`) and all of the other specified matchers (`AND`).
Consider an example with the following cached objects:

- Object 1: `https://staging.example.com/img/cat.jpg`, status `200`, content type `image/jpeg`, tag `release-v1`
- Object 2: `https://example.com/img/cat.jpg`, status `200`, content type `image/jpeg`, tag `release-v1`
- Object 3: `https://staging.example.com/img/missing.jpg`, status `404`, content type `text/html`, tag `release-v1`
- Object 4: `https://staging.example.com/img/logo.png`, status `200`, content type `image/png`, tag `release-v2`
The following examples show how combining matchers affects which objects are invalidated:

- Host + Path + Cache tagif you invalidate with `host` set to `staging.example.com`, `path` set to `/img/*`, and `cacheTags` set to `release-v1`, Object 1 and Object 3 are invalidated. Object 2 doesn't match the host, and Object 4 doesn't match the tag.
- Host + Path + Content type: if you invalidate with `host` set to `*.example.com`, `path` set to `/img/*`, and `contentType` set to `image/jpeg`, only Object 1 is invalidated. Object 2 is on the apex domain `example.com` (which doesn't match `*.example.com`), and Object 3 and Object 4 have different content types.
- Host + Path + HTTP status code: if you invalidate with `host` set to `staging.example.com`, `path` set to `/img/*`, and `httpStatus` set to `404`, only Object 3 is invalidated.

## Invalidation latency

Because Cloud CDN is a distributed system, it might report that an invalidation has completed even though a small number of caches haven't yet processed the invalidation request. This situation is rare and corrects itself automatically.


## Best practices

Invalidate only what you must because invalidating too much might cause a spike in requests that the caches were serving to suddenly hit your instances or buckets.

Invalidation is intended for use in exceptional circumstances, not as part of your normal workflow. Invalidations don't affect cached copies in web browser caches or caches operated by third-party internet service providers.

As an alternative to routine invalidations, you can proactively set appropriate expiration times on responses or use different URLs for different versions of your content. For more information about expiration times, see Expiration times and validation requests.


## Invalidation with Shared VPC cross-project service referencing

Cache invalidation is configured in the frontend project; that is, the project that has the forwarding rule, target proxy, and URL map of the load balancer. So, when you're using a global external Application Load Balancer with Shared VPC cross-project service referencing, by default, service project administrators don't have the required permissions to request cache invalidations.

Cache invalidations can be issued only by principals who have the Identity and Access Management (IAM) roles for configuring load balancer resources in the frontend projects—for example, the Compute Network Admin role (`roles/compute.networkAdmin`).

Service administrators, who control provisioning of the backend services in a separate project, can work with the load balancer administrator of the frontend project to issue cache invalidation for their cross-project services. For URL rewrites, ensure that the invalidation matches the pre-rewrite host and path that the client sends.


## What's next

- To learn how to invalidate your Cloud CDN cached content using the Google Cloud console, gcloud CLI, or the API, see Invalidate cached content.
- To learn about which content is cacheable or non-cacheable, see Caching overview.
         Send feedback


Except as otherwise noted, the content of this page is licensed under the Creative Commons Attribution 4.0 License, and code samples are licensed under the Apache 2.0 License. For details, see the Google Developers Site Policies. Java is a registered trademark of Oracle and/or its affiliates.

Last updated 2026-12-18 UTC.

     Need to tell us more?      [[["Easy to understand","easyToUnderstand","thumb-up"],["Solved my problem","solvedMyProblem","thumb-up"],["Other","otherUp","thumb-up"]],[["Hard to understand","hardToUnderstand","thumb-down"],["Incorrect information or sample code","incorrectInformationOrSampleCode","thumb-down"],["Missing the information/samples I need","missingTheInformationSamplesINeed","thumb-down"],["Other","otherDown","thumb-down"]],["Last updated 2026-12-18 UTC."],[],[]]
