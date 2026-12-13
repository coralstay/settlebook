---
title: "jOOQ — Code Generation"
category: "jooq-flyway"
source_url: "https://www.jooq.org/doc/latest/manual/code-generation/"
fetched_at: "2026-12-13T10:18:00Z"
http_status: 200
---

# jOOQ — Code Generation

> 원문 공식 문서: https://www.jooq.org/doc/latest/manual/code-generation/ (수집 시각: 2026-12-13T10:18:00Z)

Code generation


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
-  Code generation   previous : next


Available in versions: Dev (3.22) | Latest (3.21) | 3.20 | 3.19 | 3.18 | 3.17 | 3.16 | 3.15 | 3.14 | 3.13 | 3.12


# Code generation

Supported by ✅ Open Source Edition   ✅ Express Edition   ✅ Professional Edition   ✅ Enterprise Edition


 While optional, source code generation is one of jOOQ's main assets if you wish to increase developer productivity. jOOQ's code generator takes your database schema and reverse-engineers it into a set of Java classes modelling tables, records, sequences, POJOs, DAOs, stored procedures, user-defined types and many more.

 The essential ideas behind source code generation are these:

-  Increased IDE support: Type your Java code directly against your database schema, with all type information available
-  Type-safety: When your database schema changes, your generated code will change as well. Removing columns will lead to compilation errors, which you can detect early.
 The following chapters will show how to configure the code generator and how to generate various artefacts.


##  Table of contents

5.1.
 Configuration and setup of the generator
5.2.
 Advanced generator configuration
5.2.1.
 Logging
5.2.2.
 Error handling
5.2.3.
 Jdbc
5.2.4.
 Generator
5.2.5.
 Database
5.2.5.1.
 Database name and properties
5.2.5.2.
 Inline database implementation
5.2.5.3.
 RegexFlags
5.2.5.4.
 Includes and Excludes
5.2.5.5.
 Include object types
5.2.5.6.
 Record Version and Timestamp Fields
5.2.5.7.
 Comments
5.2.5.8.
 Synthetic objects
5.2.5.8.1.
 Synthetic columns
5.2.5.8.2.
 Synthetic readonly columns
5.2.5.8.3.
 Synthetic readonly ROWIDs
5.2.5.8.4.
 Synthetic identities
5.2.5.8.5.
 Synthetic defaults
5.2.5.8.6.
 Synthetic enums
5.2.5.8.7.
 Synthetic primary keys
5.2.5.8.8.
 Synthetic unique keys
5.2.5.8.9.
 Synthetic foreign keys
5.2.5.8.10.
 Synthetic synonyms
5.2.5.9.
 Date as timestamp
5.2.5.10.
 Ignore procedure return values (deprecated)
5.2.5.11.
 Hidden columns
5.2.5.12.
 Redacted columns (new)
5.2.5.13.
 Readonly columns
5.2.5.14.
 Unsigned types
5.2.5.15.
 Catalog and schema mapping
5.2.5.16.
 Catalog and schema version providers
5.2.5.17.
 Custom ordering of generated code
5.2.5.18.
 Forced types
5.2.5.18.1.
 Matching of forced types
5.2.5.18.2.
 Data type rewriting
5.2.5.18.3.
 Qualified converters
5.2.5.18.4.
 Inline converters
5.2.5.18.5.
 Lambda converters
5.2.5.18.6.
 Auto converters
5.2.5.18.7.
 Enum converters
5.2.5.18.8.
 Jackson converters
5.2.5.18.9.
 JAXB converters
5.2.5.18.10.
 Data type bindings
5.2.5.18.11.
 Client side computed columns
5.2.5.18.12.
 Audit columns
5.2.5.18.13.
 Hidden columns
5.2.5.18.14.
 Redacted columns (new)
5.2.5.18.15.
 Visibility Modifier (per forced type)
5.2.5.19.
 Table valued functions
5.2.6.
 Generate
5.2.6.1.
 Annotations
5.2.6.2.
 Covariant overrides
5.2.6.2.1.
 Overriding as()
5.2.6.2.2.
 Overriding rename()
5.2.6.2.3.
 Overriding where()
5.2.6.3.
 Default catalog and schema
5.2.6.4.
 Extended types
5.2.6.5.
 Fluent setters
5.2.6.6.
 Fully Qualified Types
5.2.6.7.
 Global Artefacts
5.2.6.8.
 Global object names
5.2.6.9.
 Implicit JOIN paths
5.2.6.10.
 Java Time Types
5.2.6.11.
 Serial Version UID
5.2.6.12.
 Sources
5.2.6.13.
 Text blocks
