---
title: "Cloudflare — Purge Cache by Cache-Tags (Key-Only CDN Invalidation)"
category: "caching-strategy"
source_url: "https://developers.cloudflare.com/cache/how-to/purge-cache/purge-by-tags/"
fetched_at: "2026-12-24T05:53:23Z"
http_status: 200
content_format: "html-extracted-text"
source_bytes: 130019
source_sha256: "502f815f2c59d206ed13b3a21be0e8025a62552063553a58d16012a0ce6b1a3b"
---

# Cloudflare — Purge Cache by Cache-Tags (Key-Only CDN Invalidation)

> 원문 공식 문서: https://developers.cloudflare.com/cache/how-to/purge-cache/purge-by-tags/ (수집 시각: 2026-12-24T05:53:23Z, 형식: `html-extracted-text`, 원문 SHA-256: `502f815f2c59d206...`)

Purge cache by cache-tags · Cloudflare Cache (CDN) docsSkip to content
Documentation Index
Fetch the complete documentation index at: https://developers.cloudflare.com/cache/llms.txt
Use this file to discover all available pages before exploring further.


# Purge cache by cache-tags


Use a cache tag to purge related resources together. For example, tag a blog post and its images with `post-42` to purge them in one request.


## General workflow for cache-tags

- Proxy your traffic through Cloudflare.
- Add tags to your content with a `Cache-Tag` response header, a Cache Response Rule, or a Worker.
- Cloudflare associates the final list of tags with the resource when it caches the response.
- Purge by tag in the dashboard or with the API.
- Cloudflare removes the cached resources that match the tag.

Caution


After a purge, a cache miss can increase latency because Cloudflare must fetch the resource again.


## Add Cache-Tag HTTP response headers

To tag a response at your origin, send one or more `Cache-Tag` headers. Separate tags with commas. For example, `Cache-Tag: blog,post-42` associates the response with both `blog` and `post-42`.

Cloudflare removes the `Cache-Tag` header before it sends the response to a visitor or a Worker.


## A few things to remember

- Use printable ASCII characters without spaces. Use commas only to separate tags.
- Tags are case-insensitive. For example, `Tag1` and `tag1` match the same purge request.
- Cloudflare ignores spaces around tags and repeated or trailing commas. For example, `blog,,, post-42,` and `blog,post-42` specify the same tags.


## Cache tag limits

The limit is 1,000 tags per cached resource. Extra tags do not stop Cloudflare from caching the response, but a purge by an extra tag can fail to remove it.

Use 1 to 1,024 bytes per tag unless a lower limit applies. Each ASCII character uses one byte. Cloudflare ignores empty tags and tags over 1,024 bytes in origin responses.


 Tag source Limits

 Origin `Cache-Tag` headers All response headers together must fit within the 128 KB response header limit. Commas and spaces count toward that total.

 Cache Response Rules Each action accepts up to 25 static tags of 1 to 100 bytes each. Tags from expressions can contain up to 1,024 bytes each.

 Workers `fetch()` with `cf.cacheTags` By default, the Worker can add up to 1,024 bytes in total, including one comma between tags. Origin tags do not count toward this limit.

Cache Response Rules can add, remove, or replace origin tags. Count the tags after all matching rules run and Cloudflare removes duplicates. To reduce the size of the incoming response headers, remove tags at the origin. Rules run after Cloudflare receives those headers.

If a Worker supplies tags through `cf.cacheTags`, Cloudflare ignores tag changes from Cache Response Rules. Cloudflare ignores `cf.cacheTags` when the Worker fetches a hostname on another Cloudflare zone. The origin and Worker share the 1,000-tag limit, and origin tags count first. Duplicate entries can count more than once.

To apply tag changes on the next request, purge the affected content (hard purge). You can use any purge method that matches the cached content, such as purging by an existing tag.

Invalidation (soft purge) marks the content as stale. If your origin returns `304 Not Modified` during revalidation, Cloudflare can keep the previous tags.

The purge API accepts up to 100 tags per request by default. Each tag can contain up to 1,024 bytes.


## Purge using cache-tags

-
In the Cloudflare dashboard, go to the Configuration page.
  Go to Configuration ↗
-
Under Purge Cache, select Custom Purge. The Custom Purge window appears.

-
Under Purge by, select Tag.

-
In the text box, enter your tags to use to purge the cached resources. To purge multiple cache-tagged resources, separate each tag with a comma or have one tag per line. You can purge up to 100 tags at a time.

-
Select Purge.

For information on rate limits, refer to the Availability and limits section.


## Resulting cache status

Purging by tag deletes the resource, resulting in the `CF-Cache-Status` header being set to `MISS` for subsequent requests.

If Tiered Cache is used, purging by tag may return `EXPIRED`, as the lower tier tries to revalidate with the upper tier to reduce load on the latter. Depending on whether the upper tier has the resource or not, and whether the end user is reaching the lower tier or the upper tier, `EXPIRED` or `MISS` are returned.


Was this helpful?

YesNo


## On this page


Docs
