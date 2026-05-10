<!-- TOC -->
* [solr-ollama-semantic-search](#solr-ollama-semantic-search)
  * [Overview](#overview)
  * [Architecture](#architecture)
  * [Components](#components)
    * [`OllamaEmbeddingService`](#ollamaembeddingservice)
    * [`OllamaProcessorFactory`](#ollamaprocessorfactory)
    * [`OllamaProcessor`](#ollamaprocessor)
    * [`SemanticQueryParserPlugin`](#semanticqueryparserplugin)
  * [Configuration (`solrconfig.xml`)](#configuration-solrconfigxml)
    * [Update Processor (indexing)](#update-processor-indexing)
    * [Query Parser (search)](#query-parser-search)
  * [Schema (`managed-schema` / `schema.xml`)](#schema-managed-schema--schemaxml)
  * [Usage](#usage)
    * [Indexing](#indexing)
    * [Querying](#querying)
  * [Prerequisites](#prerequisites)
    * [Recommended Ollama Models](#recommended-ollama-models)
  * [Building](#building)
  * [Package](#package)
  * [Notes & Known Issues](#notes--known-issues)
<!-- TOC -->

# solr-ollama-semantic-search

Apache Solr plugin that integrates LLM to enable **semantic (vector) search** using locally-hosted/Service LLMs. At index time, text fields are automatically vectorized via Ollama's embedding API. At query time, a custom Solr query parser converts natural language queries into vector embeddings and executes a native Lucene KNN search.

---

## Overview

This plugin consists of four Java classes:

| Class | Role |
|---|---|
| `OllamaEmbeddingService` | HTTP client that calls the Ollama `/api/embed` endpoint and returns a `float[]` vector |
| `OllamaProcessorFactory` | `UpdateRequestProcessorFactory` — reads config from `solrconfig.xml` and wires up the processor |
| `OllamaProcessor` | `UpdateRequestProcessor` — intercepts document indexing and adds embedding vectors to configured fields |
| `SemanticQueryParserPlugin` | `QParserPlugin` — converts a natural language query string into a `KnnFloatVectorQuery` at search time |

---

## Architecture
![Architecture](SolrSemanticSearchWithLLM.png)

```
                        ┌──────────────────────────────────────┐
                        │           Apache Solr                │
                        │                                      │
  Index Time            │  OllamaProcessorFactory              │
  ──────────            │    └─► OllamaProcessor               │
  Document arrives ────►│          └─► OllamaEmbeddingService  │──► Ollama /api/embed
  (with text fields)    │               └─► float[] vector     │◄── embeddings[][]
                        │          doc.setField(vectorField)   │
                        │                                      │
  Query Time            │  SemanticQueryParserPlugin           │
  ──────────            │    └─► OllamaEmbeddingService        │──► Ollama /api/embed
  ?q={!semantic}... ───►│          └─► float[] vector          │◄── embeddings[][]
                        │    └─► KnnFloatVectorQuery(field, v) │
                        └──────────────────────────────────────┘

```

---

## Components

### `OllamaEmbeddingService`

A thin HTTP wrapper around Ollama's embedding API.

- Accepts a `text` string and returns a `float[]` vector.
- Sends a `POST` to `<ollamaUrl>` with body `{"model": "<model>", "input": "<text>"}`.
- Parses the `embeddings` array from the JSON response (Ollama's `/api/embed` format).
- Configurable connect timeout (5 s) and request timeout (10 s).

### `OllamaProcessorFactory`

Registered in `solrconfig.xml` as an `updateRequestProcessorChain` stage.

Reads the following from `solrconfig.xml`:

| Parameter | Description |
|---|---|
| `ollamaUrl` | Full URL to the Ollama embed endpoint (e.g. `http://localhost:11434/api/embed`) |
| `model` | Ollama model name (e.g. `nomic-embed-text`) |
| `mappings` | A named list of `sourceField → vectorField` pairs |

For each request, it creates a new `OllamaEmbeddingService` and returns an `OllamaProcessor`.

### `OllamaProcessor`

Extends `UpdateRequestProcessor` and runs during document indexing.

For every document:
1. Iterates over the configured `fieldMappings`.
2. Reads the value of each source field.
3. Calls `OllamaEmbeddingService.getEmbedding()` to get the vector.
4. Converts `float[]` → `List<Float>` (required for SolrCloud distributed updates to avoid serialization issues).
5. Calls `doc.setField(targetField, vectorList)` to store the vector.

> **Note:** Using `List<Float>` instead of `float[]` is mandatory for SolrCloud to prevent the `[F@` hex serialization error in distributed update chains.

### `SemanticQueryParserPlugin`

Registered in `solrconfig.xml` as a `queryParser`. Activated with `{!semantic}` in query syntax.

At query time:
1. Reads `ollamaUrl`, `model`, and `defaultField` from plugin config.
2. Supports per-query overrides:
    - `f=<fieldName>` — override the target vector field
    - `topK=<n>` — number of nearest neighbors to return (default: `10`)
3. Calls Ollama to embed the query string.
4. Returns a native Lucene `KnnFloatVectorQuery`.

---

## Configuration (`solrconfig.xml`)

### Update Processor (indexing)

```xml
<updateRequestProcessorChain name="ollama-chain" default="true">
  <processor class="com.sivavaka.solr.plugins.OllamaProcessorFactory">
    <str name="ollamaUrl">http://localhost:11434/api/embed</str>
    <str name="model">nomic-embed-text</str>
    <lst name="mappings">
      <!-- sourceField → vectorField -->
      <str name="name">name_vector</str>
      <str name="description">description_vector</str>
    </lst>
  </processor>
  <processor class="solr.RunUpdateProcessorFactory"/>
</updateRequestProcessorChain>
```

### Query Parser (search)

```xml
<queryParser name="semantic" class="com.sivavaka.solr.plugins.SemanticQueryParserPlugin">
  <str name="ollamaUrl">http://localhost:11434/api/embed</str>
  <str name="model">nomic-embed-text</str>
  <str name="defaultField">name_vector</str>
</queryParser>
```

---

## Schema (`managed-schema` / `schema.xml`)

Vector fields must be declared as `DenseVectorField`. Dimensions must match the embedding model's output size.

```xml
<!-- Example: nomic-embed-text produces 768-dimensional vectors -->
<fieldType name="knn_vector" class="solr.DenseVectorField"
           vectorDimension="1024" similarityFunction="cosine"/>

<field name="name_vector"        type="knn_vector" indexed="true" stored="false"/>
<field name="description_vector" type="knn_vector" indexed="true" stored="false"/>
```

---

## Usage

### Indexing

Documents are indexed normally. The processor automatically generates and attaches vectors:

```bash
curl -X POST http://localhost:8983/solr/<collection>/update?commit=true \
  -H 'Content-Type: application/json' \
  -d '[{"id":"1","name":"running shoes","description":"lightweight trail runners"}]'
```

The processor reads `name` and `description`, calls Ollama, and stores the resulting vectors in `name_vector` and `description_vector`.

### Querying

Use the `{!semantic}` local params syntax:

```bash
# Basic semantic search (uses defaultField from config)
curl "http://localhost:8983/solr/<collection>/select?q={!semantic}athletic footwear"

# Specify a different vector field
curl "http://localhost:8983/solr/<collection>/select?q={!semantic f=description_vector}trail running gear"

# Adjust number of results
curl "http://localhost:8983/solr/<collection>/select?q={!semantic topK=5}comfortable sneakers"
```

---

## Prerequisites

- **Apache Solr 9+** (Lucene `KnnFloatVectorQuery` is available from Lucene 9 / Solr 9)
- **Ollama** running locally or accessible over the network with an embedding-capable model loaded
- **Java 11+** (uses `java.net.http.HttpClient`)

### Recommended Ollama Models

| Model | Dimensions | Notes |
|---|---|---|
| `nomic-embed-text` | 768 | Fast, good quality, small footprint |
| `mxbai-embed-large` | 1024 | Higher quality, larger |
| `all-minilm` | 384 | Lightweight, fast |

Pull a model before indexing:
```bash
ollama pull nomic-embed-text
```

---

## Building

```bash
mvn clean package
```

Copy the resulting JAR to your Solr `lib/` directory (or configure the path in `solrconfig.xml`):

```xml
<lib dir="${solr.install.dir}/server/solr-webapp/WEB-INF/lib/" regex=".*\.jar"/>
```

---

## Package

```
com.sivavaka.solr.plugins
├── OllamaEmbeddingService.java     # Ollama HTTP client
├── OllamaProcessorFactory.java     # UpdateRequestProcessorFactory
├── OllamaProcessor.java            # UpdateRequestProcessor (indexing)
└── SemanticQueryParserPlugin.java  # QParserPlugin (querying)
```

---

## Notes & Known Issues

- A new `OllamaEmbeddingService` instance is created per request in both the processor factory and the query parser. For high-throughput workloads, consider sharing a singleton service with connection pooling.
- The embedding model used at index time and query time **must be the same** — mixing models produces incompatible vector spaces and meaningless results.
