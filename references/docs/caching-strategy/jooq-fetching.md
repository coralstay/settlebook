---
title: "jOOQ — SQL Fetching (Bypassing ORM First-Level Cache for Read-Only Queries)"
category: "caching-strategy"
source_url: "https://www.jooq.org/doc/latest/manual/sql-execution/fetching/"
fetched_at: "2026-12-24T05:18:37Z"
http_status: 200
content_format: "html-extracted-text"
source_bytes: 33212
source_sha256: "dc11d91e81db4b8b5b8eda5014044c4865187e7a30887fb518242da10ff0b75b"
---

# jOOQ — SQL Fetching (Bypassing ORM First-Level Cache for Read-Only Queries)

> 원문 공식 문서: https://www.jooq.org/doc/latest/manual/sql-execution/fetching/ (수집 시각: 2026-12-24T05:18:37Z, 형식: `html-extracted-text`, 원문 SHA-256: `dc11d91e81db4b8b...`)

Fetching data with jOOQ


- ⌕
- Learn
- Download / Pricing
- Blog


 All information from this page will be kept strictly confidential


### Tell us a little bit about yourself and join our newsletter (examples)


Name


E-Mail


Phone number


Company Name


 Anything else you'd like to tell us?
 How did you hear from jOOQ?
 What made you try jOOQ?
 What are your expectations?


  Save


-  The jOOQ User Manual
-  SQL execution
-  Fetching   previous : next


Available in versions: Dev (3.22) | Latest (3.21) | 3.20 | 3.19 | 3.18 | 3.17 | 3.16 | 3.15 | 3.14 | 3.13 | 3.12


# Fetching

Supported by ✅ Open Source Edition   ✅ Express Edition   ✅ Professional Edition   ✅ Enterprise Edition


 Fetching is something that has been completely neglected by JDBC and also by various other database abstraction libraries. Fetching is much more than just looping or listing records or mapped objects. There are so many ways you may want to fetch data from a database, it should be considered a first-class feature of any database abstraction API. Just to name a few, here are some of jOOQ's fetching modes:

-  Untyped vs. typed fetching: Sometimes you care about the returned type of your records, sometimes (with arbitrary projections) you don't.
-  Fetching arrays, maps, or lists: Instead of letting you transform your result sets into any more suitable data type, a library should do that work for you.
-  Fetching through mapper callbacks: This is an entirely different fetching paradigm. With Java 8's lambda expressions, this will become even more powerful.
-  Fetching custom POJOs: This is what made Hibernate and JPA so strong. Automatic mapping of tables to custom POJOs.
-  Lazy vs. eager fetching: It should be easy to distinguish these two fetch modes.
-  Fetching many results: Some databases allow for returning many result sets from a single query. JDBC can handle this but it's very verbose. A list of results should be returned instead.
-  Fetching data asynchronously: Some queries take too long to execute to wait for their results. You should be able to spawn query execution in a separate process.
-  Fetching data reactively: In a reactive programming model, you will want to fetch results from a publisher into a subscription. jOOQ implements different `Publisher` APIs.

##  Convenience and how ResultQuery, Result, and Record share API

 The term "fetch" is always reused in jOOQ when you can fetch data from the database. An `org.jooq.ResultQuery` provides many overloaded means of fetching data:


##  Various modes of fetching

 These modes of fetching are also documented in subsequent sections of the manual


```
// The "standard" fetch
Result<R> fetch();

// The "standard" fetch when you know your query returns at most one record. This may return null.
R fetchOne();

// The "standard" fetch when you know your query returns exactly one record. This never returns null.
R fetchSingle();

// The "standard" fetch when you know your query returns at most one record.
Optional<R> fetchOptional();

// The "standard" fetch when you only want to fetch the first record
R fetchAny();

// Create a "lazy" Cursor, that keeps an open underlying JDBC ResultSet
Cursor<R> fetchLazy();
Cursor<R> fetchLazy(int fetchSize);
Stream<R> stream();

// Fetch several results at once
List<Result<Record>> fetchMany();

// Fetch records into a custom callback
<H extends RecordHandler<R>> H fetchInto(H handler);

// Map records using a custom callback
<E> List<E> fetch(RecordMapper<? super R, E> mapper);

// Execute a ResultQuery with jOOQ, but return a JDBC ResultSet, not a jOOQ object
ResultSet fetchResultSet();
```


##  Fetch convenience

 These means of fetching are also available from `org.jooq.Result` and `org.jooq.Record` APIs