5.2.6.14.
 Visibility Modifier (global)
5.2.6.15.
 Whitespace (newlines and indentation)
5.2.6.16.
 Zero Scale Decimal Types
5.2.7.
 Output target configuration
5.3.
 Generated object types
5.3.1.
 Generated tables
5.3.2.
 Generated records
5.3.3.
 Generated POJOs
5.3.4.
 Generated Interfaces
5.3.5.
 Generated DAOs
5.3.6.
 Generated sequences
5.3.7.
 Generated synonyms
5.3.8.
 Generated procedures
5.3.9.
 Generated domains
5.3.10.
 Generated UDTs
5.3.11.
 Generated triggers
5.3.12.
 Generated global artefacts
5.4.
 Class names, method names, identifiers
5.4.1.
 Custom generator strategies
5.4.2.
 Matcher strategies
5.4.2.1.
 MatcherRule
5.4.2.2.
 Matching catalogs
5.4.2.3.
 Matching schemas
5.4.2.4.
 Matching tables
5.4.2.5.
 Matching fields
5.4.2.6.
 Matching indexes
5.4.2.7.
 Matching primary keys
5.4.2.8.
 Matching unique keys
5.4.2.9.
 Matching foreign keys
5.4.2.10.
 Matching routines
5.4.2.11.
 Matching sequences
5.4.2.12.
 Matching enums
5.4.2.13.
 Matching embeddables
5.4.2.14.
 Matching UDTs
5.4.2.15.
 Matching attributes
5.4.2.16.
 Matcher examples
5.5.
 Custom code sections
5.6.
 Code generation extensions
5.6.1.
 PostgreSQL extensions
5.7.
 Embeddable types
5.7.1.
 Configuration
5.7.2.
 Overlapping embeddable types
5.7.3.
 Field replacement
5.7.4.
 Embedded keys
5.7.5.
 Embedded domains
5.7.6.
 Embedded columns (auto configuration) (new)
5.8.
 Input catalogs and schemas
5.9.
 Alternative meta data sources
5.9.1.
 JPADatabase: Code generation from entities
5.9.2.
 XMLDatabase: Code generation from XML files
5.9.3.
 DDLDatabase: Code generation from SQL files
5.9.4.
 LiquibaseDatabase: Code generation from Liquibase XML, YAML, JSON files
5.10.
 Alternative output languages
5.10.1.
 XMLGenerator: Generating XML
5.10.2.
 KotlinGenerator
5.10.3.
 ScalaGenerator and Scala3Generator
5.11.
 Code generation execution
5.11.1.
 Running the code generator with Maven
5.11.2.
 Running the code generator with Ant
5.11.3.
 Running the code generator with Gradle
5.11.3.1.
 Multiple executions
5.11.3.2.
 Compiler dependency
5.11.3.3.
 Data change management
5.11.4.
 Programmatic configuration and execution
5.12.
 System properties governing code generation
5.13.
 Code generation dependencies
5.14.
 In-memory compilation of programmatic configuration
5.15.
 Code generation for large schemas
5.16.
 Reducing the size of generated code
5.17.
 Code generation and version control
5.18.
 Features requiring generated code


-  The jOOQ User Manual
-  Code generation   previous : next


### References to this page


-  The jOOQ User Manual
-  Different use cases for jOOQ
-  Using jOOQ as a SQL builder with code generation
-  Using jOOQ as a SQL executor
-  Using jOOQ for CRUD
-  Advanced jOOQ use cases for professionals
-  jOOQ in 7 easy steps: Step 3: Code generation
-  Tutorial: Using jOOQ with Flyway
-  Using jOOQ to build SQL queries
-  Attached and detached objects: The Attachable API
-  Settings: object qualification
-  The FROM clause of the SELECT statement
-  Generating DDL from generated meta data objects
-  Catalog and schema expressions
-  Table references generated by the code generator
-  Aliasing tables generated by the code generator
-  The ON KEY clause of the JOIN operator
-  Array and cursor unnesting
-  Table columns
-  Generated table columns
-  Computed columns
-  User-defined functions
-  User-defined aggregate functions
-  BOOLEAN column expressions
-  The difference between Record and TableRecord
-  Fetching into POJOs
-  Executing sequences
-  Stored procedures and functions
-  Calling procedures in Oracle packages
-  Oracle member procedures
-  Creating new results and records in memory
-  Simple CRUD
-  IDENTITY values with UpdatableRecords
-  Non-updatable records
-  Optimistic locking with UpdatableRecords
-  DAOs
-  Logging with SQLExceptionLoggerListener
-  jOOQ-codegen module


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
