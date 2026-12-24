---
title: "Stripe API Docs — Idempotent Requests (Financial Write Consistency)"
category: "caching-strategy"
source_url: "https://docs.stripe.com/api/idempotent_requests"
fetched_at: "2026-12-24T05:53:23Z"
http_status: 200
content_format: "html-extracted-text"
source_bytes: 1448896
source_sha256: "5c7db287cf6bfc0c6330431a7c88b7615732642227a65ef929aad038edfabce5"
---

# Stripe API Docs — Idempotent Requests (Financial Write Consistency)

> 원문 공식 문서: https://docs.stripe.com/api/idempotent_requests (수집 시각: 2026-12-24T05:53:23Z, 형식: `html-extracted-text`, 원문 SHA-256: `5c7db287cf6bfc0c...`)

Idempotent requests | Stripe API Reference


Find anything
/

Ask AI


Introduction

Authentication

Errors

Expanding Responses

Idempotent requests

Include-dependent response values (API v2)

Metadata

Pagination

Request IDs

Connected Accounts

Versioning

Enums
Core Resources

Accountsv2

Account Linksv2

Account Tokensv2

US Bank Accountsv2

GB Bank Accountsv2

Balances

Balance Transactions

Charges

Customers

Customer Sessions

Disputes

Events

Eventsv2

Event Destinationsv2

Files

File Links

Mandates

Payment Intents

Personsv2

Person Tokensv2

Setup Intents

Setup Attempts

3DS Authentications

Payouts

Refunds

Confirmation Tokens

Tokens

Ephemeral Keys
Payment Methods

Payment Methods

Payment Method Configurations

Payment Method Domains

Bank Accounts

Cash Balances

Cash Balance Transactions

Cards

Sources
Money Management
Products

Products

Prices

Coupons

Promotion Codes

Discounts

Tax Codes

Tax Rates

Shipping Rates
Product Catalog

Trial Offers
Commerce
Agentic Commerce

Shared Payment Issued Tokens

Shared Payment Granted Tokens

Stripe Directory Inspect Results
Checkout

Checkout Sessions
Payment Links

Payment Links
Billing

Alerts

Credit Balance Summaries

Credit Balance Transactions

Credit Grants

Credit Notes

Customer Balance Transactions

Customer Portal Configurations

Customer Portal Sessions

Feedback Options

Invoices

Invoice Items

Invoice Line Items

Invoice Payments

Invoice Rendering Templates

Billing Meters

Billing Meter Events

Billing Meter Event Adjustments

Meter Event Adjustmentsv2

Meter Event Streamsv2

Billing Meter Event Summaries

Meter Eventsv2

Plans

Quotes

Subscriptions

Subscription Items

Subscription Schedules

Tax IDs

Test Clocks
Capital

Financing Offers

Financing Summaries
Connect

Accounts

Login Links

Account Links

Account Sessions

Application Fees

Application Fee Refunds

Capabilities

Country Specs

Balance Settings

External Bank Accounts

External Account Cards

Persons

Top-ups

Transfers

Transfer Reversals

Secrets

App Installs
Reserves
Fraud
Issuing
Terminal
Treasury for Platforms
Payment Records
Signals
Entitlements
Sigma
Reporting
Financial Connections
Tax
Identity
Crypto
Climate
Tax Reporting
Forwarding
Privacy
Webhooks
Sandboxes

Claimable Sandboxesv2


# Idempotent requests


Ask about this sectionCopy for LLM
View as Markdown


The API supports idempotency for safely retrying requests without accidentally performing the same operation twice. When creating or updating an object, use an idempotency key. Then, if a connection error occurs, you can safely repeat the request without risk of creating a second object or performing the update twice.

To perform an idempotent request, provide an additional `IdempotencyKey` element to the request options.

For API v1, Stripe saves the status code and body of the first request made with a given idempotency key after endpoint execution begins. Retries with the same key return the saved response, including `500` errors. With API v2, retries don’t repeat successful operations. Stripe retries failed or partially failed work to completion when possible and returns an updated response. If a retry can’t succeed, Stripe returns an error explaining why.

A client generates an idempotency key, which is a unique key that the server uses to recognize subsequent retries of the same request. How you create unique keys is up to you, but we suggest using V4 UUIDs, or another random string with enough entropy to avoid collisions. Idempotency keys are up to 255 characters long. Avoid using sensitive data (for example, email addresses or personal identifiers) as idempotency keys.

For API v1, Stripe automatically removes keys after they’re at least 24 hours old. If you reuse a key after Stripe removes it, Stripe treats the request as new. The idempotency layer compares incoming parameters to those of the original request and errors if they’re not the same to prevent accidental misuse.

For API v1, we save results only after the execution of an endpoint begins. If incoming parameters fail validation, or the request conflicts with another request that’s executing concurrently, we don’t save the idempotent result because no API endpoint initiates the execution. You can retry these requests. Learn more about when you can retry idempotent requests.

For API v1, all `POST` requests accept idempotency keys. Don’t send idempotency keys in `GET` and `DELETE` requests because it has no effect. These requests are idempotent by definition.


Was this section helpful?YesNo