```
// These methods are convenience for fetching only a single field,
// possibly converting results to another type
<T>    List<T> fetch(Field<T> field);
<T>    List<T> fetch(Field<?> field, Class<? extends T> type);
<T, U> List<U> fetch(Field<T> field, Converter<? super T, U> converter);
       List<?> fetch(int fieldIndex);
<T>    List<T> fetch(int fieldIndex, Class<? extends T> type);
<U>    List<U> fetch(int fieldIndex, Converter<?, U> converter);
       List<?> fetch(String fieldName);
<T>    List<T> fetch(String fieldName, Class<? extends T> type);
<U>    List<U> fetch(String fieldName, Converter<?, U> converter);

// These methods are convenience for fetching only a single field, possibly converting results to another type
// Instead of returning lists, these return arrays
<T>    T[]      fetchArray(Field<T> field);
<T>    T[]      fetchArray(Field<?> field, Class<? extends T> type);
<T, U> U[]      fetchArray(Field<T> field, Converter<? super T, U> converter);
       Object[] fetchArray(int fieldIndex);
<T>    T[]      fetchArray(int fieldIndex, Class<? extends T> type);
<U>    U[]      fetchArray(int fieldIndex, Converter<?, U> converter);
       Object[] fetchArray(String fieldName);
<T>    T[]      fetchArray(String fieldName, Class<? extends T> type);
<U>    U[]      fetchArray(String fieldName, Converter<?, U> converter);

// These methods are convenience for fetching only a single field from a single record,
// possibly converting results to another type
<T>    T      fetchOne(Field<T> field);
<T>    T      fetchOne(Field<?> field, Class<? extends T> type);
<T, U> U      fetchOne(Field<T> field, Converter<? super T, U> converter);
       Object fetchOne(int fieldIndex);
<T>    T      fetchOne(int fieldIndex, Class<? extends T> type);
<U>    U      fetchOne(int fieldIndex, Converter<?, U> converter);
       Object fetchOne(String fieldName);
<T>    T      fetchOne(String fieldName, Class<? extends T> type);
<U>    U      fetchOne(String fieldName, Converter<?, U> converter);
```


##  Fetch transformations

 These means of fetching are also available from `org.jooq.Result` and `org.jooq.Record` APIs


```
// Transform your Records into arrays, Results into matrices
       Object[][] fetchArrays();
       Object[]   fetchOneArray();

// Reduce your Result object into maps
<K>    Map<K, R>      fetchMap(Field<K> key);
<K, V> Map<K, V>      fetchMap(Field<K> key, Field<V> value);
<K, E> Map<K, E>      fetchMap(Field<K> key, Class<E> value);
       Map<Record, R> fetchMap(Field<?>[] key);
<E>    Map<Record, E> fetchMap(Field<?>[] key, Class<E> value);

// Transform your Result object into maps
       List<Map<String, Object>> fetchMaps();
       Map<String, Object>       fetchOneMap();

// Transform your Result object into groups
<K>    Map<K, Result<R>>      fetchGroups(Field<K> key);
<K, V> Map<K, List<V>>        fetchGroups(Field<K> key, Field<V> value);
<K, E> Map<K, List<E>>        fetchGroups(Field<K> key, Class<E> value);
       Map<Record, Result<R>> fetchGroups(Field<?>[] key);
<E>    Map<Record, List<E>>   fetchGroups(Field<?>[] key, Class<E> value);

// Transform your Records into custom POJOs
<E>    List<E> fetchInto(Class<? extends E> type);

// Transform your records into another table type
<Z extends Record> Result<Z> fetchInto(Table<Z> table);
```


 Note, that apart from the `fetchLazy()` methods, all fetch() methods will immediately close underlying JDBC result sets.


##  Table of contents

4.3.1.
 Record vs. TableRecord
4.3.2.
 Record1 to Record22
4.3.3.
 Arrays, Maps and Lists
4.3.4.
 ResultQuery as Iterable
4.3.5.
 RecordMapper
4.3.6.
 POJOs
4.3.7.
 RecordMapperProvider
4.3.8.
 Ad-hoc Converter
4.3.9.
 ConverterProvider
4.3.10.
 Lazy fetching
4.3.11.
 Lazy fetching with Streams
4.3.12.
 Many fetching
4.3.13.
 Later fetching
4.3.14.
 Reactive Fetching
4.3.15.
 ResultSet fetching
4.3.16.
 Auto data type conversion
4.3.17.
 Custom data type conversion
4.3.18.
 Data type lookups
4.3.19.
 Context Converter


-  The jOOQ User Manual
-  SQL execution
-  Fetching   previous : next


### References to this page


-  Different use cases for jOOQ
-  Using jOOQ as a SQL executor
-  Comparison between jOOQ and JDBC
-  The Query vs ResultQuery APIs
-  Fetching into POJOs
-  Creating results and records in memory
-  Simple CRUD
-  jOOQ glossary


### Feedback

 Do you have any feedback about this page? We'd love to hear it!


↑ Back to top


## Community

- Our customers
- Tech Blog
- GitHub
- Stack Overflow


## Support

- Support options
- Contact
- PayPro Global Account Login
- Bluesnap Account Login


## Legal

- Licenses
- Purchasing
- Privacy Policy
- Terms of Service
- Contributor Agreement


## Documentation

- FAQ
- Tutorial
- The manual (single page)
- The manual (multi page)
- The manual (PDF)
- Javadoc
- Using SQL in Java is simple!
- Convince your manager!
- Our other products
- Translate SQL between databases
- Generate a diff between schemas
- How to pronounce jOOQ


 © 2009 - 2026 by Data Geekery™ GmbH. All rights reserved.
 jOOQ™ is a trademark of Data Geekery GmbH. All other trademarks and copyrights are the property of their respective owners.

 Sign up for our newsletter Maybe later


Help
