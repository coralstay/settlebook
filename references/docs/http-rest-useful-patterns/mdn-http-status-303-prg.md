---
title: "MDN Web Docs — HTTP 303 See Other (Post/Redirect/Get Pattern)"
category: "http-rest-useful-patterns"
source_url: "https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Status/303"
fetched_at: "2026-12-24T05:18:38Z"
http_status: 200
content_format: "html-extracted-text"
source_bytes: 210355
source_sha256: "7d6c271b33ce04c7778a0398fc06b8da2960b4013cc316d8c5c324f107372164"
---

# MDN Web Docs — HTTP 303 See Other (Post/Redirect/Get Pattern)

> 원문 공식 문서: https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Status/303 (수집 시각: 2026-12-24T05:18:38Z, 형식: `html-extracted-text`, 원문 SHA-256: `7d6c271b33ce04c7...`)

303 See Other - HTTP | MDN
-  Skip to main content
-  Skip to search


# 303 See Other


The HTTP `303 See Other` redirection response status code indicates that the browser should redirect to the URL in the `Location` header instead of rendering the requested resource.

This response code is often sent back as a result of `PUT` or `POST` methods so the client may retrieve a confirmation, or view a representation of a real-world object (see HTTP range-14). The method to retrieve the redirected resource is always `GET`.


## Status


http

```
303 See Other

```


## Examples


### 303 response on form submission

The client in this example sends a `POST` request to submit a form to a generic subscription.


http

```
POST /subscribe HTTP/1.1
Host: example.com
Content-Type: application/x-www-form-urlencoded
Content-Length: 50

name=Brian%20Smith&email=brian.smith%40example.com

```


The server may send back a response with a `303` status and a confirmation page in the `Location` header, so the user is redirected there after receiving the response.


http

```
HTTP/1.1 303 See Other
Location: https://www.example.com/confirmation/event/123
Content-Type: text/html; charset=UTF-8
Content-Length: 0

```


## Specifications

  Specification

 HTTP Semantics
# status.303


## See also

- Redirections in HTTP
- HTTP response status codes
- `302 Found`, a temporary redirect
- `307 Temporary Redirect`, a temporary redirect where the request method is not modified


##  Help improve MDN
  Was this page helpful to you?
        Yes         No    Learn how to contribute
 This page was last modified on Jun 22, 2026 by MDN contributors.

 View this page on GitHub • Report a problem with this content