```

curl https://api.stripe.com/v1/customers \
  -u sk_test_...sk_test_...: \
  -H "Idempotency-Key: KG5LxwFBepaKHyUD" \
  -d description="My First Test Customer (created for API docs at https://docs.stripe.com/api)"
```


# Include-dependent response values (API v2)


Ask about this sectionCopy for LLM
View as Markdown


Some API v2 responses contain null values for certain properties by default, regardless of their actual values. That reduces the size of response payloads while maintaining the basic response structure. To retrieve the actual values for those properties, specify them in the `include` array request parameter.

To determine whether you need to use the `include` parameter in a given request, look at the request description. The `include` parameter’s enum values represent the response properties that depend on the `include` parameter.


Note

Whether a response property defaults to null depends on the request endpoint, not the object that the endpoint references. If multiple endpoints return data from the same object, a particular property can depend on `include` in one endpoint and return its actual value by default for a different endpoint.

A hash property can depend on a single `include` value, or on multiple `include` values associated with its child properties. For example, when updating an Account, to return actual values for the entire `identity` hash, specify `identity` in the `include` parameter. Otherwise, the `identity` hash is null in the response. However, to return actual values for the `configuration` hash, you must specify individual configurations in the request. If you specify at least one configuration, but not all of them, specified configurations return actual values and unspecified configurations return null. If you don’t specify any configurations, the `configuration` hash is null in the response.

- Related guide: Include-dependent response values


```

curl -X POST https://api.stripe.com/v2/core/accounts \
  -H "Authorization: Bearer sk_test_...sk_test_..." \
  -H "Stripe-Version: 2026-12-16.preview" \
  --json '{
    "include": [
        "identity",
        "configuration.customer"
    ]
  }'
```


Included response properties

The response includes actual values for the properties specified in the `include` parameter, and null for all other include-dependent properties.


Response

```

{
  "id": "acct_123",
  "object": "v2.core.account",
  "applied_configurations": [
    "customer",
    "merchant"
  ],
  "configuration": {
    "customer": {
      "automatic_indirect_tax": {
        ...
      },
      "billing": {
        ...
      },
      "capabilities": {
        ...
      },
      ...
    },
    "merchant": null,
    "recipient": null
  },
  "contact_email": "furever@example.com",
  "created": "2025-06-09T21:16:03.000Z",
  "dashboard": "full",
  "defaults": null,
  "display_name": "Furever",
  "identity": {
    "business_details": {
      "doing_business_as": "FurEver",
      "id_numbers": [
        {
          "type": "us_ein"
        }
      ],
      "product_description": "Saas pet grooming platform at furever.dev using Connect embedded components",
      "structure": "sole_proprietorship",
      "url": "http://accessible.stripe.com"
    },
    "country": "US"
  },
  "livemode": true,
  "metadata": {},
  "requirements": null
}
```


# Metadata


Ask about this sectionCopy for LLM
View as Markdown


Updateable Stripe objects—including Account, Charge, Customer, PaymentIntent, Refund, Subscription, and Transfer have a `metadata` parameter. You can use this parameter to attach key-value data to these Stripe objects.

You can specify up to 50 keys, with key names up to 40 characters long and values up to 500 characters long. Keys and values are stored as strings and can contain any characters with one exception: you can’t use square brackets ([ and ]) in keys.

You can use metadata to store additional, structured information on an object. For example, you could store your user’s full name and corresponding unique identifier from your system on a Stripe Customer object. Stripe doesn’t use metadata—for example, we don’t use it to authorize or decline a charge and it won’t be seen by your users unless you choose to show it to them.

Some of the objects listed above also support a `description` parameter. You can use the `description` parameter to annotate a charge-for example, a human-readable description such as `2 shirts for test@example.com`. Unlike `metadata`, `description` is a single string, which your users might see (for example, in email receipts Stripe sends on your behalf).

Don’t store any sensitive information (bank account numbers, card details, and so on) as metadata or in the `description` parameter.

- Related guide: Metadata

## Sample metadata use cases

- Link IDs: Attach your system’s unique IDs to a Stripe object to simplify lookups. For example, add your order number to a charge, your user ID to a customer or recipient, or a unique receipt number to a transfer.
- Refund papertrails: Store information about the reason for a refund and the individual responsible for its creation.
- Customer details: Annotate a customer by storing an internal ID for your future use.

Was this section helpful?YesNo


```

curl https://api.stripe.com/v1/customers \
  -u "sk_test_...sk_test_...:" \
  -d "metadata[order_id]=6735"
```


```

{
  "id": "cus_123456789",
  "object": "customer",
  "address": {
    "city": "city",
    "country": "US",
    "line1": "line 1",
    "line2": "line 2",
    "postal_code": "90210",
    "state": "CA"
  },
  "balance": 0,
  "created": 1483565364,
  "currency": null,
  "default_source": null,
  "delinquent": false,
  "description": null,
  "discount": null,
  "email": null,
  "invoice_prefix": "C11F7E1",
  "invoice_settings": {
    "custom_fields": null,
    "default_payment_method": null,
    "footer": null,
    "rendering_options": null
  },
  "livemode": false,
  "metadata": {
    "order_id": "6735"
  },
  "name": null,
  "next_invoice_sequence": 1,
  "phone": null,
  "preferred_locales": [],
  "shipping": null,
  "tax_exempt": "none"
}
```
